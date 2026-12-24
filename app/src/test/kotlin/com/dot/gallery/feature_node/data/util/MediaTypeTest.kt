package com.dot.gallery.feature_node.data.util

import android.net.Uri
import com.dot.gallery.feature_node.data.model.Media
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
internal class MediaTypeTest {

    @Test
    fun isVideo_unknownDuration_isTrue() {
        assertTrue(media(mimeType = "video/mp4", duration = null).isVideo)
    }

    @Test
    fun isVideo_image_isFalse() {
        assertFalse(media(mimeType = "image/jpeg", duration = null).isVideo)
    }

    private fun media(mimeType: String, duration: String?): Media {
        return Media.UriMedia(
            id = 42L,
            label = "clip",
            uri = Uri.parse("content://media/external_primary/file/42"),
            path = "/storage/emulated/0/Movies/clip",
            relativePath = "Movies/",
            albumID = 1L,
            albumLabel = "Movies",
            timestamp = 1L,
            fullDate = "",
            mimeType = mimeType,
            favorite = 0,
            trashed = 0,
            size = 1L,
            duration = duration,
        )
    }
}
