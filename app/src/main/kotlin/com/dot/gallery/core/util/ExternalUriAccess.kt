package com.dot.gallery.core.util

import android.app.ComponentCaller
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import com.dot.gallery.BuildConfig
import java.io.File
import java.io.IOException

private const val SHARED_STORAGE_ROOT = "/storage/"
private const val USER_ID_SEPARATOR = '@'
private const val UNKNOWN_PID = -1
private const val PICKER_URI_SEGMENT_COUNT = 5
private val MEDIA_ITEM_TABLES = setOf(
    listOf("images", "media"),
    listOf("video", "media"),
    listOf("file"),
    listOf("downloads"),
)
private val PICKER_ROOTS = setOf("picker", "picker_get_content", "picker_transcoded")

/**
 * We can read all shared media and our private provider, so without this check an app could have us
 * open or hand on a photo that it can't read itself.
 */
internal fun canUseCallerDataUri(
    context: Context,
    launchIntent: Intent,
    caller: ComponentCaller,
): Boolean {
    val uri = launchIntent.data ?: return false

    return when {
        !isHierarchicalContentUri(uri = uri) -> false

        caller.uid == Process.myUid() -> true

        isMediaStoreUri(uri = uri) && !isMediaStoreItemUri(uri = uri) -> false

        else -> {
            canCallerReadUri(
                context = context,
                uri = uri,
                launchFlags = launchIntent.flags,
                caller = caller,
            )
        }
    }
}

/**
 * [uri] must come from the data or the clip data of the launch. The platform doesn't check a uri in
 * the extras, so for such a uri [launchFlags] would prove nothing.
 */
internal fun canCallerReadUri(
    context: Context,
    uri: Uri,
    launchFlags: Int,
    caller: ComponentCaller,
): Boolean {
    return when {
        caller.uid == Process.myUid() -> true

        isOwnProviderUri(uri = uri) -> false

        isMediaStoreUri(uri = uri) -> {
            canCallerReadMediaStoreUri(
                context = context,
                uri = uri,
                launchFlags = launchFlags,
                callerUid = caller.uid,
            )
        }

        else -> {
            caller.hasContentUriPermission(
                uri = uri,
                modeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}

/**
 * The viewer returns nothing to the caller, so the caller's own access is not required. Our private
 * files are still refused, because the user could unknowingly share them from there.
 */
internal fun isViewableExternalUri(uri: Uri): Boolean {
    return when (uri.scheme) {
        ContentResolver.SCHEME_CONTENT -> {
            isHierarchicalContentUri(uri = uri) && !isOwnProviderUri(uri = uri)
        }

        ContentResolver.SCHEME_FILE -> isSharedStorageFile(uri = uri)

        else -> false
    }
}

/** Only works for a uri that was part of the launch: the platform refuses to answer for others. */
internal fun ComponentCaller.hasContentUriPermission(uri: Uri, modeFlags: Int): Boolean {
    return try {
        checkContentUriPermission(uri, modeFlags) == PackageManager.PERMISSION_GRANTED
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/**
 * [ComponentCaller.checkContentUriPermission] always reports no access for MediaStore. A read grant
 * on the launch is proof instead: for MediaStore the platform fails the launch if the sender can't
 * read the uri. This is not true for other providers.
 *
 * `requireContentUriPermissionFromCaller` in the manifest can't replace this check: the platform
 * ignores it when the activity is started with [Context.startActivities].
 */
private fun canCallerReadMediaStoreUri(
    context: Context,
    uri: Uri,
    launchFlags: Int,
    callerUid: Int,
): Boolean {
    val readFlag = Intent.FLAG_GRANT_READ_URI_PERMISSION

    return when {
        launchFlags and readFlag != 0 -> true

        callerUid == Process.INVALID_UID -> false

        else -> {
            context.checkContentUriPermissionFull(uri, UNKNOWN_PID, callerUid, readFlag) ==
                    PackageManager.PERMISSION_GRANTED
        }
    }
}

private fun isHierarchicalContentUri(uri: Uri): Boolean {
    val isContentUri = uri.scheme == ContentResolver.SCHEME_CONTENT
    val hasAuthority = !uri.isOpaque && !uri.authority.isNullOrBlank()

    return isContentUri && hasAuthority
}

/** The platform resolves `10@authority` to the same provider as `authority`. */
private fun getAuthorityWithoutUserId(uri: Uri): String? {
    return uri.authority?.substringAfterLast(USER_ID_SEPARATOR)
}

private fun isOwnProviderUri(uri: Uri): Boolean {
    return getAuthorityWithoutUserId(uri = uri)
        .equals(other = BuildConfig.CONTENT_AUTHORITY, ignoreCase = true)
}

private fun isMediaStoreUri(uri: Uri): Boolean {
    return getAuthorityWithoutUserId(uri = uri) == MediaStore.AUTHORITY
}

/**
 * We look a MediaStore uri up by its last number among all photos and videos. In other tables that
 * number means something else: for `images/thumbnails/7`, which any app can read, we would open
 * photo 7.
 */
private fun isMediaStoreItemUri(uri: Uri): Boolean {
    val segments = uri.pathSegments
    val root = segments.firstOrNull() ?: return false

    // The picker can add options to its root: picker.location-true/<user>/<provider>/media/<id>
    return when (root.substringBefore(delimiter = '.')) {
        in PICKER_ROOTS -> segments.size == PICKER_URI_SEGMENT_COUNT && segments[3] == "media"

        MediaStore.VOLUME_INTERNAL -> false

        // The id is not always a number: MediaStore.getRedactedUri returns images/media/RUID...
        else -> segments.drop(1).dropLast(1) in MEDIA_ITEM_TABLES
    }
}

private fun isSharedStorageFile(uri: Uri): Boolean {
    val path = uri.path ?: return false

    return try {
        File(path).canonicalPath.startsWith(SHARED_STORAGE_ROOT)
    } catch (_: IOException) {
        false
    }
}
