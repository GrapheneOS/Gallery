package com.dot.gallery.feature_node.domain.model

import android.net.Uri
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.data.model.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
internal class MediaStateTest {

    @Test
    fun stateOfAlbum_albumWithMedia_isItsState() {
        val state = MediaState<Media.UriMedia>(isLoading = false)

        val actual = mapOf(ALBUM_ID to state).stateOfAlbum(folderIds = listOf(ALBUM_ID), albumState = AlbumState())

        assertSame(state, actual)
    }

    @Test
    fun stateOfAlbum_albumThatNoLongerExists_isNotLoading() {
        val actual = noMedia.stateOfAlbum(folderIds = listOf(ALBUM_ID), albumState = AlbumState(isLoading = false))

        assertFalse(actual.isLoading)
    }

    @Test
    fun stateOfAlbum_albumsOrTheirMediaNotReady_isLoading() {
        val albumsReady = albumState(album())

        for (albumState in listOf(AlbumState(isLoading = true), albumsReady)) {
            assertTrue(noMedia.stateOfAlbum(folderIds = listOf(ALBUM_ID), albumState = albumState).isLoading)
        }
    }

    @Test
    fun stateOfAlbum_anotherFolderBecameTheNewest_isStillItsState() {
        val opened = albumState(album(mergedAlbumIds = listOf(ALBUM_ID, OTHER_FOLDER_ID)))
        val afterDeletedPhoto = albumState(
            album(id = OTHER_FOLDER_ID, mergedAlbumIds = listOf(ALBUM_ID, OTHER_FOLDER_ID)),
        )
        val afterDeletedFolder = albumState(album(id = OTHER_FOLDER_ID))
        val state = MediaState<Media.UriMedia>(isLoading = false)
        val knownFolderIds = opened.foldersOfAlbum(knownFolderIds = listOf(ALBUM_ID))

        for (albumState in listOf(afterDeletedPhoto, afterDeletedFolder)) {
            val actual = mapOf(OTHER_FOLDER_ID to state).stateOfAlbum(
                folderIds = albumState.foldersOfAlbum(knownFolderIds = knownFolderIds),
                albumState = albumState,
            )

            assertSame(state, actual)
        }
    }

    @Test
    fun foldersOfAlbum_newerFolderIsMergedIntoIt_includesTheFolder() {
        val albumState = albumState(album(id = OTHER_FOLDER_ID, mergedAlbumIds = listOf(OTHER_FOLDER_ID, ALBUM_ID)))

        val folderIds = albumState.foldersOfAlbum(knownFolderIds = listOf(ALBUM_ID))

        assertEquals(listOf(ALBUM_ID, OTHER_FOLDER_ID), folderIds)
    }

    private fun albumState(album: Album): AlbumState {
        return AlbumState(albums = listOf(album), isLoading = false)
    }

    private fun album(id: Long = ALBUM_ID, mergedAlbumIds: List<Long> = emptyList()): Album {
        return Album(
            id = id,
            label = "Holiday",
            uri = Uri.parse("content://media/external_primary/images/media/1"),
            pathToThumbnail = "/storage/emulated/0/Pictures/Holiday/1.jpg",
            relativePath = "Pictures/Holiday/",
            timestamp = 1L,
            mergedAlbumIds = mergedAlbumIds,
        )
    }

    companion object {
        private const val ALBUM_ID = 42L
        private const val OTHER_FOLDER_ID = 43L
        private val noMedia = emptyMap<Long, MediaState<Media.UriMedia>>()
    }
}
