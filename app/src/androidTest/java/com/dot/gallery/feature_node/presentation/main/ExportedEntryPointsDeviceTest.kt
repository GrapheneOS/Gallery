package com.dot.gallery.feature_node.presentation.main

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.BuildConfig
import com.dot.gallery.feature_node.data.externalcrop.ExternalCropIntentParser
import com.dot.gallery.feature_node.presentation.edit.EditActivity
import com.dot.gallery.feature_node.presentation.edit.crop.CropActivity
import com.dot.gallery.feature_node.presentation.standalone.StandaloneActivity
import com.dot.gallery.feature_node.presentation.wallpaper.SetWallpaperActivity
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Starts our exported activities from the shell, which is another uid, as a foreign app would. */
@RunWith(AndroidJUnit4::class)
internal class ExportedEntryPointsDeviceTest {

    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val startedActivities = CopyOnWriteArrayList<Activity>()
    private lateinit var mediaUri: Uri

    @Before
    fun setUp() {
        mediaUri = requireNotNull(
            context.contentResolver.insert(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "EntryPoint-${System.nanoTime()}.png")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                },
            ),
        )
        requireNotNull(context.contentResolver.openOutputStream(mediaUri)).use { output ->
            Bitmap.createBitmap(IMAGE_SIZE, IMAGE_SIZE, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, output)
        }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { startedActivities.forEach(Activity::finish) }
        context.contentResolver.delete(mediaUri, null, null)
    }

    @Test
    fun editor_readableMedia_opens() {
        assertFalse(isRejected(activityClass = EditActivity::class.java, uri = mediaUri))
    }

    @Test
    fun editor_ownProviderUri_isRejected() {
        OWN_PROVIDER_URIS.forEach { uri ->
            assertTrue("$uri", isRejected(activityClass = EditActivity::class.java, uri = uri))
        }
    }

    @Test
    fun editor_missingUri_isRejected() {
        assertTrue(isRejected(activityClass = EditActivity::class.java, uri = null))
    }

    /** The shell can read any of these, so only our own check of the table can refuse them. */
    @Test
    fun editor_thumbnailWithIdOfPhoto_isRejected() {
        getThumbnailUris().forEach { uri ->
            assertTrue("$uri", isRejected(activityClass = EditActivity::class.java, uri = uri))
        }
    }

    @Test
    fun crop_readableMedia_opens() {
        assertFalse(
            isRejected(
                activityClass = CropActivity::class.java,
                uri = mediaUri,
                action = ExternalCropIntentParser.ACTION_CROP,
            ),
        )
    }

    @Test
    fun viewer_readableMedia_opens() {
        assertFalse(isRejected(activityClass = StandaloneActivity::class.java, uri = mediaUri))
    }

    @Test
    fun viewer_ownProviderUri_isRejected() {
        OWN_PROVIDER_URIS.forEach { uri ->
            assertTrue(
                "$uri",
                isRejected(activityClass = StandaloneActivity::class.java, uri = uri),
            )
        }
    }

    @Test
    fun viewer_privateFile_isRejected() {
        val privateFile = Uri.fromFile(context.cacheDir.resolve("image.png"))

        assertTrue(isRejected(activityClass = StandaloneActivity::class.java, uri = privateFile))
    }

    @Test
    fun wallpaper_readableMedia_isForwarded() {
        assertEquals(1, countForwardedWallpapers(uri = mediaUri))
    }

    @Test
    fun wallpaper_ownProviderUri_isNotForwarded() {
        OWN_PROVIDER_URIS.forEach { uri ->
            assertEquals("$uri", 0, countForwardedWallpapers(uri = uri))
        }
    }

    @Test
    fun wallpaper_thumbnailWithIdOfPhoto_isNotForwarded() {
        getThumbnailUris().forEach { uri ->
            assertEquals("$uri", 0, countForwardedWallpapers(uri = uri))
        }
    }

    private fun getThumbnailUris(): List<Uri> {
        val id = ContentUris.parseId(mediaUri)

        return listOf("images/thumbnails", "video/thumbnails", "audio/albumart").map { table ->
            Uri.parse("content://media/external/$table/$id")
        }
    }

    private fun isRejected(
        activityClass: Class<out Activity>,
        uri: Uri?,
        action: String = Intent.ACTION_VIEW,
    ): Boolean {
        val monitor = instrumentation.addMonitor(activityClass.name, null, false)

        try {
            startFromShell(activityClass = activityClass, uri = uri, action = action)
            val activity = monitor.waitForActivityWithTimeout(TIMEOUT_MILLIS)
            assertNotNull("${activityClass.simpleName} did not start for $uri", activity)
            startedActivities.add(activity)
            instrumentation.waitForIdleSync()

            return activity.isFinishing || activity.isDestroyed
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    /** Counts outgoing cropper launches and blocks them, so that no wallpaper ui opens. */
    private fun countForwardedWallpapers(uri: Uri): Int {
        val wallpaperMonitor = instrumentation.addMonitor(
            SetWallpaperActivity::class.java.name,
            null,
            false,
        )
        val forwardedIntents = CopyOnWriteArrayList<Intent>()
        val cropperMonitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
                forwardedIntents.add(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(cropperMonitor)

        try {
            startFromShell(activityClass = SetWallpaperActivity::class.java, uri = uri)
            assertNotNull(wallpaperMonitor.waitForActivityWithTimeout(TIMEOUT_MILLIS))
            instrumentation.waitForIdleSync()
            forwardedIntents.forEach { intent ->
                assertTrue("$intent", intent.`package` != null || intent.component != null)
            }

            return forwardedIntents.size
        } finally {
            instrumentation.removeMonitor(cropperMonitor)
            instrumentation.removeMonitor(wallpaperMonitor)
        }
    }

    private fun startFromShell(
        activityClass: Class<out Activity>,
        uri: Uri?,
        action: String = Intent.ACTION_VIEW,
    ) {
        val dataArgument = uri?.let { "-d $uri" }.orEmpty()
        val command = "am start -W -n ${context.packageName}/${activityClass.name} " +
                "-a $action $dataArgument -t image/png --grant-read-uri-permission"
        instrumentation.uiAutomation.executeShellCommand(command).use { output ->
            ParcelFileDescriptor.AutoCloseInputStream(output).readBytes()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val IMAGE_SIZE = 64
        val OWN_PROVIDER_URIS = listOf(
            "content://${BuildConfig.CONTENT_AUTHORITY}/shared_files/image.png",
            "content://0@${BuildConfig.CONTENT_AUTHORITY}/shared_files/image.png",
        ).map(Uri::parse)
    }
}
