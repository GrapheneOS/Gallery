package com.dot.gallery.feature_node.presentation.util

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalMaterial3Api::class)
class AppBottomSheetStateTest {

    private val materialSheetState = mockk<SheetState>()
    private val sheetState = AppBottomSheetState(sheetState = materialSheetState, isVisible = true)

    @Test
    fun dismiss_closingAnimationInterrupted_hidesSheet() {
        runTest {
            coEvery { materialSheetState.hide() } throws CancellationException("Interrupted")

            sheetState.dismiss()

            assertFalse(sheetState.isVisible)
        }
    }

    // The recreated activity restores the sheet and has to close it itself.
    @Test
    fun dismiss_callerCancelled_keepsSheetVisible() {
        runTest {
            coEvery { materialSheetState.hide() } coAnswers { awaitCancellation() }
            val dismissal = launch { sheetState.dismiss() }
            runCurrent()

            dismissal.cancel()
            advanceUntilIdle()

            assertTrue(sheetState.isVisible)
        }
    }
}
