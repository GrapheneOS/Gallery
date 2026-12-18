package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.WallpaperManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import com.dot.gallery.BuildConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
internal class SetWallpaperManifestTest {

    @Test
    fun setWallpaperActivity_requiresReadContentUriPermissionFromCaller() {
        val manifestValue = readActivityRequireContentUriPermission(
            activityClassName = SetWallpaperActivity::class.java.name,
        )
        // CONTENT_URI_PERMISSION_READ is @hide in compile SDK stubs but present in runtime ActivityInfo.
        val expectedReadValue = ActivityInfo::class.java
            .getField("CONTENT_URI_PERMISSION_READ")
            .getInt(null)

        assertEquals(expectedReadValue, manifestValue)
    }

    @Test
    fun attachDataContentImageIntent_resolvesToSetWallpaperActivity() {
        val activityNames = resolveActivityNames(
            uri = Uri.parse("content://media/external/images/media/1"),
            mimeType = "image/jpeg",
        )

        assertEquals(setOf(SetWallpaperActivity::class.java.name), activityNames)
    }

    @Test
    fun attachDataFileImageIntent_doesNotResolveToSetWallpaperActivity() {
        val activityNames = resolveActivityNames(
            uri = Uri.parse("file:///storage/emulated/0/DCIM/image.jpg"),
            mimeType = "image/jpeg",
        )

        assertEquals(emptySet<String>(), activityNames)
    }

    @Test
    fun attachDataVideoIntent_doesNotResolveToSetWallpaperActivity() {
        val activityNames = resolveActivityNames(
            uri = Uri.parse("content://media/external/video/media/1"),
            mimeType = "video/mp4",
        )

        assertEquals(emptySet<String>(), activityNames)
    }

    @Test
    fun mergedManifest_declaresWallpaperCropperAndHomeQueries() {
        val queriedIntents = readQueriedIntentsFromMergedManifest()

        assertTrue(
            "Expected CROP_AND_SET_WALLPAPER content image/* query in merged manifest",
            queriedIntents.any { query ->
                WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER in query.actions &&
                    "content" in query.schemes &&
                    "image/*" in query.mimeTypes
            },
        )
        assertTrue(
            "Expected ACTION_MAIN + CATEGORY_HOME query in merged manifest",
            queriedIntents.any { query ->
                Intent.ACTION_MAIN in query.actions &&
                    Intent.CATEGORY_HOME in query.categories
            },
        )
    }

    @Test
    fun fileProvider_restrictsCachePathsToSharedSubdirectory() {
        val application = RuntimeEnvironment.getApplication()
        val sharedFile = File(application.cacheDir, "shared/image.jpg")
        val sketchCacheFile = File(application.cacheDir, "sketch/thumb.jpg")
        val rootTempFile = File(application.cacheDir, "rotation_backup.tmp")

        val sharedUri = FileProvider.getUriForFile(
            application,
            BuildConfig.CONTENT_AUTHORITY,
            sharedFile,
        )
        assertEquals(BuildConfig.CONTENT_AUTHORITY, sharedUri.authority)
        assertEquals("/shared_files/image.jpg", sharedUri.path)

        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(application, BuildConfig.CONTENT_AUTHORITY, sketchCacheFile)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(application, BuildConfig.CONTENT_AUTHORITY, rootTempFile)
        }
    }

    private fun resolveActivityNames(
        uri: Uri,
        mimeType: String,
    ): Set<String> {
        val application = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(uri, mimeType)
            setPackage(application.packageName)
        }

        return application.packageManager
            .queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
            .map { resolveInfo -> resolveInfo.activityInfo.name }
            .toSet()
    }

    private fun readQueriedIntentsFromMergedManifest(): List<QueriedIntent> {
        val application = RuntimeEnvironment.getApplication()
        val results = mutableListOf<QueriedIntent>()

        application.assets.openXmlResourceParser("AndroidManifest.xml").use { parser ->
            var inQueries = false
            var actions: MutableSet<String>? = null
            var categories: MutableSet<String>? = null
            var schemes: MutableSet<String>? = null
            var mimeTypes: MutableSet<String>? = null

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "queries" -> inQueries = true
                        "intent" -> if (inQueries) {
                            actions = mutableSetOf()
                            categories = mutableSetOf()
                            schemes = mutableSetOf()
                            mimeTypes = mutableSetOf()
                        }
                        "action" -> actions?.let { set ->
                            parser.getAttributeValue(ANDROID_NS, "name")?.let(set::add)
                        }
                        "category" -> categories?.let { set ->
                            parser.getAttributeValue(ANDROID_NS, "name")?.let(set::add)
                        }
                        "data" -> {
                            schemes?.let { set ->
                                parser.getAttributeValue(ANDROID_NS, "scheme")?.let(set::add)
                            }
                            mimeTypes?.let { set ->
                                parser.getAttributeValue(ANDROID_NS, "mimeType")?.let(set::add)
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> when (parser.name) {
                        "queries" -> inQueries = false
                        "intent" -> if (inQueries && actions != null) {
                            results += QueriedIntent(
                                actions = actions.toSet(),
                                categories = categories.orEmpty().toSet(),
                                schemes = schemes.orEmpty().toSet(),
                                mimeTypes = mimeTypes.orEmpty().toSet(),
                            )
                            actions = null
                            categories = null
                            schemes = null
                            mimeTypes = null
                        }
                    }
                }
                eventType = parser.next()
            }
        }

        return results
    }

    private fun readActivityRequireContentUriPermission(activityClassName: String): Int? {
        val application = RuntimeEnvironment.getApplication()

        application.assets.openXmlResourceParser("AndroidManifest.xml").use { parser ->
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "activity") {
                    if (parser.getAttributeValue(ANDROID_NS, "name") == activityClassName) {
                        val value = parser.getAttributeIntValue(
                            ANDROID_NS,
                            "requireContentUriPermissionFromCaller",
                            -1,
                        )
                        return value.takeIf { it != -1 }
                    }
                }
                eventType = parser.next()
            }
        }

        return null
    }

    private data class QueriedIntent(
        val actions: Set<String>,
        val categories: Set<String>,
        val schemes: Set<String>,
        val mimeTypes: Set<String>,
    )

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
