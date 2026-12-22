package com.dot.gallery.feature_node.data.util

import android.app.Application
import android.net.Uri
import android.os.Environment
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.data.model.Media
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlbumDestinationPolicyTest {

    private val primaryStorage = Environment.getExternalStorageDirectory().path

    @Test
    fun canCopyTo_picturesAlbumForImage_returnsTrue() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "Pictures/Trip/"))

        assertTrue(canCopy)
    }

    @Test
    fun canCopyTo_directoryNameInDifferentCase_returnsTrue() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "pictures/Trip/"))

        assertTrue(canCopy)
    }

    @Test
    fun canCopyTo_downloadAlbum_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "Download/Trip/"))

        assertFalse(canCopy)
    }

    @Test
    fun canCopyTo_storageRootAlbum_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "/"))

        assertFalse(canCopy)
    }

    @Test
    fun canCopyTo_moviesAlbumForVideos_returnsTrue() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(video()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "Movies/Trip/"))

        assertTrue(canCopy)
    }

    @Test
    fun canCopyTo_moviesAlbumForMixedSelection_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(video(), image()))

        val canCopy = policy.canCopyTo(album = album(relativePath = "Movies/Trip/"))

        assertFalse(canCopy)
    }

    @Test
    fun canCopyTo_appMediaSource_returnsTrue() {
        val source = image(relativePath = "Android/media/com.example.chat/Photos/")
        val policy = AlbumDestinationPolicy(mediaList = listOf(source))

        val canCopy = policy.canCopyTo(album = album(relativePath = "Pictures/Trip/"))

        assertTrue(canCopy)
    }

    @Test
    fun canMoveToNewAlbum_appMediaOnPrimaryStorage_returnsFalse() {
        val appMedia = image(relativePath = "Android/media/com.example.chat/Photos/")
        val policy = AlbumDestinationPolicy(mediaList = listOf(image(), appMedia))

        val canMove = policy.canMoveToNewAlbum

        assertFalse(canMove)
    }

    @Test
    fun canMoveToNewAlbum_appMediaOnSdCard_returnsTrue() {
        val appMedia = image(
            relativePath = "Android/media/com.example.chat/Photos/",
            volume = SD_CARD,
        )
        val policy = AlbumDestinationPolicy(mediaList = listOf(appMedia))

        val canMove = policy.canMoveToNewAlbum

        assertTrue(canMove)
    }

    @Test
    fun canCopyTo_noMedia_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = emptyList())

        val canCopy = policy.canCopyTo(album = album(relativePath = "Pictures/Trip/"))

        assertFalse(canCopy)
    }

    @Test
    fun canCopyToNewAlbum_noMedia_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = emptyList())

        val canCopy = policy.canCopyToNewAlbum

        assertFalse(canCopy)
    }

    @Test
    fun canMoveToNewAlbum_noMedia_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = emptyList())

        val canMove = policy.canMoveToNewAlbum

        assertFalse(canMove)
    }

    @Test
    fun canMoveTo_albumOnAnotherVolume_returnsTrue() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canMove = policy.canMoveTo(
            album = album(volume = SD_CARD, relativePath = "DCIM/Camera/"),
        )

        assertTrue(canMove)
    }

    @Test
    fun canMoveTo_appMediaOnSameVolume_returnsFalse() {
        val appMedia = image(relativePath = "Android/media/com.example.chat/Photos/")
        val policy = AlbumDestinationPolicy(mediaList = listOf(image(), appMedia))

        val canMove = policy.canMoveTo(album = album(relativePath = "Pictures/Trip/"))

        assertFalse(canMove)
    }

    @Test
    fun canMoveTo_appMediaOnAnotherVolume_returnsTrue() {
        val appMedia = image(relativePath = "Android/media/com.example.chat/Photos/")
        val policy = AlbumDestinationPolicy(mediaList = listOf(image(), appMedia))

        val canMove = policy.canMoveTo(
            album = album(volume = SD_CARD, relativePath = "Pictures/Trip/"),
        )

        assertTrue(canMove)
    }

    @Test
    fun canMoveTo_downloadAlbum_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canMove = policy.canMoveTo(album = album(relativePath = "Download/Trip/"))

        assertFalse(canMove)
    }

    @Test
    fun canMoveTo_allMediaAlreadyInAlbum_returnsFalse() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image(), image()))

        val canMove = policy.canMoveTo(album = album(relativePath = "DCIM/Camera/"))

        assertFalse(canMove)
    }

    @Test
    fun canMoveTo_someMediaOutsideAlbum_returnsTrue() {
        val otherImage = image(relativePath = "Pictures/Trip/")
        val policy = AlbumDestinationPolicy(mediaList = listOf(image(), otherImage))

        val canMove = policy.canMoveTo(album = album(relativePath = "DCIM/Camera/"))

        assertTrue(canMove)
    }

    @Test
    fun canMoveTo_differentFolderWithSameLabel_returnsTrue() {
        val policy = AlbumDestinationPolicy(mediaList = listOf(image()))

        val canMove = policy.canMoveTo(album = album(relativePath = "Pictures/Camera/"))

        assertTrue(canMove)
    }

    private fun image(
        relativePath: String = "DCIM/Camera/",
        volume: String = primaryStorage,
    ): Media {
        return media(
            volume = volume,
            label = "photo.jpg",
            relativePath = relativePath,
            mimeType = "image/jpeg",
        )
    }

    private fun video(): Media {
        return media(
            volume = primaryStorage,
            label = "video.mp4",
            relativePath = "DCIM/Camera/",
            mimeType = "video/mp4",
        )
    }

    private fun media(
        volume: String,
        label: String,
        relativePath: String,
        mimeType: String,
    ): Media {
        return Media.UriMedia(
            label = label,
            uri = Uri.EMPTY,
            path = "$volume/$relativePath$label",
            relativePath = relativePath,
            albumID = 1L,
            albumLabel = "Camera",
            timestamp = 0L,
            fullDate = "",
            mimeType = mimeType,
            favorite = 0,
            trashed = 0,
            size = 1L,
        )
    }

    private fun album(
        relativePath: String,
        volume: String = primaryStorage,
    ): Album {
        return Album(
            label = "Camera",
            uri = Uri.EMPTY,
            pathToThumbnail = "$volume/${relativePath.removePrefix("/")}cover.jpg",
            relativePath = relativePath,
            timestamp = 0L,
        )
    }

    private companion object {
        const val SD_CARD = "/storage/71F8-2C0A"
    }
}
