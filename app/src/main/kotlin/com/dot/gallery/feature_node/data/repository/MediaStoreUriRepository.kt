package com.dot.gallery.feature_node.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.core.util.Query
import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.eq
import com.dot.gallery.core.util.ext.tryGetString
import com.dot.gallery.feature_node.data.data_source.mediastore.MediaQuery
import com.dot.gallery.feature_node.data.util.mediaStoreItemUri
import com.dot.gallery.injection.qualifier.IoDispatcher
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal interface MediaStoreUriRepository {

    /** Replaces `file://` uris of photos and videos known to MediaStore, keeping all other uris. */
    suspend fun replaceFileUris(uris: List<Uri>): List<Uri>
}

internal class MediaStoreUriRepositoryImpl @Inject constructor(
    private val contentResolver: ContentResolver,
    @param:IoDispatcher
    private val ioDispatcher: CoroutineDispatcher,
) : MediaStoreUriRepository {

    override suspend fun replaceFileUris(uris: List<Uri>): List<Uri> {
        return withContext(ioDispatcher) {
            uris.map { uri ->
                when (uri.scheme) {
                    ContentResolver.SCHEME_FILE -> findMediaStoreUri(fileUri = uri) ?: uri
                    else -> uri
                }
            }
        }
    }

    private fun findMediaStoreUri(fileUri: Uri): Uri? {
        val path = getCanonicalPath(fileUri = fileUri) ?: return null
        val selection = MediaQuery.Selection.imageOrVideo and
                (MediaStore.Files.FileColumns.DATA eq Query.ARG)

        return contentResolver.query(
            MediaQuery.MediaStoreFileUri,
            PROJECTION,
            selection.build(),
            arrayOf(path),
            null,
        )?.use { cursor ->
            when {
                cursor.moveToFirst() -> {
                    mediaStoreItemUri(
                        id = cursor.getLong(0),
                        mimeType = cursor.tryGetString(1).orEmpty(),
                        volumeName = cursor.tryGetString(2).orEmpty(),
                    )
                }

                else -> null
            }
        }
    }

    // MediaStore keeps /storage/emulated/0 paths, while apps may also send /sdcard ones.
    private fun getCanonicalPath(fileUri: Uri): String? {
        val path = fileUri.path ?: return null

        return try {
            File(path).canonicalPath
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        private val PROJECTION = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.VOLUME_NAME,
        )
    }
}
