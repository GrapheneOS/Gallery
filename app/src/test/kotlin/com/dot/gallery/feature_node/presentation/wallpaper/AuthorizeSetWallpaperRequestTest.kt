package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.ComponentCaller
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import com.dot.gallery.BuildConfig
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
internal class AuthorizeSetWallpaperRequestTest {

    private val ownUid = Process.myUid()
    private val externalUid = ownUid + 1
    private val authorizeSetWallpaperRequest = AuthorizeSetWallpaperRequest(
        ownContentAuthority = BuildConfig.CONTENT_AUTHORITY,
        ownUid = ownUid,
    )

    @Test
    fun invoke_acceptsAuthorizedExternalCallerAndPreservesExactUri() {
        val uri = Uri.parse("content://media/external/images/media/42?token=abc")
        val caller = externalCaller(uri = uri, permission = PackageManager.PERMISSION_GRANTED)

        val result = authorizeSetWallpaperRequest(
            intent = attachDataIntent(uri),
            caller = caller,
        )

        assertSame(uri, result)
        verify(exactly = 1) {
            caller.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    @Test
    fun invoke_acceptsAuthorizedCrossProfileNumericUserIdUri() {
        val uri = Uri.parse("content://10@media/external/images/media/42")
        val caller = externalCaller(uri = uri, permission = PackageManager.PERMISSION_GRANTED)

        val result = authorizeSetWallpaperRequest(
            intent = attachDataIntent(uri),
            caller = caller,
        )

        assertSame(uri, result)
        verify(exactly = 1) {
            caller.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    @Test
    fun invoke_acceptsInternalCallerIncludingOwnFileProviderAuthority() {
        val uris = listOf(
            Uri.parse("content://media/external/images/media/42"),
            Uri.parse("content://${BuildConfig.CONTENT_AUTHORITY}/shared_files/image.jpg"),
        )
        val caller = mockk<ComponentCaller>(relaxed = true)
        every { caller.uid } returns ownUid

        uris.forEach { uri ->
            assertSame(
                uri,
                authorizeSetWallpaperRequest(
                    intent = attachDataIntent(uri),
                    caller = caller,
                ),
            )
        }
        verify(exactly = 0) { caller.checkContentUriPermission(any(), any()) }
    }

    @Test
    fun invoke_rejectsNullIntentWrongActionAndMissingDataUri() {
        val caller = mockk<ComponentCaller>(relaxed = true)
        every { caller.uid } returns ownUid

        assertNull(authorizeSetWallpaperRequest(intent = null, caller = caller))
        assertNull(
            authorizeSetWallpaperRequest(
                intent = Intent(Intent.ACTION_VIEW).setData(Uri.parse("content://media/1")),
                caller = caller,
            ),
        )
        assertNull(
            authorizeSetWallpaperRequest(
                intent = Intent().setData(Uri.parse("content://media/1")),
                caller = caller,
            ),
        )
        assertNull(
            authorizeSetWallpaperRequest(
                intent = Intent(Intent.ACTION_ATTACH_DATA),
                caller = caller,
            ),
        )
    }

    @Test
    fun invoke_rejectsMalformedUnsupportedAndEncodedAtUris() {
        val caller = mockk<ComponentCaller>(relaxed = true)
        every { caller.uid } returns ownUid

        val ownAuthority = BuildConfig.CONTENT_AUTHORITY
        val invalidUris = listOf(
            Uri.parse("file:///storage/emulated/0/DCIM/image.jpg"),
            Uri.parse("https://example.com/image.jpg"),
            Uri.parse("CONTENT://media/external/images/media/1"),
            Uri.parse("content:opaque"),
            Uri.parse("content:///image/1"),
            Uri.parse("content://%20%20/image/1"),
            Uri.parse("content://media/external/images/media/1#fragment"),
            Uri.parse("content://@media/external/images/media/1"),
            Uri.parse("content://0@/image/1"),
            Uri.parse("content://user@media/external/images/media/1"),
            Uri.parse("content://user:pass@media/external/images/media/1"),
            Uri.parse("content://0@1@media/external/images/media/1"),
            Uri.parse("content://0%40media/external/images/media/1"),
            Uri.parse("content://0%40$ownAuthority/shared_files/image.jpg"),
        )

        invalidUris.forEach { uri ->
            assertNull(
                "Expected URI to be rejected: $uri",
                authorizeSetWallpaperRequest(
                    intent = attachDataIntent(uri),
                    caller = caller,
                ),
            )
        }
        verify(exactly = 0) { caller.checkContentUriPermission(any(), any()) }
    }

    @Test
    fun invoke_rejectsExternalCallerWithoutReadPermission() {
        val uri = Uri.parse("content://media/external/images/media/42")
        val caller = externalCaller(uri = uri, permission = PackageManager.PERMISSION_DENIED)

        assertNull(
            authorizeSetWallpaperRequest(
                intent = attachDataIntent(uri),
                caller = caller,
            ),
        )
    }

    @Test
    fun invoke_rejectsPermissionCheckExceptions() {
        val uri = Uri.parse("content://com.example.provider/image/1")
        val exceptions = listOf(
            IllegalArgumentException("not in launch grant set"),
            SecurityException("caller cannot access URI"),
        )

        exceptions.forEach { exception ->
            val caller = mockk<ComponentCaller>()
            every { caller.uid } returns externalUid
            every {
                caller.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } throws exception

            assertNull(
                authorizeSetWallpaperRequest(
                    intent = attachDataIntent(uri),
                    caller = caller,
                ),
            )
        }
    }

    @Test
    fun invoke_rejectsExternalCallerTargetingOwnFileProviderAuthority() {
        val ownAuthority = BuildConfig.CONTENT_AUTHORITY
        val ownAuthorityUris = listOf(
            Uri.parse("content://$ownAuthority/shared_files/image.jpg"),
            Uri.parse("content://${ownAuthority.uppercase()}/shared_files/image.jpg"),
            Uri.parse("content://0@$ownAuthority/shared_files/image.jpg"),
            Uri.parse("content://10@${ownAuthority.uppercase()}/shared_files/image.jpg"),
        )

        ownAuthorityUris.forEach { uri ->
            val caller = externalCaller(uri = uri, permission = PackageManager.PERMISSION_GRANTED)

            assertNull(
                "Expected own FileProvider URI to be rejected for external caller: $uri",
                authorizeSetWallpaperRequest(
                    intent = attachDataIntent(uri),
                    caller = caller,
                ),
            )
            verify(exactly = 0) { caller.checkContentUriPermission(any(), any()) }
        }
    }

    private fun attachDataIntent(uri: Uri): Intent {
        return Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(uri, "image/jpeg")
        }
    }

    private fun externalCaller(
        uri: Uri,
        permission: Int,
    ): ComponentCaller {
        return mockk<ComponentCaller>().apply {
            every { uid } returns externalUid
            every {
                checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } returns permission
        }
    }
}
