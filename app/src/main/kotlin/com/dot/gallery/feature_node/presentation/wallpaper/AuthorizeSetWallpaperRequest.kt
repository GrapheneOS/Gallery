package com.dot.gallery.feature_node.presentation.wallpaper

import android.app.ComponentCaller
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import com.dot.gallery.BuildConfig

/**
 * Validates and authorizes incoming [Intent.ACTION_ATTACH_DATA] requests to [SetWallpaperActivity].
 *
 * External callers must hold read permission on the supplied `content://` URI and may never point
 * at this app's own [androidx.core.content.FileProvider] authority. Numeric cross-profile user-id
 * prefixes (`<userId>@authority`) are accepted while percent-encoded `@` smuggling and non-numeric
 * userInfo are rejected.
 */
internal class AuthorizeSetWallpaperRequest(
    private val ownContentAuthority: String = BuildConfig.CONTENT_AUTHORITY,
    private val ownUid: Int = Process.myUid(),
) {

    operator fun invoke(
        intent: Intent?,
        caller: ComponentCaller,
    ): Uri? {
        if (intent?.action != Intent.ACTION_ATTACH_DATA) {
            return null
        }

        val imageUri = intent.data ?: return null

        return when {
            !isSupportedUri(uri = imageUri) -> null
            !canCallerReadUri(caller = caller, uri = imageUri) -> null
            else -> imageUri
        }
    }

    private fun isSupportedUri(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.isOpaque || uri.fragment != null) {
            return false
        }

        val authority = uri.authority
        val encodedAuthority = uri.encodedAuthority
        if (authority.isNullOrBlank() || encodedAuthority.isNullOrBlank()) {
            return false
        }
        if (encodedAuthority.contains(ENCODED_AT_SIGN, ignoreCase = true)) {
            return false
        }

        val userInfo = uri.userInfo
        if (userInfo != null && (userInfo.isEmpty() || !userInfo.all { it in '0'..'9' })) {
            return false
        }

        val authorityWithoutUserId = authority.substringAfterLast('@')
        if (authorityWithoutUserId.isBlank()) {
            return false
        }

        val atCount = authority.count { it == '@' }
        return if (userInfo == null) atCount == 0 else atCount == 1
    }

    private fun canCallerReadUri(
        caller: ComponentCaller,
        uri: Uri,
    ): Boolean {
        if (caller.uid == ownUid) {
            return true
        }
        if (isOwnContentAuthority(uri = uri)) {
            return false
        }

        return try {
            caller.checkContentUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun isOwnContentAuthority(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        return authority
            .substringAfterLast('@')
            .equals(ownContentAuthority, ignoreCase = true)
    }

    private companion object {
        const val ENCODED_AT_SIGN = "%40"
    }
}
