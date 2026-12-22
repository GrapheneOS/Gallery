package com.dot.gallery.feature_node.presentation.mediaview.components

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.dot.gallery.R
import com.dot.gallery.core.LocalMediaHandler
import com.dot.gallery.core.MediaHandler
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.repository.DamagedImageException
import com.dot.gallery.feature_node.presentation.util.launchWriteRequest
import com.dot.gallery.feature_node.presentation.util.rememberActivityResult
import com.dot.gallery.feature_node.presentation.util.writeRequest
import java.io.IOException
import kotlinx.coroutines.launch

private const val TAG = "MetadataRemoval"

private val supportedMimeTypes = setOf("image/jpeg", "image/png", "image/webp")

/** Returns an action that asks for write access to [media] and then removes its metadata. */
@Composable
internal fun rememberMetadataRemoval(media: Media): (MetadataRemovalMode) -> Unit {
    val context = LocalContext.current
    val handler = LocalMediaHandler.current
    val scope = rememberCoroutineScope()
    var pendingMode by rememberSaveable { mutableStateOf<MetadataRemovalMode?>(null) }
    var pendingMediaId by rememberSaveable { mutableStateOf<Long?>(null) }

    val removePending: () -> Unit = {
        val mode = pendingMode
        // The library may have changed under the system dialog and brought up another photo.
        if (mode != null && pendingMediaId == media.id) {
            scope.launch {
                val message = removeMetadata(handler = handler, media = media, mode = mode)
                context.showToast(message = message)
            }
        }
        pendingMode = null
    }
    val writeAccess = rememberActivityResult(onResultOk = removePending)

    return { mode ->
        when (media.mimeType) {
            in supportedMimeTypes -> {
                pendingMode = mode
                pendingMediaId = media.id
                writeAccess.launchWriteRequest(
                    request = media.writeRequest(contentResolver = context.contentResolver),
                    onGranted = removePending,
                )
            }

            else -> context.showToast(message = R.string.metadata_removal_unsupported)
        }
    }
}

private suspend fun removeMetadata(
    handler: MediaHandler,
    media: Media,
    mode: MetadataRemovalMode,
): Int {
    return try {
        handler.removeMetadata(media = media, mode = mode)
        when (mode) {
            MetadataRemovalMode.ALL -> R.string.metadata_removed
            MetadataRemovalMode.LOCATION -> R.string.location_removed
        }
    } catch (_: UnsupportedMediaFormatException) {
        R.string.metadata_removal_unsupported
    } catch (exception: DamagedImageException) {
        Log.w(TAG, "Could not remove metadata", exception)
        R.string.metadata_removal_damaged
    } catch (exception: IOException) {
        Log.w(TAG, "Could not remove metadata", exception)
        R.string.metadata_removal_failed
    } catch (exception: SecurityException) {
        Log.w(TAG, "Could not remove metadata", exception)
        R.string.metadata_removal_failed
    }
}

private fun Context.showToast(@StringRes message: Int) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
