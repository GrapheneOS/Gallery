package com.dot.gallery.feature_node.presentation.util

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@Config(application = Application::class)
@RunWith(RobolectricTestRunner::class)
internal class EditImageAppsTest {

    @Test
    fun getEditImageCapableApps_appWithSeveralEditors_isListedOnce() {
        val context = RuntimeEnvironment.getApplication()
        val packageManager = shadowOf(context.packageManager)
        for (packageName in listOf("editor.one", "editor.two")) {
            for (activityName in listOf("Crop", "Draw")) {
                val component = ComponentName(packageName, "$packageName.$activityName")
                packageManager.addActivityIfNotPresent(component)
                packageManager.addIntentFilterForActivity(
                    component,
                    IntentFilter(Intent.ACTION_EDIT, "image/*"),
                )
            }
        }

        val packageNames = context.getEditImageCapableApps().map { app -> app.activityInfo.packageName }

        assertEquals(listOf("editor.one", "editor.two"), packageNames.sorted())
    }
}
