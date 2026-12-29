package com.dot.gallery.feature_node.presentation.mediaview

import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.presentation.mediaview.MediaViewViewModel.MediaViewEvent
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class MediaViewViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val rotation = MutableStateFlow(createWorkInfo(state = WorkInfo.State.RUNNING))
    private val workManager = mockk<WorkManager> {
        every {
            enqueueUniqueWork(any<String>(), any(), any<OneTimeWorkRequest>())
        } returns mockk()
        every { getWorkInfoByIdFlow(any()) } returns rotation
    }
    private val photo = mockk<Media.UriMedia> {
        every { id } returns 1L
        every { uri } returns mockk<Uri> {
            every { this@mockk.toString() } returns PHOTO_URI
        }
        every { mimeType } returns "image/jpeg"
    }
    private val viewModel = MediaViewViewModel(
        context = mockk(),
        workManager = workManager,
        repository = mockk(),
        motionPhotoRepository = mockk(),
    )

    @Test
    fun rotateImage_whileTheSamePhotoIsBeingSaved_doesNotRotateItTwice() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            viewModel.rotateImage(media = photo, degrees = 90)
            advanceUntilIdle()

            viewModel.rotateImage(media = photo, degrees = 90)

            verifyRotationCount(expected = 1)
        }
    }

    @Test
    fun rotateImage_afterThePhotoWasSaved_rotatesItAgain() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            viewModel.rotateImage(media = photo, degrees = 90)
            rotation.value = createWorkInfo(state = WorkInfo.State.SUCCEEDED)
            advanceUntilIdle()

            viewModel.rotateImage(media = photo, degrees = 90)

            verifyRotationCount(expected = 2)
        }
    }

    @Test
    fun rotateImage_photoWasSaved_reportsThatPhoto() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            val events = mutableListOf<MediaViewEvent>()
            backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
                viewModel.uiEvents.collect(events::add)
            }
            viewModel.rotateImage(media = photo, degrees = 90)

            rotation.value = createWorkInfo(state = WorkInfo.State.SUCCEEDED)
            advanceUntilIdle()

            assertEquals(listOf(MediaViewEvent.RotationSaved(mediaId = 1L)), events)
        }
    }

    private fun verifyRotationCount(expected: Int) {
        verify(exactly = expected) {
            workManager.enqueueUniqueWork(
                match<String> { name -> name.contains(PHOTO_URI) },
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                any<OneTimeWorkRequest>(),
            )
        }
    }

    private fun createWorkInfo(state: WorkInfo.State): WorkInfo {
        return WorkInfo(id = UUID.randomUUID(), state = state, tags = emptySet())
    }

    private companion object {
        private const val PHOTO_URI = "content://photos/1"
    }
}
