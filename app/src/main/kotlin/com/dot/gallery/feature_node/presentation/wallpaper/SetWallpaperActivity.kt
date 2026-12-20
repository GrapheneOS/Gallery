/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.ComponentCaller
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.dot.gallery.R

/**
 * Redirects an authorized [Intent.ACTION_ATTACH_DATA] request to the system wallpaper picker.
 */
class SetWallpaperActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleSetWallpaperIntent(
            requestIntent = intent,
            caller = initialCaller,
        )
    }

    internal fun handleSetWallpaperIntent(
        requestIntent: Intent?,
        caller: ComponentCaller,
        authorizeRequest: AuthorizeSetWallpaperRequest = AuthorizeSetWallpaperRequest(),
        resolveWallpaperCropIntent: ResolveWallpaperCropIntent = ResolveWallpaperCropIntent(this),
        launchActivity: (Intent) -> Unit = ::startActivity,
    ) {
        val imageUri = authorizeRequest(
            intent = requestIntent,
            caller = caller,
        )
        if (imageUri == null) {
            finish()
            return
        }

        val launchIntent = resolveWallpaperCropIntent(imageUri = imageUri)
        if (launchIntent == null) {
            showWallpaperError()
            finish()
            return
        }

        try {
            launchActivity(launchIntent)
        } catch (_: ActivityNotFoundException) {
            showWallpaperError()
        } catch (_: SecurityException) {
            showWallpaperError()
        }
        finish()
    }

    private fun showWallpaperError() {
        Toast.makeText(
            this,
            getString(R.string.set_wallpaper_error),
            Toast.LENGTH_SHORT,
        ).show()
    }
}
