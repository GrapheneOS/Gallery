package com.dot.gallery.feature_node.presentation.edit

import android.app.Activity
import android.app.Application
import android.app.ComponentCaller
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import androidx.core.content.FileProvider
import com.dot.gallery.BuildConfig
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class EditEntryPointTest {

    private val application: Application = RuntimeEnvironment.getApplication()

    @Test
    fun editActivity_isExported() {
        assertTrue(isExported(activityClass = EditActivity::class.java))
    }

    @Test
    fun externalEditIntent_resolvesOnlyToEditActivity() {
        val intent = Intent(Intent.ACTION_EDIT)
            .setDataAndType(IMAGE_URI, "image/jpeg")
            .setPackage(application.packageName)

        val activityNames = application.packageManager
            .queryIntentActivities(intent, 0)
            .map { resolveInfo -> resolveInfo.activityInfo.name }

        assertEquals(listOf(EditActivity::class.java.name), activityNames)
    }

    @Test
    fun editActivity_callerCanReadSource_allowsIt() {
        val activity = createEditor(permission = PackageManager.PERMISSION_GRANTED)

        assertTrue(activity.isSourceAllowed())
    }

    @Test
    fun editActivity_callerCannotReadSource_refusesIt() {
        val activity = createEditor(permission = PackageManager.PERMISSION_DENIED)

        assertFalse(activity.isSourceAllowed())
    }

    @Test
    fun editActivity_startedByUs_allowsSource() {
        val activity = createEditor(
            permission = PackageManager.PERMISSION_DENIED,
            callerUid = Process.myUid(),
        )

        assertTrue(activity.isSourceAllowed())
    }

    @Test
    fun launchEditor_opensEditActivity() {
        EditActivity.launchEditor(
            context = Robolectric.buildActivity(Activity::class.java).get(),
            uri = IMAGE_URI,
        )

        val startedIntent = shadowOf(application).nextStartedActivity

        assertEquals(EditActivity::class.java.name, startedIntent.component?.className)
        assertEquals(IMAGE_URI, startedIntent.data)
    }

    @Test
    fun fileProvider_fileInShareDirectory_returnsUri() {
        val sharedFile = File(application.cacheDir, "share/image.jpg")

        assertEquals(
            BuildConfig.CONTENT_AUTHORITY,
            getFileProviderUri(file = sharedFile).authority,
        )
    }

    @Test
    fun fileProvider_fileOutsideShareDirectory_throws() {
        val privateFile = File(application.cacheDir, "motion_photo_1.mp4")

        assertThrows(IllegalArgumentException::class.java) {
            getFileProviderUri(file = privateFile)
        }
    }

    /** The activity is not created, because that needs the Hilt application. */
    private fun createEditor(
        permission: Int,
        callerUid: Int = Process.myUid() + 1,
    ): EditActivity {
        val intent = Intent(Intent.ACTION_EDIT, PROVIDER_URI)
        val activity = spyk(Robolectric.buildActivity(EditActivity::class.java, intent).get())
        val caller = mockk<ComponentCaller> {
            every { uid } returns callerUid
            every { checkContentUriPermission(any(), any()) } returns permission
        }
        every { activity.initialCaller } returns caller

        return activity
    }

    private fun getFileProviderUri(file: File): Uri {
        return FileProvider.getUriForFile(application, BuildConfig.CONTENT_AUTHORITY, file)
    }

    private fun isExported(activityClass: Class<*>): Boolean {
        return application.packageManager
            .getActivityInfo(ComponentName(application, activityClass), 0)
            .exported
    }

    private companion object {
        val IMAGE_URI: Uri = Uri.parse("content://media/external/images/media/1")
        val PROVIDER_URI: Uri = Uri.parse("content://com.example.provider/image/1")
    }
}
