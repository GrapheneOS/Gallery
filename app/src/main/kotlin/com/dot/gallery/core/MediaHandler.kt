package com.dot.gallery.core

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.repository.DamagedImageException
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow

interface MediaHandler {

    suspend fun <T: Media> toggleFavorite(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>,
        favorite: Boolean
    )

    suspend fun <T: Media> toggleFavorite(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>
    )

    suspend fun <T: Media> trashMedia(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>,
        trash: Boolean = true
    ): Boolean

    suspend fun <T: Media> copyMedia(from: T, path: String)

    suspend fun <T: Media> copyMedia(vararg sets: Pair<T, String>)

    suspend fun <T: Media> deleteMedia(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>
    ): Boolean

    suspend fun <T: Media> renameMedia(media: T, newName: String): Boolean

    suspend fun <T: Media> moveMedia(media: T, newPath: String): Boolean

    /**
     * @throws UnsupportedMediaFormatException when metadata of this format cannot be removed
     * @throws DamagedImageException when writing failed halfway; the original is then saved as a new
     * image on the next start
     * @throws IOException when the image could not be cleaned; its content is then unchanged
     * @throws SecurityException when the image is not writable
     */
    suspend fun <T : Media> removeMetadata(media: T, mode: MetadataRemovalMode)

    suspend fun <T: Media> updateMediaDescription(media: T, description: String): Boolean

    suspend fun saveImage(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        mimeType: String,
        relativePath: String,
        displayName: String
    ): Uri?

    suspend fun getCategoryForMediaId(mediaId: Long): String?

    fun getClassifiedMediaCountAtCategory(category: String): Flow<Int>

    fun getClassifiedMediaThumbnailByCategory(category: String): Flow<Media.ClassifiedMedia?>

    suspend fun deleteAlbumThumbnail(albumId: Long)
    suspend fun updateAlbumThumbnail(albumId: Long, newThumbnail: Uri)
    fun hasAlbumThumbnail(albumId: Long): Flow<Boolean>
    suspend fun collectMetadataFor(media: Media)

    fun <T: Media> rotateImage(media: T, degrees: Int): UUID
}
