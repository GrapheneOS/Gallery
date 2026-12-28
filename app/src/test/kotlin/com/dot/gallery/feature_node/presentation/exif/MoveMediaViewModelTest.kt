package com.dot.gallery.feature_node.presentation.exif

import androidx.lifecycle.ViewModelStore
import com.dot.gallery.core.MediaHandler
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class MoveMediaViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val mediaHandler = mockk<MediaHandler>()
    private val viewModel = MoveMediaViewModel(mediaHandler = mediaHandler)
    private val firstMedia = mockk<Media>()
    private val secondMedia = mockk<Media>()

    @Test
    fun onWriteAccessGranted_whileAnotherMoveRuns_doesNotStartSecondMove() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            coEvery { mediaHandler.moveMedia(media = any<Media>(), newPath = any()) } coAnswers {
                CompletableDeferred<Boolean>().await()
            }
            requestMove(destinationPath = FIRST_ALBUM)
            runCurrent()

            requestMove(destinationPath = SECOND_ALBUM)
            runCurrent()

            coVerify(exactly = 0) {
                mediaHandler.moveMedia(media = any<Media>(), newPath = SECOND_ALBUM)
            }
            viewModel.clear()
        }
    }

    @Test
    fun onWriteAccessGranted_afterCancellation_movesNothing() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            viewModel.onWriteAccessRequested(
                mediaList = listOf(firstMedia),
                destinationPath = FIRST_ALBUM,
            )
            viewModel.onMoveCancelled()

            viewModel.onWriteAccessGranted()
            advanceUntilIdle()

            assertEquals(MoveMediaUiState.Selecting, viewModel.uiState.value)
        }
    }

    @Test
    fun uiState_oneOfTwoMediaMoved_exposesHalfProgress() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            coEvery {
                mediaHandler.moveMedia(media = firstMedia, newPath = FIRST_ALBUM)
            } returns true
            coEvery {
                mediaHandler.moveMedia(media = secondMedia, newPath = FIRST_ALBUM)
            } coAnswers {
                CompletableDeferred<Boolean>().await()
            }

            requestMove(destinationPath = FIRST_ALBUM)
            runCurrent()

            assertEquals(MoveMediaUiState.Moving(progress = 0.5f), viewModel.uiState.value)
            viewModel.clear()
        }
    }

    @Test
    fun uiState_allMediaMoved_exposesSuccess() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            coEvery { mediaHandler.moveMedia(media = any<Media>(), newPath = FIRST_ALBUM) } returns true

            requestMove(destinationPath = FIRST_ALBUM)
            advanceUntilIdle()

            assertEquals(MoveMediaUiState.Succeeded, viewModel.uiState.value)
        }
    }

    @Test
    fun uiState_mediaNotMoved_exposesFailure() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            coEvery { mediaHandler.moveMedia(media = any<Media>(), newPath = FIRST_ALBUM) } returns false

            requestMove(destinationPath = FIRST_ALBUM)
            advanceUntilIdle()

            assertEquals(MoveMediaUiState.Failed, viewModel.uiState.value)
        }
    }

    @Test
    fun onWriteAccessGranted_afterHandledFailure_startsNewMove() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            coEvery {
                mediaHandler.moveMedia(media = any<Media>(), newPath = FIRST_ALBUM)
            } returns false
            coEvery {
                mediaHandler.moveMedia(media = any<Media>(), newPath = SECOND_ALBUM)
            } returns true
            requestMove(destinationPath = FIRST_ALBUM)
            advanceUntilIdle()
            viewModel.onResultHandled()

            requestMove(destinationPath = SECOND_ALBUM)
            advanceUntilIdle()

            assertEquals(MoveMediaUiState.Succeeded, viewModel.uiState.value)
        }
    }

    private fun requestMove(destinationPath: String) {
        viewModel.onWriteAccessRequested(
            mediaList = listOf(firstMedia, secondMedia),
            destinationPath = destinationPath,
        )
        viewModel.onWriteAccessGranted()
    }

    private fun MoveMediaViewModel.clear() {
        ViewModelStore().apply { put("viewModel", this@clear) }.clear()
    }

    private companion object {
        const val FIRST_ALBUM = "/storage/71F8-2C0A/Pictures/First/"
        const val SECOND_ALBUM = "/storage/71F8-2C0A/Pictures/Second/"
    }
}
