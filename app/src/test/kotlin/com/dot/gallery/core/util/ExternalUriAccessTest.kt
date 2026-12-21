package com.dot.gallery.core.util

import android.app.Application
import android.net.Uri
import com.dot.gallery.BuildConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class ExternalUriAccessTest {

    @Test
    fun isViewableExternalUri_externalContentOrSharedFile_returnsTrue() {
        listOf(
            "content://media/external/images/media/1",
            "content://10@media/external/images/media/1",
            "content://com.example.provider/image",
            "file:///storage/emulated/0/DCIM/image.jpg",
        ).map(Uri::parse).forEach { uri ->
            assertTrue("$uri", isViewableExternalUri(uri = uri))
        }
    }

    @Test
    fun isViewableExternalUri_ownProviderUri_returnsFalse() {
        OWN_PROVIDER_URIS.forEach { uri ->
            assertFalse("$uri", isViewableExternalUri(uri = uri))
        }
    }

    @Test
    fun isViewableExternalUri_privateFileOrUnsupportedUri_returnsFalse() {
        listOf(
            "file:///data/data/${BuildConfig.APPLICATION_ID}/cache/image.jpg",
            "file:///data/user/0/${BuildConfig.APPLICATION_ID}/cache/image.jpg",
            "file:///storage/../data/data/${BuildConfig.APPLICATION_ID}/cache/image.jpg",
            "file:///storage/%2e%2e/data/data/${BuildConfig.APPLICATION_ID}/cache/image.jpg",
            "file:///proc/self/cwd/image.jpg",
            "https://example.com/image.jpg",
            "android.resource://${BuildConfig.APPLICATION_ID}/drawable/image",
            "content:opaque",
        ).map(Uri::parse).forEach { uri ->
            assertFalse("$uri", isViewableExternalUri(uri = uri))
        }
    }

    private companion object {
        val OWN_PROVIDER_URIS = listOf(
            BuildConfig.CONTENT_AUTHORITY,
            BuildConfig.CONTENT_AUTHORITY.uppercase(),
            "0@${BuildConfig.CONTENT_AUTHORITY}",
            "10@${BuildConfig.CONTENT_AUTHORITY}",
            "10%40${BuildConfig.CONTENT_AUTHORITY}",
        ).map { authority -> Uri.parse("content://$authority/shared_files/image.jpg") }
    }
}
