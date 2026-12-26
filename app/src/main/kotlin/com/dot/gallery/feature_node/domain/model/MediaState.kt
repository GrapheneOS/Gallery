package com.dot.gallery.feature_node.domain.model

import androidx.compose.runtime.Stable
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.model.MediaItem

@Stable
data class MediaState<Type: Media>(
    val media: List<Type> = emptyList(),
    val pagerMedia: List<Type> = emptyList(),
    val mediaGroups: Map<Long, List<Type>> = emptyMap(),
    val mappedMedia: List<MediaItem<Type>> = emptyList(),
    val mappedMediaWithMonthly: List<MediaItem<Type>> = emptyList(),
    val headers: List<MediaItem.Header<Type>> = emptyList(),
    val dateHeader: String = "",
    val error: String = "",
    val isLoading: Boolean = true
)

/** An album that no longer exists has nothing to load, while media of a listed one may still arrive. */
fun Map<Long, MediaState<Media.UriMedia>>.stateOfAlbum(
    folderIds: List<Long>,
    albumState: AlbumState,
): MediaState<Media.UriMedia> {
    return folderIds.firstNotNullOfOrNull { folderId -> this[folderId] } ?: MediaState(
        isLoading = albumState.isLoading || albumState.albums.any { album -> album.id in folderIds },
    )
}
