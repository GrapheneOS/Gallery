package com.dot.gallery.feature_node.presentation.util

import android.app.Activity
import android.content.ClipboardManager
import android.net.Uri
import com.dot.gallery.R
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
internal class UnsharedFileActionsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var activity: Activity
    private lateinit var media: Media.UriMedia

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        media = Media.createFromUri(
            context = null,
            uri = Uri.parse("file:///storage/emulated/0/Pictures/hidden/photo.jpg"),
        )!!
    }

    @Test
    fun share_showsError() {
        assertFalse(activity.shareMedia(media = media))
        assertOnlyErrorShown()
    }

    @Test
    fun shareSeveral_showsError() {
        assertFalse(activity.shareMedia(mediaList = listOf(media, media)))
        assertOnlyErrorShown()
    }

    @Test
    fun copyToClipboard_showsError() {
        activity.copyMediaToClipboard(media = media)

        val clipboardManager = activity.getSystemService(ClipboardManager::class.java)
        assertNull(clipboardManager.primaryClip)
        assertOnlyErrorShown()
    }

    @Test
    fun edit_showsError() {
        assertFalse(activity.launchEditIntent(media = media))
        assertOnlyErrorShown()
    }

    @Test
    fun editInOtherApp_showsErrorOnlyWhenRequested() {
        val launched = activity.launchEditImageIntent(
            packageName = "com.example.editor",
            uri = media.uri,
            showError = false,
        )

        assertFalse(launched)
        assertEquals(0, ShadowToast.shownToastCount())

        assertFalse(
            activity.launchEditImageIntent(
                packageName = "com.example.editor",
                uri = media.uri,
            ),
        )
        assertOnlyErrorShown()
    }

    @Test
    fun useAs_showsError() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            assertFalse(activity.launchUseAsIntent(media = media))
            assertOnlyErrorShown()
        }
    }

    @Test
    fun openWith_showsError() {
        runTest(context = mainDispatcherRule.testDispatcher) {
            assertFalse(activity.launchOpenWithIntent(media = media))
            assertOnlyErrorShown()
        }
    }

    private fun assertOnlyErrorShown() {
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(1, ShadowToast.shownToastCount())
        assertEquals(activity.getString(R.string.error_toast), ShadowToast.getTextOfLatestToast())
    }
}
