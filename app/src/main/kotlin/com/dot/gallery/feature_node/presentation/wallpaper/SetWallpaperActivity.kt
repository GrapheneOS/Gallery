/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dot.gallery.feature_node.presentation.wallpaper

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import com.dot.gallery.R
import com.dot.gallery.core.util.canUseCallerDataUri

/**
 * This is a dummy activity that redirects the Intent action ATTACH_DATA
 * to the system's CROP_AND_SET_WALLPAPER
 */
class SetWallpaperActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        openWallpaperCropper()

        // Just finish the activity after launching the intent
        // as there's no need of its existence
        finish()
    }

    private fun openWallpaperCropper() {
        val imageUri = intent.data

        if (imageUri == null || !isSourceAllowed()) {
            showError(messageId = R.string.open_file_failed)
            return
        }

        val cropIntent = createWallpaperCropIntent(context = this, imageUri = imageUri)

        if (cropIntent == null) {
            showError(messageId = R.string.set_wallpaper_error)
            return
        }

        try {
            startActivity(cropIntent)
        } catch (_: ActivityNotFoundException) {
            showError(messageId = R.string.set_wallpaper_error)
        } catch (_: SecurityException) {
            // We can't pass on read access to this image
            showError(messageId = R.string.open_file_failed)
        }
    }

    private fun isSourceAllowed(): Boolean {
        return canUseCallerDataUri(
            context = this,
            launchIntent = intent,
            caller = initialCaller,
        )
    }

    private fun showError(@StringRes messageId: Int) {
        Toast.makeText(this, getString(messageId), Toast.LENGTH_SHORT).show()
    }
}
