package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri

/**
 * Resolves an explicitly targeted, launchable preinstalled system
 * [WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER] activity so read URI grants are never exposed
 * through an untargeted implicit intent or third-party interceptor.
 *
 * Modern system wallpaper pickers (such as `com.android.wallpaper`) are preferred over the legacy
 * `com.android.wallpapercropper` fallback when both are preinstalled.
 */
internal class ResolveWallpaperCropIntent(
    private val getWallpaperManagerIntent: (Uri) -> Intent?,
    private val resolveDefaultSystemActivity: (Intent) -> ResolveInfo?,
    private val querySystemActivities: (Intent) -> List<ResolveInfo>,
    private val ownPackageName: String,
) {

    constructor(context: Context) : this(
        getWallpaperManagerIntent = { imageUri ->
            WallpaperManager.getInstance(context)?.getCropAndSetWallpaperIntent(imageUri)
        },
        resolveDefaultSystemActivity = { intent ->
            context.packageManager.resolveActivity(intent, systemResolveFlags())
        },
        querySystemActivities = { intent ->
            context.packageManager.queryIntentActivities(intent, systemResolveFlags())
        },
        ownPackageName = context.packageName,
    )

    operator fun invoke(imageUri: Uri): Intent? {
        val baseIntent = createBaseWallpaperIntent(imageUri = imageUri)
        val eligibleHandlers = querySystemActivities(baseIntent)
            .mapNotNull { resolveInfo -> resolveInfo.activityInfo }
            .filter(::isEligibleSystemHandler)

        selectPreferredModernHandler(
            baseIntent = baseIntent,
            eligibleHandlers = eligibleHandlers,
        )?.let { selected ->
            return baseIntent.apply {
                component = ComponentName(selected.packageName, selected.name)
            }
        }

        resolveValidatedWallpaperManagerIntent(imageUri = imageUri)?.let { return it }

        val legacyFallback = eligibleHandlers.firstOrNull { activityInfo ->
            activityInfo.packageName == LEGACY_WALLPAPER_CROPPER_PACKAGE
        } ?: return null

        return baseIntent.apply {
            component = ComponentName(legacyFallback.packageName, legacyFallback.name)
        }
    }

    private fun selectPreferredModernHandler(
        baseIntent: Intent,
        eligibleHandlers: List<ActivityInfo>,
    ): ActivityInfo? {
        val modernHandlers = eligibleHandlers.filterNot { activityInfo ->
            activityInfo.packageName == LEGACY_WALLPAPER_CROPPER_PACKAGE
        }
        if (modernHandlers.isEmpty()) {
            return null
        }

        val resolvedDefault = resolveDefaultSystemActivity(baseIntent)?.activityInfo
        if (resolvedDefault != null) {
            modernHandlers.firstOrNull { candidate ->
                candidate.packageName == resolvedDefault.packageName &&
                    candidate.name == resolvedDefault.name
            }?.let { return it }
        }

        return modernHandlers.firstOrNull { activityInfo ->
            activityInfo.packageName == PREFERRED_SYSTEM_WALLPAPER_PACKAGE
        } ?: modernHandlers.first()
    }

    private fun resolveValidatedWallpaperManagerIntent(imageUri: Uri): Intent? {
        val candidate = try {
            getWallpaperManagerIntent(imageUri)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return null

        if (candidate.action != WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER ||
            !hasExplicitTarget(intent = candidate)
        ) {
            return null
        }

        val componentPackage = candidate.component?.packageName
        val intentPackage = candidate.`package`
        if (componentPackage == ownPackageName || intentPackage == ownPackageName) {
            return null
        }

        val validatedActivity = querySystemActivities(candidate)
            .asSequence()
            .mapNotNull { resolveInfo -> resolveInfo.activityInfo }
            .firstOrNull(::isEligibleSystemHandler)
            ?: return null

        return Intent(candidate).apply {
            component = ComponentName(validatedActivity.packageName, validatedActivity.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun createBaseWallpaperIntent(imageUri: Uri): Intent {
        return Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(imageUri, IMAGE_MIME_TYPE)
            putExtra(EXTRA_MIME_TYPE, IMAGE_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun hasExplicitTarget(intent: Intent): Boolean {
        val component = intent.component
        val hasValidComponent = component != null &&
            component.packageName.isNotBlank() &&
            component.className.isNotBlank()
        return hasValidComponent || !intent.`package`.isNullOrBlank()
    }

    private fun isEligibleSystemHandler(activityInfo: ActivityInfo): Boolean {
        val packageName = activityInfo.packageName
        val className = activityInfo.name
        if (packageName.isNullOrBlank() || className.isNullOrBlank()) {
            return false
        }
        if (packageName == ownPackageName) {
            return false
        }
        val appInfo = activityInfo.applicationInfo ?: return false
        if (!activityInfo.exported ||
            !activityInfo.permission.isNullOrBlank() ||
            !activityInfo.isEnabled
        ) {
            return false
        }
        return (appInfo.flags and SYSTEM_APP_FLAGS) != 0
    }

    companion object {
        private const val IMAGE_MIME_TYPE = "image/*"
        private const val EXTRA_MIME_TYPE = "mimeType"
        private const val SYSTEM_APP_FLAGS =
            ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        internal const val PREFERRED_SYSTEM_WALLPAPER_PACKAGE = "com.android.wallpaper"
        internal const val LEGACY_WALLPAPER_CROPPER_PACKAGE = "com.android.wallpapercropper"

        private fun systemResolveFlags(): PackageManager.ResolveInfoFlags {
            return PackageManager.ResolveInfoFlags.of(
                (PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY).toLong(),
            )
        }
    }
}
