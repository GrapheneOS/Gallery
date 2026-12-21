package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri

private const val IMAGE_MIME_TYPE = "image/*"
private const val EXTRA_MIME_TYPE = "mimeType"

/**
 * The intent carries a read grant, so it must never be implicit: any app could declare the action
 * and receive the image.
 */
internal fun createWallpaperCropIntent(context: Context, imageUri: Uri): Intent? {
    val platformIntent = try {
        WallpaperManager.getInstance(context).getCropAndSetWallpaperIntent(imageUri)
    } catch (_: IllegalArgumentException) {
        null
    }
    val isBoundToPackage = platformIntent?.`package` != null || platformIntent?.component != null

    return when {
        isBoundToPackage -> platformIntent
        else -> createPreinstalledCropperIntent(context = context, imageUri = imageUri)
    }?.putExtra(EXTRA_MIME_TYPE, IMAGE_MIME_TYPE)
}

/** Some vendors ship a cropper under a package other than the one [WallpaperManager] looks for. */
private fun createPreinstalledCropperIntent(context: Context, imageUri: Uri): Intent? {
    val cropIntent = Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER).apply {
        setDataAndType(imageUri, IMAGE_MIME_TYPE)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    return context.packageManager
        .queryIntentActivities(cropIntent, PackageManager.MATCH_DEFAULT_ONLY)
        .map { resolveInfo -> resolveInfo.activityInfo }
        .firstOrNull { activityInfo ->
            activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
        }
        ?.let { activityInfo ->
            cropIntent.setClassName(activityInfo.packageName, activityInfo.name)
        }
}
