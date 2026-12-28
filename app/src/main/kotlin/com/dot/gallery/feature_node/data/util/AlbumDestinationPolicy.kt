package com.dot.gallery.feature_node.data.util

import android.os.Environment
import android.provider.MediaStore
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.data.model.Media

// MediaProvider rejects other top-level directories even when the app holds MANAGE_MEDIA.
private val IMAGE_DIRECTORIES = setOf(
    Environment.DIRECTORY_DCIM,
    Environment.DIRECTORY_PICTURES,
)

private val VIDEO_DIRECTORIES = IMAGE_DIRECTORIES + Environment.DIRECTORY_MOVIES

private const val APP_MEDIA_DIRECTORY = "Android/media/"

internal class AlbumDestinationPolicy(mediaList: List<Media>) {

    private val allowedDirectories = when {
        mediaList.isEmpty() -> emptySet()
        mediaList.all { media -> media.mimeType.startsWith("video/") } -> VIDEO_DIRECTORIES
        else -> IMAGE_DIRECTORIES
    }

    private val sourceFolders = mediaList
        .map { media -> mediaFolder(path = media.path, relativePath = media.relativePath) }
        .toSet()

    // MediaProvider refuses to move another app's media within a volume, but it can be copied to
    // another volume and deleted from this one.
    private val appMediaVolumes = sourceFolders
        .filter { folder ->
            folder.relativePath.startsWith(prefix = APP_MEDIA_DIRECTORY, ignoreCase = true)
        }
        .map { folder -> folder.volume }
        .toSet()

    val canCopyToNewAlbum = mediaList.isNotEmpty()

    val canMoveToNewAlbum = canCopyToNewAlbum &&
        MediaStore.VOLUME_EXTERNAL_PRIMARY !in appMediaVolumes

    fun canCopyTo(album: Album): Boolean {
        val topLevelDirectory = album.relativePath.substringBefore("/")

        return allowedDirectories.any { directory ->
            directory.equals(other = topLevelDirectory, ignoreCase = true)
        }
    }

    fun canMoveTo(album: Album): Boolean {
        val albumFolder = mediaFolder(
            path = album.absolutePath,
            relativePath = album.relativePath,
        )
        val hasMediaOutsideAlbum = sourceFolders.any { folder -> folder != albumFolder }
        val canMoveIntoAlbum = hasMediaOutsideAlbum && albumFolder.volume !in appMediaVolumes

        return canMoveIntoAlbum && canCopyTo(album = album)
    }
}

private data class MediaFolder(
    val volume: String,
    val relativePath: String,
)

private fun mediaFolder(path: String, relativePath: String): MediaFolder {
    return MediaFolder(
        volume = resolveMediaStoreVolume(path = path).first,
        relativePath = relativePath.trimEnd('/') + "/",
    )
}
