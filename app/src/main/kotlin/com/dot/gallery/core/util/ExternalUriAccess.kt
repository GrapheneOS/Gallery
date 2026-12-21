package com.dot.gallery.core.util

import android.content.ContentResolver
import android.net.Uri
import com.dot.gallery.BuildConfig
import java.io.File
import java.io.IOException

private const val SHARED_STORAGE_ROOT = "/storage/"
private const val USER_ID_SEPARATOR = '@'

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

private fun isSharedStorageFile(uri: Uri): Boolean {
    val path = uri.path ?: return false

    return try {
        File(path).canonicalPath.startsWith(SHARED_STORAGE_ROOT)
    } catch (_: IOException) {
        false
    }
}
