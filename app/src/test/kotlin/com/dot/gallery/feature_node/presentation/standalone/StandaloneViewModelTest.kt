package com.dot.gallery.feature_node.presentation.standalone

import android.net.Uri
import com.dot.gallery.core.Resource
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.repository.MediaRepository
import com.dot.gallery.feature_node.data.repository.MediaStoreUriRepository
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
internal class StandaloneViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun fileUri_opensItsMediaStorePhotoAmongAlbumPhotos() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            val album = listOf(media(mediaId = 11L), media(mediaId = 10L))
            val viewModel = viewModel(
                resolvedUri = MEDIA_URI,
                result = Resource.Success(data = album),
            )

            advanceUntilIdle()

            assertEquals(album, viewModel.mediaState.value.media)
            assertEquals(10L, viewModel.mediaId.value)
        }
    }

    @Test
    fun fileUriUnknownToMediaStore_isShownAsFile() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            val viewModel = viewModel(
                resolvedUri = FILE_URI,
                result = Resource.Error(message = "Media could not be opened"),
            )

            advanceUntilIdle()

            val state = viewModel.mediaState.value
            assertFalse(state.isLoading)
            assertEquals(listOf(FILE_URI), state.media.map { media -> media.uri })
        }
    }

    private fun viewModel(
        resolvedUri: Uri,
        result: Resource<List<Media.UriMedia>>,
    ): StandaloneViewModel {
        val repository = mockk<MediaRepository>()
        every {
            repository.getMediaListByUris(
                listOfUris = listOf(resolvedUri),
                reviewMode = false,
                onlyMatching = false,
            )
        } returns flowOf(result)
        val mediaStoreUriRepository = mockk<MediaStoreUriRepository>()
        coEvery {
            mediaStoreUriRepository.replaceFileUris(uris = listOf(FILE_URI))
        } returns listOf(resolvedUri)

        return StandaloneViewModel(
            applicationContext = RuntimeEnvironment.getApplication(),
            repository = repository,
            mediaStoreUriRepository = mediaStoreUriRepository,
            distributor = mockk(relaxed = true),
            reviewMode = false,
            secureReviewMode = false,
            dataList = listOf(FILE_URI),
        )
    }

    private fun media(mediaId: Long): Media.UriMedia {
        return mockk {
            every { id } returns mediaId
        }
    }

    companion object {
        private val FILE_URI = Uri.parse("file:///storage/emulated/0/Pictures/photo.jpg")
        private val MEDIA_URI = Uri.parse("content://media/external_primary/images/media/10")
    }
}
