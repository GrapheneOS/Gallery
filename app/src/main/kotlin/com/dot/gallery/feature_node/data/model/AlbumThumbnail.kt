package com.dot.gallery.feature_node.data.model

import android.net.Uri
import androidx.room.Entity
import com.dot.gallery.feature_node.data.util.UriSerializer
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "album_thumbnail", primaryKeys = ["albumId"])
data class AlbumThumbnail(
    val albumId: Long,
    @Serializable(with = UriSerializer::class)
    val thumbnailUri: Uri
)

/** Replaces the newest photo of an album with the cover that the user picked for it. */
fun List<Album>.withPickedCovers(thumbnails: List<AlbumThumbnail>): List<Album> {
    val coverUris = thumbnails.associate { it.albumId to it.thumbnailUri }
    // A picked cover can come from any album.
    val newestGeneration = maxOfOrNull { it.generation } ?: return this

    return map { album ->
        when (val coverUri = coverUris[album.id]) {
            null -> album
            else -> album.copy(uri = coverUri, generation = newestGeneration)
        }
    }
}
