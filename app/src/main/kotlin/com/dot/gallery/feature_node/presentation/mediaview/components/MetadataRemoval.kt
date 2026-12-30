package com.dot.gallery.feature_node.presentation.mediaview.components

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/** [remove] asks for write access to the image first. It does nothing while [isRunning]. */
@Immutable
internal class MetadataRemoval(
    val isRunning: Boolean,
    val remove: (MetadataRemovalMode) -> Unit,
)

@Composable
internal fun rememberMetadataRemoval(media: Media): MetadataRemoval {
    val context = LocalContext.current
    val handler = LocalMediaHandler.current
    val scope = rememberCoroutineScope()
    var pendingMode by rememberSaveable { mutableStateOf<MetadataRemovalMode?>(null) }
    var pendingMediaId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Not saved: when the activity is recreated, the coroutine that would reset it is gone.
    var isRunning by remember { mutableStateOf(false) }

    val removePending: () -> Unit = {
        val mode = pendingMode
        // The library may have changed under the system dialog and brought up another photo.
        val canRemove = mode != null && pendingMediaId == media.id
        isRunning = canRemove
        if (mode != null && canRemove) {
            scope.launch {
                try {
                    val failure = removeMetadata(handler = handler, media = media, mode = mode)
                    context.showToast(message = removalMessage(mode = mode, failure = failure))
                } finally {
                    isRunning = false
                }
            }
        }
        pendingMode = null
    }
    val writeAccess = rememberActivityResult(
        onResultCanceled = {
            pendingMode = null
            isRunning = false
        },
        onResultOk = removePending,
    )

    return MetadataRemoval(
        isRunning = isRunning,
        remove = { mode ->
            when {
                // A second tap can arrive before the buttons are disabled.
                isRunning -> Unit

                media.mimeType !in supportedMimeTypes -> {
                    context.showToast(message = R.string.metadata_removal_unsupported)
                }

                else -> {
                    isRunning = true
                    pendingMode = mode
                    pendingMediaId = media.id
                    writeAccess.launchWriteRequest(
                        request = media.writeRequest(contentResolver = context.contentResolver),
                        onGranted = removePending,
                    )
                }
            }
        },
    )
}

/** Returns the reason why the metadata could not be removed, or null when it is gone. */
private suspend fun removeMetadata(
    handler: MediaHandler,
    media: Media,
    mode: MetadataRemovalMode,
): Exception? {
    val failure = try {
        handler.removeMetadata(media = media, mode = mode)
        null
    } catch (exception: IOException) {
        exception
    } catch (exception: SecurityException) {
        exception
    }
    if (failure != null) {
        Log.w(TAG, "Could not remove metadata", failure)
    }
    return failure
}

@StringRes
private fun removalMessage(mode: MetadataRemovalMode, failure: Exception?): Int {
    return when (failure) {
        null -> {
            when (mode) {
                MetadataRemovalMode.ALL -> R.string.metadata_removed
                MetadataRemovalMode.LOCATION -> R.string.location_removed
            }
        }

        is UnsupportedMediaFormatException -> R.string.metadata_removal_unsupported
        is DamagedImageException -> R.string.metadata_removal_damaged
        else -> R.string.metadata_removal_failed
    }
}

private fun Context.showToast(@StringRes message: Int) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
