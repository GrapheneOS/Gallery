package com.dot.gallery.feature_node.data.repository

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import androidx.core.net.toUri
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import com.dot.gallery.core.sandbox.transferEncodedMedia
import com.dot.gallery.injection.qualifier.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private const val TAG = "MetadataRemoval"
private const val WORKSPACES_DIRECTORY = "metadata-removal"
private const val ORIGINAL_FILE = "original"
private const val CLEANED_FILE = "cleaned"
private const val REPLACEMENT_FILE = "replacement.json"

/** Writing failed halfway, and the original could not be put back either. */
internal class DamagedImageException(cause: IOException) :
    IOException("The image may be damaged", cause)

/** Removes metadata from images in place, so that a failure at any point keeps the picture. */
internal interface MetadataRemovalRepository {

    /**
     * Needs write access to [uri].
     *
     * @throws UnsupportedMediaFormatException when metadata of this format cannot be removed
     * @throws DamagedImageException when the original has to wait for [recoverInterruptedRemovals]
     * @throws IOException when the image could not be cleaned; its content is then unchanged
     * @throws SecurityException when the image is not writable
     */
    suspend fun removeMetadata(uri: Uri, mediaId: Long, mode: MetadataRemovalMode)

    /** Saves originals of images whose replacement was cut short, for example by a power loss. */
    suspend fun recoverInterruptedRemovals()
}

internal class MetadataRemovalRepositoryImpl @Inject constructor(
    @param:ApplicationContext
    private val context: Context,
    private val contentResolver: ContentResolver,
    private val isolatedParser: IsolatedMetadataParser,
    @param:IoDispatcher
    private val ioDispatcher: CoroutineDispatcher,
) : MetadataRemovalRepository {

    private val workspacesDirectory: File
        get() = File(context.noBackupFilesDir, WORKSPACES_DIRECTORY)

    /** Keeps recovery away from the files of a removal that is still running. */
    private val mutex = Mutex()

    override suspend fun removeMetadata(uri: Uri, mediaId: Long, mode: MetadataRemovalMode) {
        withContext(ioDispatcher) {
            mutex.withLock {
                val workspace = File(workspacesDirectory, UUID.randomUUID().toString())
                if (!workspace.mkdirs()) {
                    throw IOException("Could not create a directory for the copies")
                }

                try {
                    val media = contentResolver.openFileDescriptor(uri, "rw")
                        ?: throw FileNotFoundException("Could not open $uri")
                    media.use { descriptor ->
                        createCleanedCopy(
                            media = descriptor,
                            workspace = workspace,
                            mediaId = mediaId,
                            mode = mode,
                        )
                        replaceContent(uri = uri, media = descriptor, workspace = workspace)
                    }
                } catch (exception: IllegalArgumentException) {
                    // MediaStore reports storage this way when it was removed in the meantime.
                    throw IOException("The storage with the image is not available", exception)
                } finally {
                    // The record stays only when the image could not be put back.
                    if (!File(workspace, REPLACEMENT_FILE).exists()) {
                        workspace.deleteRecursively()
                    }
                }
            }
        }
    }

    override suspend fun recoverInterruptedRemovals() {
        withContext(ioDispatcher) {
            mutex.withLock {
                for (workspace in workspacesDirectory.listFiles().orEmpty()) {
                    try {
                        recoverOriginal(workspace = workspace)
                        // Without the record, a start after an interruption only deletes the rest.
                        File(workspace, REPLACEMENT_FILE).delete()
                        workspace.deleteRecursively()
                    } catch (exception: IOException) {
                        Log.w(TAG, "Could not recover an image", exception)
                    } catch (exception: SecurityException) {
                        // Without access an intact image looks the same as a damaged one.
                        Log.w(TAG, "Could not recover an image", exception)
                    } catch (exception: IllegalArgumentException) {
                        // MediaStore reports storage this way when it was removed during the recovery.
                        Log.w(TAG, "Could not recover an image", exception)
                    } catch (exception: IllegalStateException) {
                        // MediaStore is not available, so the files wait for the next start.
                        Log.w(TAG, "Could not recover an image", exception)
                    }
                }
            }
        }
    }

    private suspend fun createCleanedCopy(
        media: ParcelFileDescriptor,
        workspace: File,
        mediaId: Long,
        mode: MetadataRemovalMode,
    ) {
        val original = File(workspace, ORIGINAL_FILE)
        FileOutputStream(original).use { output ->
            transferEncodedMedia(
                inputStream = FileInputStream(media.fileDescriptor),
                outputStream = output,
            )
            output.fd.sync()
        }

        val cleaned = File(workspace, CLEANED_FILE)
        isolatedParser.removeMetadata(
            source = original,
            destination = cleaned,
            mediaId = mediaId,
            mode = mode,
        )
        if (cleaned.length() == 0L) {
            throw IOException("The cleaned copy is empty")
        }
        // After a power loss the recovery compares the image with this copy.
        FileInputStream(cleaned).use { input -> input.fd.sync() }
        if (!hasContent(media = media.fileDescriptor, expected = original)) {
            throw IOException("The image was changed by another app")
        }
    }

    private fun replaceContent(uri: Uri, media: ParcelFileDescriptor, workspace: File) {
        val details = queryDetails(uri = uri)
        val record = File(workspace, REPLACEMENT_FILE)
        val replacement = Replacement(
            uri = uri.toString(),
            displayName = details.displayName,
            mimeType = details.mimeType,
            volumeName = details.volumeName,
        )
        FileOutputStream(record).use { output ->
            output.write(Json.encodeToString(replacement).toByteArray())
            output.fd.sync()
        }

        val modifiedTime = details.file.lastModified()
        try {
            overwrite(media = media.fileDescriptor, content = File(workspace, CLEANED_FILE))
        } catch (exception: IOException) {
            putOriginalBack(media = media, workspace = workspace, cause = exception)
            record.delete()
            throw exception
        } finally {
            // Without a capture date the image is sorted by this time.
            if (modifiedTime > 0L && !details.file.setLastModified(modifiedTime)) {
                Log.w(TAG, "Could not keep the modification time")
            }
        }
        record.delete()
    }

    private fun putOriginalBack(
        media: ParcelFileDescriptor,
        workspace: File,
        cause: IOException,
    ) {
        try {
            overwrite(media = media.fileDescriptor, content = File(workspace, ORIGINAL_FILE))
        } catch (exception: IOException) {
            cause.addSuppressed(exception)
            throw DamagedImageException(cause = cause)
        }
    }

    private fun queryDetails(uri: Uri): MediaDetails {
        val columns = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.VOLUME_NAME,
        )
        val details = contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            when {
                !cursor.moveToFirst() -> null

                else -> {
                    MediaDetails(
                        displayName = cursor.getString(0),
                        mimeType = cursor.getString(1),
                        file = File(cursor.getString(2)),
                        volumeName = cursor.getString(3),
                    )
                }
            }
        }
        return details ?: throw FileNotFoundException("$uri is not in MediaStore")
    }

    private fun recoverOriginal(workspace: File) {
        val record = File(workspace, REPLACEMENT_FILE)
        val replacement = when {
            record.exists() -> readReplacement(record = record)
            else -> null
        }
        val original = File(workspace, ORIGINAL_FILE)
        // Without a complete record the image was not touched yet, or only the copies are left to
        // delete. Without the original there is nothing to give back.
        if (replacement == null || !original.exists()) {
            return
        }

        if (replacement.volumeName !in MediaStore.getExternalVolumeNames(context)) {
            throw FileNotFoundException("The storage with the image is not mounted")
        }

        val uri = replacement.uri.toUri()
        val cleaned = File(workspace, CLEANED_FILE)
        val isIntact = hasContent(uri = uri, expected = original) ||
                hasContent(uri = uri, expected = cleaned)
        if (!isIntact) {
            saveRecoveredImage(original = original, replacement = replacement)
        }
    }

    private fun readReplacement(record: File): Replacement? {
        return try {
            Json.decodeFromString<Replacement>(record.readText())
        } catch (_: SerializationException) {
            null
        }
    }

    /** Added as a new image, because write access to the damaged one ended with the old process. */
    private fun saveRecoveredImage(original: File, replacement: Replacement) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, replacement.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, replacement.mimeType)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val images = MediaStore.Images.Media.getContentUri(replacement.volumeName)
        val uri = contentResolver.insert(images, values)
            ?: throw IOException("Could not add the recovered image")
        var isPublished = false
        try {
            val media = contentResolver.openFileDescriptor(uri, "w")
                ?: throw IOException("Could not open the recovered image")
            media.use { descriptor ->
                overwrite(media = descriptor.fileDescriptor, content = original)
            }

            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            isPublished = contentResolver.update(uri, published, null, null) > 0
            if (!isPublished) {
                throw IOException("Could not publish the recovered image")
            }
        } finally {
            if (!isPublished) {
                contentResolver.delete(uri, null, null)
            }
        }
    }

    private fun hasContent(uri: Uri, expected: File): Boolean {
        return try {
            contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                hasContent(media = descriptor.fileDescriptor, expected = expected)
            } == true
        } catch (_: FileNotFoundException) {
            false
        }
    }

    private data class MediaDetails(
        val displayName: String,
        val mimeType: String,
        val file: File,
        val volumeName: String,
    )
}

/** What is needed to give an image back when its content was only partly replaced. */
@Serializable
private data class Replacement(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val volumeName: String,
)

private fun hasContent(media: FileDescriptor, expected: File): Boolean {
    val channel = FileInputStream(media).channel
    channel.position(0L)
    if (channel.size() != expected.length()) {
        return false
    }

    val mediaBytes = ByteArray(DEFAULT_BUFFER_SIZE)
    val mediaInput = FileInputStream(media)
    return expected.inputStream().use { expectedInput ->
        generateSequence { expectedInput.readNBytes(DEFAULT_BUFFER_SIZE) }
            .takeWhile { expectedBytes -> expectedBytes.isNotEmpty() }
            .all { expectedBytes ->
                val byteCount = mediaInput.readNBytes(mediaBytes, 0, expectedBytes.size)
                byteCount == expectedBytes.size &&
                        expectedBytes.contentEquals(mediaBytes.copyOf(newSize = byteCount))
            }
    }
}

private fun overwrite(media: FileDescriptor, content: File) {
    val output = FileOutputStream(media)
    output.channel.position(0L)
    content.inputStream().use { input -> input.copyTo(output) }
    output.channel.truncate(content.length())
    output.fd.sync()
}
