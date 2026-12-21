package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.Application
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class WallpaperCropIntentTest {

    private val wallpaperManager = mockk<WallpaperManager>()
    private val packageManager = mockk<PackageManager>()
    private val context = mockk<Context> {
        every { packageManager } returns this@WallpaperCropIntentTest.packageManager
    }

    @Before
    fun setUp() {
        mockkStatic(WallpaperManager::class)
        every { WallpaperManager.getInstance(context) } returns wallpaperManager
    }

    @After
    fun tearDown() {
        unmockkStatic(WallpaperManager::class)
    }

    @Test
    fun createWallpaperCropIntent_platformIntentHasPackage_returnsPlatformIntent() {
        every { wallpaperManager.getCropAndSetWallpaperIntent(IMAGE_URI) } returns
                Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, IMAGE_URI)
                    .setPackage(CROPPER_PACKAGE)

        val intent = createWallpaperCropIntent(context = context, imageUri = IMAGE_URI)

        assertEquals(CROPPER_PACKAGE, intent?.`package`)
        assertEquals(IMAGE_URI, intent?.data)
    }

    @Test
    fun createWallpaperCropIntent_platformHasNoCropper_returnsPreinstalledCropper() {
        platformHasNoCropper()
        installedCroppers(
            cropper(packageName = "com.example.malicious", applicationFlags = 0),
            cropper(packageName = CROPPER_PACKAGE, applicationFlags = ApplicationInfo.FLAG_SYSTEM),
        )

        val intent = createWallpaperCropIntent(context = context, imageUri = IMAGE_URI)

        assertEquals(ComponentName(CROPPER_PACKAGE, CROPPER_ACTIVITY), intent?.component)
        assertEquals(IMAGE_URI, intent?.data)
        assertNotEquals(0, (intent?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun createWallpaperCropIntent_onlyUserInstalledCroppers_returnsNull() {
        platformHasNoCropper()
        installedCroppers(cropper(packageName = "com.example.malicious", applicationFlags = 0))

        assertNull(createWallpaperCropIntent(context = context, imageUri = IMAGE_URI))
    }

    @Test
    fun createWallpaperCropIntent_platformIntentHasNoTarget_returnsNull() {
        every { wallpaperManager.getCropAndSetWallpaperIntent(IMAGE_URI) } returns
                Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, IMAGE_URI)
        installedCroppers()

        assertNull(createWallpaperCropIntent(context = context, imageUri = IMAGE_URI))
    }

    private fun platformHasNoCropper() {
        every {
            wallpaperManager.getCropAndSetWallpaperIntent(IMAGE_URI)
        } throws IllegalArgumentException()
    }

    private fun installedCroppers(vararg croppers: ResolveInfo) {
        every {
            packageManager.queryIntentActivities(any(), any<Int>())
        } returns croppers.toList()
    }

    private fun cropper(packageName: String, applicationFlags: Int): ResolveInfo {
        return ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = CROPPER_ACTIVITY
                applicationInfo = ApplicationInfo().apply { flags = applicationFlags }
            }
        }
    }

    private companion object {
        const val CROPPER_PACKAGE = "com.example.cropper"
        const val CROPPER_ACTIVITY = "com.example.cropper.CropActivity"
        val IMAGE_URI: Uri = Uri.parse("content://media/external/images/media/1")
    }
}
