package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.ComponentCaller
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import com.dot.gallery.R
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
internal class SetWallpaperActivityTest {

    private val imageUri = Uri.parse("content://com.example.provider/images/7")

    @Test
    fun onCreate_rejectsMalformedRequestSilentlyAndFinishes() {
        ShadowToast.reset()
        val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(Uri.parse("file:///storage/emulated/0/DCIM/secret.jpg"), "image/jpeg")
        }

        val activity = Robolectric.buildActivity(SetWallpaperActivity::class.java, intent)
            .create()
            .get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun handleSetWallpaperIntent_rejectsUnauthorizedCallerSilentlyAndFinishes() {
        ShadowToast.reset()
        val activity = createActivityForDispatch()
        val caller = externalCaller(uri = imageUri, permission = PackageManager.PERMISSION_DENIED)

        activity.handleSetWallpaperIntent(
            requestIntent = attachDataIntent(imageUri),
            caller = caller,
            resolveWallpaperCropIntent = stubResolver(resolvedIntent = targetIntent(imageUri)),
        )

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun handleSetWallpaperIntent_authorizedCallerLaunchesExplicitTargetAndFinishes() {
        ShadowToast.reset()
        val activity = createActivityForDispatch()
        val caller = externalCaller(uri = imageUri, permission = PackageManager.PERMISSION_GRANTED)

        activity.handleSetWallpaperIntent(
            requestIntent = attachDataIntent(imageUri),
            caller = caller,
            resolveWallpaperCropIntent = stubResolver(resolvedIntent = targetIntent(imageUri)),
        )

        val startedIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(startedIntent)
        assertEquals(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, startedIntent.action)
        assertEquals(TARGET_COMPONENT, startedIntent.component)
        assertEquals(imageUri, startedIntent.data)
        assertTrue((startedIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNull(ShadowToast.getTextOfLatestToast())
        assertTrue(activity.isFinishing)
    }

    @Test
    fun handleSetWallpaperIntent_showsErrorToastAndFinishesWhenNoHandlerResolves() {
        ShadowToast.reset()
        val activity = createActivityForDispatch()

        activity.handleSetWallpaperIntent(
            requestIntent = attachDataIntent(imageUri),
            caller = internalCaller(),
            resolveWallpaperCropIntent = stubResolver(resolvedIntent = null),
        )

        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(
            activity.getString(R.string.set_wallpaper_error),
            ShadowToast.getTextOfLatestToast(),
        )
        assertTrue(activity.isFinishing)
    }

    @Test
    fun handleSetWallpaperIntent_showsErrorToastAndFinishesWhenStartActivityThrows() {
        val exceptions = listOf(
            ActivityNotFoundException("missing activity"),
            SecurityException("permission denied"),
        )

        exceptions.forEach { exception ->
            ShadowToast.reset()
            val activity = createActivityForDispatch()

            activity.handleSetWallpaperIntent(
                requestIntent = attachDataIntent(imageUri),
                caller = internalCaller(),
                resolveWallpaperCropIntent = stubResolver(resolvedIntent = targetIntent(imageUri)),
                launchActivity = { throw exception },
            )

            assertEquals(
                activity.getString(R.string.set_wallpaper_error),
                ShadowToast.getTextOfLatestToast(),
            )
            assertTrue(activity.isFinishing)
        }
    }

    private fun createActivityForDispatch(): SetWallpaperActivity {
        val activity = Robolectric.buildActivity(SetWallpaperActivity::class.java, Intent())
            .create()
            .get()
        shadowOf(activity).resetIsFinishing()
        assertFalse(activity.isFinishing)
        return activity
    }

    private fun stubResolver(resolvedIntent: Intent?): ResolveWallpaperCropIntent {
        return mockk<ResolveWallpaperCropIntent>().apply {
            every { this@apply.invoke(any()) } returns resolvedIntent
        }
    }

    private fun targetIntent(uri: Uri): Intent {
        return Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER).apply {
            component = TARGET_COMPONENT
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
            every { uid } returns Process.myUid() + 1
            every {
                checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } returns permission
        }
    }

    private fun internalCaller(): ComponentCaller {
        return mockk<ComponentCaller>().apply {
            every { uid } returns Process.myUid()
        }
    }

    private companion object {
        val TARGET_COMPONENT = ComponentName(
            ResolveWallpaperCropIntent.PREFERRED_SYSTEM_WALLPAPER_PACKAGE,
            "com.android.wallpaper.picker.StandalonePreviewActivity",
        )
    }
}
