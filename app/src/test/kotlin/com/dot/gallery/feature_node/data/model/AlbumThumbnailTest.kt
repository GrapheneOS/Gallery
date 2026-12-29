package com.dot.gallery.feature_node.data.model

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(application = Application::class)
@RunWith(RobolectricTestRunner::class)
internal class AlbumThumbnailTest {

    private val pickedCover = Uri.parse("content://media/external/images/media/20")

    @Test
    fun withPickedCovers_coverWasPicked_replacesOnlyThatCover() {
        val camera = createAlbum(id = 1L, generation = 5L)
        val downloads = createAlbum(id = 2L, generation = 7L)

        val albums = listOf(camera, downloads).withPickedCovers(
            thumbnails = listOf(AlbumThumbnail(albumId = camera.id, thumbnailUri = pickedCover)),
        )

        assertEquals(pickedCover, albums.first().uri)
        assertEquals(downloads, albums.last())
    }

    @Test
    fun withPickedCovers_photoOfAnotherAlbumWasEdited_changesAlbum() {
        val camera = createAlbum(id = 1L, generation = 5L)
        val downloads = createAlbum(id = 2L, generation = 7L)
        val thumbnails = listOf(AlbumThumbnail(albumId = camera.id, thumbnailUri = pickedCover))
        val oldAlbums = listOf(camera, downloads).withPickedCovers(thumbnails = thumbnails)

        val newAlbums = listOf(camera, downloads.copy(generation = 8L))
            .withPickedCovers(thumbnails = thumbnails)

        assertNotEquals(oldAlbums.first(), newAlbums.first())
    }

    private fun createAlbum(id: Long, generation: Long): Album {
        return Album(
            id = id,
            label = "Album $id",
            uri = Uri.parse("content://media/external/images/media/$id"),
            pathToThumbnail = "/storage/emulated/0/DCIM/$id/photo.jpg",
            relativePath = "DCIM/$id/",
            timestamp = 1L,
            generation = generation,
        )
    }
}
