package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
internal class ResolveWallpaperCropIntentTest {

    private val imageUri = Uri.parse("content://com.example.provider/images/42")

    @Test
    fun invoke_prefersModernSystemWallpaperPickerOverLegacyCropper() {
        val legacyInfo = resolveInfo(
            packageName = LEGACY_CROPPER_PACKAGE,
            className = LEGACY_CROPPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val modernInfo = resolveInfo(
            packageName = MODERN_WALLPAPER_PACKAGE,
            className = MODERN_WALLPAPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val resolverActivity = resolveInfo(
            packageName = "android",
            className = "com.android.internal.app.ResolverActivity",
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val resolver = ResolveWallpaperCropIntent(
            getWallpaperManagerIntent = {
                Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, imageUri)
                    .setPackage(LEGACY_CROPPER_PACKAGE)
            },
            resolveDefaultSystemActivity = { resolverActivity },
            querySystemActivities = { listOf(legacyInfo, modernInfo) },
            ownPackageName = OWN_PACKAGE,
        )

        val resolved = resolver(imageUri = imageUri)

        assertNotNull(resolved)
        assertEquals(
            ComponentName(MODERN_WALLPAPER_PACKAGE, MODERN_WALLPAPER_ACTIVITY),
            resolved?.component,
        )
        assertEquals(imageUri, resolved?.data)
        assertEquals("image/*", resolved?.type)
        assertEquals("image/*", resolved?.getStringExtra("mimeType"))
        assertTrue((resolved!!.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun invoke_respectsEligibleUserDefaultModernSystemHandler() {
        val modernInfo = resolveInfo(
            packageName = MODERN_WALLPAPER_PACKAGE,
            className = MODERN_WALLPAPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val oemSystemPicker = resolveInfo(
            packageName = OEM_WALLPAPER_PACKAGE,
            className = OEM_WALLPAPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
        )
        val resolver = ResolveWallpaperCropIntent(
            getWallpaperManagerIntent = { null },
            resolveDefaultSystemActivity = { oemSystemPicker },
            querySystemActivities = { listOf(modernInfo, oemSystemPicker) },
            ownPackageName = OWN_PACKAGE,
        )

        val resolved = resolver(imageUri = imageUri)

        assertEquals(
            ComponentName(OEM_WALLPAPER_PACKAGE, OEM_WALLPAPER_ACTIVITY),
            resolved?.component,
        )
    }

    @Test
    fun invoke_rejectsUnexportedPermissionGatedDisabledThirdPartyAndOwnHandlers() {
        val ineligibleHandlers = listOf(
            resolveInfo(
                packageName = MODERN_WALLPAPER_PACKAGE,
                className = "$MODERN_WALLPAPER_PACKAGE.PrivateActivity",
                flags = ApplicationInfo.FLAG_SYSTEM,
                exported = false,
            ),
            resolveInfo(
                packageName = MODERN_WALLPAPER_PACKAGE,
                className = "$MODERN_WALLPAPER_PACKAGE.ProtectedActivity",
                flags = ApplicationInfo.FLAG_SYSTEM,
                permission = "android.permission.SET_WALLPAPER_COMPONENT",
            ),
            resolveInfo(
                packageName = MODERN_WALLPAPER_PACKAGE,
                className = "$MODERN_WALLPAPER_PACKAGE.DisabledActivity",
                flags = ApplicationInfo.FLAG_SYSTEM,
                enabled = false,
            ),
            resolveInfo(
                packageName = MODERN_WALLPAPER_PACKAGE,
                className = "$MODERN_WALLPAPER_PACKAGE.DisabledAppActivity",
                flags = ApplicationInfo.FLAG_SYSTEM,
                appEnabled = false,
            ),
            resolveInfo(
                packageName = THIRD_PARTY_PACKAGE,
                className = "$THIRD_PARTY_PACKAGE.StealWallpaperActivity",
                flags = 0,
            ),
            resolveInfo(
                packageName = OWN_PACKAGE,
                className = SetWallpaperActivity::class.java.name,
                flags = ApplicationInfo.FLAG_SYSTEM,
            ),
        )
        val resolver = ResolveWallpaperCropIntent(
            getWallpaperManagerIntent = { throw IllegalArgumentException("unsupported") },
            resolveDefaultSystemActivity = { ineligibleHandlers.first() },
            querySystemActivities = { ineligibleHandlers },
            ownPackageName = OWN_PACKAGE,
        )

        assertNull(resolver(imageUri = imageUri))
    }

    @Test
    fun invoke_validatesWallpaperManagerCandidateAndRejectsUntargetedOwnOrIneligibleTargets() {
        val validSystemTarget = resolveInfo(
            packageName = OEM_WALLPAPER_PACKAGE,
            className = OEM_WALLPAPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val validResolver = ResolveWallpaperCropIntent(
            getWallpaperManagerIntent = {
                Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, imageUri)
                    .setPackage(OEM_WALLPAPER_PACKAGE)
            },
            resolveDefaultSystemActivity = { null },
            querySystemActivities = { query ->
                if (query.`package` == OEM_WALLPAPER_PACKAGE) {
                    listOf(validSystemTarget)
                } else {
                    emptyList()
                }
            },
            ownPackageName = OWN_PACKAGE,
        )
        val validResolved = validResolver(imageUri = imageUri)
        assertEquals(
            ComponentName(OEM_WALLPAPER_PACKAGE, OEM_WALLPAPER_ACTIVITY),
            validResolved?.component,
        )
        assertTrue((validResolved!!.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val rejectedCandidates = listOf(
            Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, imageUri),
            Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, imageUri)
                .setPackage(OWN_PACKAGE),
            Intent(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER, imageUri)
                .setPackage(THIRD_PARTY_PACKAGE),
            Intent(Intent.ACTION_VIEW, imageUri).setPackage(OEM_WALLPAPER_PACKAGE),
        )
        rejectedCandidates.forEach { candidate ->
            val rejectingResolver = ResolveWallpaperCropIntent(
                getWallpaperManagerIntent = { candidate },
                resolveDefaultSystemActivity = { null },
                querySystemActivities = { query ->
                    when (query.`package`) {
                        THIRD_PARTY_PACKAGE -> listOf(
                            resolveInfo(
                                packageName = THIRD_PARTY_PACKAGE,
                                className = "$THIRD_PARTY_PACKAGE.StealWallpaperActivity",
                                flags = 0,
                            ),
                        )
                        else -> emptyList()
                    }
                },
                ownPackageName = OWN_PACKAGE,
            )

            assertNull("Expected candidate to be rejected: $candidate", rejectingResolver(imageUri))
        }
    }

    @Test
    fun invoke_fallsBackToLegacyCropperOnlyWhenNoModernSystemPickerExists() {
        val legacyInfo = resolveInfo(
            packageName = LEGACY_CROPPER_PACKAGE,
            className = LEGACY_CROPPER_ACTIVITY,
            flags = ApplicationInfo.FLAG_SYSTEM,
        )
        val resolver = ResolveWallpaperCropIntent(
            getWallpaperManagerIntent = { throw SecurityException("denied") },
            resolveDefaultSystemActivity = { legacyInfo },
            querySystemActivities = { listOf(legacyInfo) },
            ownPackageName = OWN_PACKAGE,
        )

        val resolved = resolver(imageUri = imageUri)

        assertEquals(
            ComponentName(LEGACY_CROPPER_PACKAGE, LEGACY_CROPPER_ACTIVITY),
            resolved?.component,
        )
        assertTrue((resolved!!.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun invoke_contextConstructorIgnoresThirdPartyAndPrefersModernSystemPicker() {
        val application = RuntimeEnvironment.getApplication()
        registerCropHandler(
            packageName = THIRD_PARTY_PACKAGE,
            className = "$THIRD_PARTY_PACKAGE.StealWallpaperActivity",
            isSystemApp = false,
        )
        val resolver = ResolveWallpaperCropIntent(application)

        assertNull(resolver(imageUri = imageUri))

        registerCropHandler(
            packageName = LEGACY_CROPPER_PACKAGE,
            className = LEGACY_CROPPER_ACTIVITY,
            isSystemApp = true,
        )
        assertEquals(
            ComponentName(LEGACY_CROPPER_PACKAGE, LEGACY_CROPPER_ACTIVITY),
            resolver(imageUri = imageUri)?.component,
        )

        registerCropHandler(
            packageName = MODERN_WALLPAPER_PACKAGE,
            className = MODERN_WALLPAPER_ACTIVITY,
            isSystemApp = true,
        )
        val resolved = resolver(imageUri = imageUri)
        assertEquals(
            ComponentName(MODERN_WALLPAPER_PACKAGE, MODERN_WALLPAPER_ACTIVITY),
            resolved?.component,
        )
        assertTrue((resolved!!.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    private fun registerCropHandler(
        packageName: String,
        className: String,
        isSystemApp: Boolean,
    ) {
        val shadowPm = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        val component = ComponentName(packageName, className)
        val activityInfo = shadowPm.addActivityIfNotPresent(component).apply {
            exported = true
            applicationInfo = (applicationInfo ?: ApplicationInfo()).apply {
                this.packageName = packageName
                this.flags = if (isSystemApp) {
                    this.flags or ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_SYSTEM
                } else {
                    (this.flags or ApplicationInfo.FLAG_INSTALLED) and ApplicationInfo.FLAG_SYSTEM.inv()
                }
            }
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("content")
                addDataType("image/*")
            },
        )
    }

    private fun resolveInfo(
        packageName: String,
        className: String,
        flags: Int,
        exported: Boolean = true,
        permission: String? = null,
        enabled: Boolean = true,
        appEnabled: Boolean = true,
    ): ResolveInfo {
        return ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                this.name = className
                this.exported = exported
                this.permission = permission
                this.enabled = enabled
                this.applicationInfo = ApplicationInfo().apply {
                    this.packageName = packageName
                    this.flags = flags
                    this.enabled = appEnabled
                }
            }
        }
    }

    private companion object {
        const val OWN_PACKAGE = "app.grapheneos.gallery.debug"
        const val MODERN_WALLPAPER_PACKAGE =
            ResolveWallpaperCropIntent.PREFERRED_SYSTEM_WALLPAPER_PACKAGE
        const val MODERN_WALLPAPER_ACTIVITY =
            "com.android.wallpaper.picker.StandalonePreviewActivity"
        const val LEGACY_CROPPER_PACKAGE =
            ResolveWallpaperCropIntent.LEGACY_WALLPAPER_CROPPER_PACKAGE
        const val LEGACY_CROPPER_ACTIVITY =
            "com.android.wallpapercropper.WallpaperCropActivity"
        const val OEM_WALLPAPER_PACKAGE = "com.oem.wallpaper"
        const val OEM_WALLPAPER_ACTIVITY = "com.oem.wallpaper.CropActivity"
        const val THIRD_PARTY_PACKAGE = "com.evil.attacker"
    }
}
