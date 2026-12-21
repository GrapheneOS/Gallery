package com.dot.gallery.core.util

import android.app.Application
import android.app.ComponentCaller
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import com.dot.gallery.BuildConfig
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class ExternalUriAccessTest {

    private val context = mockk<Context> {
        every {
            checkContentUriPermissionFull(
                any(),
                any(),
                EXTERNAL_UID,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } returns PackageManager.PERMISSION_GRANTED
    }

    @Test
    fun canUseCallerDataUri_callerCanReadProviderUri_returnsTrue() {
        assertTrue(canUse(uri = PROVIDER_URI, caller = externalCaller()))
    }

    @Test
    fun canUseCallerDataUri_callerCannotReadProviderUri_returnsFalse() {
        val caller = externalCaller(permission = PackageManager.PERMISSION_DENIED)

        assertFalse(canUse(uri = PROVIDER_URI, caller = caller))
    }

    @Test
    fun canUseCallerDataUri_providerUriWithOnlyGrantFlag_returnsFalse() {
        assertFalse(
            canUse(
                uri = PROVIDER_URI,
                caller = externalCaller(permission = PackageManager.PERMISSION_DENIED),
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ),
        )
    }

    @Test
    fun canUseCallerDataUri_platformRefusesToAnswer_returnsFalse() {
        listOf(IllegalArgumentException(), SecurityException()).forEach { failure ->
            val caller = mockk<ComponentCaller> {
                every { uid } returns EXTERNAL_UID
                every { checkContentUriPermission(any(), any()) } throws failure
            }

            assertFalse(canUse(uri = PROVIDER_URI, caller = caller))
        }
    }

    @Test
    fun canUseCallerDataUri_mediaStoreUriWithReadGrant_returnsTrue() {
        val caller = externalCaller(
            callerUid = Process.INVALID_UID,
            permission = PackageManager.PERMISSION_DENIED,
        )

        MEDIA_STORE_URIS.forEach { uri ->
            assertTrue(
                "$uri",
                canUse(
                    uri = uri,
                    caller = caller,
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
                ),
            )
        }
    }

    @Test
    fun canUseCallerDataUri_unknownCallerWithoutReadGrant_returnsFalse() {
        val caller = externalCaller(callerUid = Process.INVALID_UID)

        listOf(0, Intent.FLAG_GRANT_WRITE_URI_PERMISSION).forEach { flags ->
            MEDIA_STORE_URIS.forEach { uri ->
                assertFalse("$uri $flags", canUse(uri = uri, caller = caller, flags = flags))
            }
        }
    }

    @Test
    fun canUseCallerDataUri_knownCallerCanReadMediaStoreUri_returnsTrue() {
        assertTrue(canUse(uri = MEDIA_URI, caller = externalCaller()))
    }

    @Test
    fun canUseCallerDataUri_knownCallerCannotReadMediaStoreUri_returnsFalse() {
        every {
            context.checkContentUriPermissionFull(any(), any(), any(), any())
        } returns PackageManager.PERMISSION_DENIED

        assertFalse(canUse(uri = MEDIA_URI, caller = externalCaller()))
    }

    @Test
    fun canUseCallerDataUri_mediaStoreUriOfAnotherTable_returnsFalse() {
        val callers = listOf(externalCaller(), externalCaller(callerUid = Process.INVALID_UID))

        NON_ITEM_MEDIA_STORE_URIS.forEach { uri ->
            callers.forEach { caller ->
                assertFalse(
                    "$uri",
                    canUse(
                        uri = uri,
                        caller = caller,
                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    ),
                )
            }
        }
    }

    @Test
    fun canUseCallerDataUri_ownProviderUriWithPermissionAndGrant_returnsFalse() {
        OWN_PROVIDER_URIS.forEach { uri ->
            assertFalse(
                "$uri",
                canUse(
                    uri = uri,
                    caller = externalCaller(),
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
                ),
            )
        }
    }

    @Test
    fun canUseCallerDataUri_ownCaller_returnsTrue() {
        (OWN_PROVIDER_URIS + MEDIA_STORE_URIS + PROVIDER_URI).forEach { uri ->
            assertTrue("$uri", canUse(uri = uri, caller = ownCaller()))
        }
    }

    @Test
    fun canUseCallerDataUri_missingOrUnsupportedUri_returnsFalse() {
        val unsupportedUris = listOf(
            "file:///storage/emulated/0/DCIM/image.jpg",
            "https://example.com/image.jpg",
            "content:opaque",
            "content:///image/1",
            "/image/1",
        ).map(Uri::parse)

        (unsupportedUris + null).forEach { uri ->
            listOf(externalCaller(), ownCaller()).forEach { caller ->
                assertFalse(
                    "$uri",
                    canUse(
                        uri = uri,
                        caller = caller,
                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    ),
                )
            }
        }
    }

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

    private fun canUse(uri: Uri?, caller: ComponentCaller, flags: Int = 0): Boolean {
        return canUseCallerDataUri(
            context = context,
            launchIntent = Intent(Intent.ACTION_EDIT, uri).setFlags(flags),
            caller = caller,
        )
    }

    private fun ownCaller(): ComponentCaller {
        return mockk { every { uid } returns Process.myUid() }
    }

    private fun externalCaller(
        callerUid: Int = EXTERNAL_UID,
        permission: Int = PackageManager.PERMISSION_GRANTED,
    ): ComponentCaller {
        return mockk {
            every { uid } returns callerUid
            every {
                checkContentUriPermission(any(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } returns permission
        }
    }

    private companion object {
        const val REDACTED_ID = "RUID0123456789abcdef0123456789abcdef"
        val EXTERNAL_UID = Process.myUid() + 1
        val MEDIA_URI: Uri = Uri.parse("content://media/external/images/media/1")
        val PROVIDER_URI: Uri = Uri.parse("content://com.example.provider/image/1")
        val MEDIA_STORE_URIS = listOf(
            MEDIA_URI,
            Uri.parse("content://0@media/external/images/media/1"),
            Uri.parse("content://media/external_primary/images/media/1"),
            Uri.parse("content://media/1234-5678/video/media/1"),
            Uri.parse("content://media/external/file/1"),
            Uri.parse("content://media/external/downloads/1"),
            Uri.parse("content://media/external/images/media/$REDACTED_ID"),
            Uri.parse("content://media/external/video/media/$REDACTED_ID"),
            Uri.parse("content://media/external/file/$REDACTED_ID"),
            Uri.parse("content://media/picker/0/com.example.picker/media/1"),
            Uri.parse("content://media/picker.location-true/0/com.example.picker/media/1"),
            Uri.parse("content://media/picker_get_content/0/com.example.picker/media/1"),
            Uri.parse("content://media/picker_transcoded/0/com.example.picker/media/1"),
        )
        val NON_ITEM_MEDIA_STORE_URIS = listOf(
            "content://media",
            "content://media/external/images/thumbnails/1",
            "content://0@media/external/images/thumbnails/1",
            "content://media/external_primary/images/thumbnails/1",
            "content://media/external/images/thumbnails/$REDACTED_ID",
            "content://media/external/video/thumbnails/1",
            "content://media/external/audio/albumart/1",
            "content://media/external/audio/media/1",
            "content://media/internal/audio/media/1",
            "content://media/internal/images/media/1",
            "content://media/internal/file/1",
            "content://media/external/images/media",
            "content://media/external/images/media/1/thumbnail/1",
            "content://media/external/images%2Fmedia/1",
            "content://media/picker/1",
            "content://media/picker.location-true/1",
            "content://media/picker/0/com.example.picker/albums/1",
        ).map(Uri::parse)
        val OWN_PROVIDER_URIS = listOf(
            BuildConfig.CONTENT_AUTHORITY,
            BuildConfig.CONTENT_AUTHORITY.uppercase(),
            "0@${BuildConfig.CONTENT_AUTHORITY}",
            "10@${BuildConfig.CONTENT_AUTHORITY}",
            "10%40${BuildConfig.CONTENT_AUTHORITY}",
        ).map { authority -> Uri.parse("content://$authority/shared_files/image.jpg") }
    }
}
