package com.dot.gallery.feature_node.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.OperationCanceledException
import android.util.Log
import com.dot.gallery.core.metadata.addMissingTimeZone
import com.dot.gallery.core.metadata.writeCaptureDetails
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import com.dot.gallery.core.util.ext.saveRawStream
import com.dot.gallery.feature_node.data.model.Media.UriMedia
import com.dot.gallery.feature_node.data.model.editor.SaveFormat
import com.dot.gallery.injection.qualifier.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val TAG = "EditedImage"
private const val QUALITY = 95
private const val EDITED_IMAGES_PATH = "Edited"

/** Saves the results of the photo editor. */
internal interface EditedImageRepository {

    /**
     * Adds [bitmap] as a new image with the date, the place and the camera settings of [source].
     *
     * @throws IOException when the image could not be saved
     */
    suspend fun saveCopy(bitmap: Bitmap, source: UriMedia, format: SaveFormat): Uri
}

internal class EditedImageRepositoryImpl @Inject constructor(
    @param:ApplicationContext
    private val context: Context,
    private val contentResolver: ContentResolver,
    private val isolatedParser: IsolatedMetadataParser,
    @param:IoDispatcher
    private val ioDispatcher: CoroutineDispatcher,
) : EditedImageRepository {

    override suspend fun saveCopy(bitmap: Bitmap, source: UriMedia, format: SaveFormat): Uri {
        return withContext(ioDispatcher) {
            val file = File.createTempFile("edited-", ".${format.fileExtension}", context.cacheDir)
            try {
                encode(bitmap = bitmap, format = format, file = file)

                val details = readCaptureDetails(source = source)
                if (details.isNotEmpty()) {
                    try {
                        writeCaptureDetails(
                            image = file,
                            details = details,
                            width = bitmap.width,
                            height = bitmap.height,
                        )
                    } catch (exception: IOException) {
                        Log.w(TAG, "Could not add the capture details", exception)
                        encode(bitmap = bitmap, format = format, file = file)
                    }
                }

                contentResolver.saveRawStream(
                    writeBlock = { output -> file.inputStream().use { input -> input.copyTo(output) } },
                    mimeType = format.mimeType,
                    relativePath = "${Environment.DIRECTORY_PICTURES}/$EDITED_IMAGES_PATH",
                    displayName = source.label,
                ) ?: throw IOException("Could not add the image to MediaStore")
            } finally {
                file.delete()
            }
        }
    }

    private fun encode(bitmap: Bitmap, format: SaveFormat, file: File) {
        val isEncoded = file.outputStream().use { output ->
            bitmap.compress(format.compressFormat, QUALITY, output)
        }
        if (!isEncoded) {
            throw IOException("Could not encode the image")
        }
    }

    /** A failure is not reported: losing the details is better than losing the edited picture. */
    private suspend fun readCaptureDetails(source: UriMedia): Map<String, String> {
        val details = try {
            isolatedParser.readCaptureDetails(uri = source.uri, mediaId = source.id)
        } catch (exception: IOException) {
            Log.w(TAG, "Could not read the capture details", exception)
            emptyMap()
        } catch (exception: OperationCanceledException) {
            Log.w(TAG, "The provider cancelled reading the capture details", exception)
            emptyMap()
        }

        return addMissingTimeZone(details = details, takenTimestamp = source.takenTimestamp)
    }
}
