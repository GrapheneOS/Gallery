package com.dot.gallery.feature_node.domain.model

import androidx.compose.runtime.Stable
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.data.model.CollectionWithCount

@Stable
data class AlbumState(
    val albums: List<Album> = emptyList(),
    val albumsWithBlacklisted: List<Album> = emptyList(),
    val albumsUnpinned: List<Album> = emptyList(),
    val albumsPinned: List<Album> = emptyList(),
    val albumGroups: List<AlbumGroupWithAlbums> = emptyList(),
    val collections: List<CollectionWithCount> = emptyList(),
    val error: String = "",
    val isLoading: Boolean = true
)

/**
 * Extends [knownFolderIds] of an open album with the folders merged into it now. A merged album has
 * the ID of its newest folder, so its ID changes when another folder becomes the newest.
 */
fun AlbumState.foldersOfAlbum(knownFolderIds: List<Long>): List<Long> {
    val album = albums.find { album ->
        album.id in knownFolderIds || album.mergedAlbumIds.any { folderId -> folderId in knownFolderIds }
    }
    return (knownFolderIds + listOfNotNull(album?.id) + album?.mergedAlbumIds.orEmpty()).distinct()
}
