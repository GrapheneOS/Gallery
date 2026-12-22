package com.dot.gallery.feature_node.presentation.util

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.dot.gallery.feature_node.data.model.Media
import io.mockk.every
import io.mockk.mockk
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InitialSelectionTest {

    private val openedPhoto = media(id = 1L)
    private val nextPhoto = media(id = 2L)

    private var mediaList by mutableStateOf(listOf(openedPhoto))
    private var isSheetVisible by mutableStateOf(false)
    private var selection = emptyList<Media>()

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            selection = mediaList.rememberInitialSelection(isSheetVisible = isSheetVisible)
        }
        recompose()
    }

    @Test
    fun rememberInitialSelection_nextPhotoReplacesOpenedOne_isEmpty() {
        isSheetVisible = true
        recompose()

        mediaList = listOf(nextPhoto)
        recompose()

        assertEquals(emptyList<Media>(), selection)
    }

    @Test
    fun rememberInitialSelection_sheetOpenedForNextPhoto_containsNextPhoto() {
        mediaList = listOf(nextPhoto)
        isSheetVisible = true
        recompose()

        assertEquals(listOf(nextPhoto), selection)
    }

    private fun recompose() {
        Snapshot.sendApplyNotifications()
        ShadowLooper.idleMainLooper()
        ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(100))
    }

    private fun media(id: Long): Media {
        return mockk<Media> {
            every { this@mockk.id } returns id
        }
    }
}
