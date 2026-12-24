package com.dot.gallery.feature_node.presentation.util

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.dot.gallery.feature_node.data.model.Media
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@Config(application = Application::class)
@RunWith(RobolectricTestRunner::class)
internal class ShareMediaTest {

    @Test
    fun shareMedia_videoWithoutDuration_isSharedAsVideo() {
        val image = media(id = 1L, mimeType = "image/jpeg")
        val video = media(id = 2L, mimeType = "video/mp4")

        assertEquals("video/*", sharedType(mediaList = listOf(video, video)))
        assertEquals("video/*,image/*", sharedType(mediaList = listOf(video, image)))
        assertEquals("image/*", sharedType(mediaList = listOf(image, image)))
    }

    private fun sharedType(mediaList: List<Media>): String? {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.shareMedia(mediaList = mediaList)
        val chooser = shadowOf(activity).nextStartedActivity
        return IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)?.type
    }

    private fun media(id: Long, mimeType: String): Media {
        return Media.UriMedia(
            id = id,
            label = "file",
            uri = Uri.parse("content://media/external_primary/file/$id"),
            path = "/storage/emulated/0/DCIM/file",
            relativePath = "DCIM/",
            albumID = 1L,
            albumLabel = "DCIM",
            timestamp = 1L,
            fullDate = "",
            mimeType = mimeType,
            favorite = 0,
            trashed = 0,
            size = 1L,
        )
    }
}
