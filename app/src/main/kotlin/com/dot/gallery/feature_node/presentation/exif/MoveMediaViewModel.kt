package com.dot.gallery.feature_node.presentation.exif

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dot.gallery.core.MediaHandler
import com.dot.gallery.feature_node.data.model.Media
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
internal sealed interface MoveMediaUiState {

    @Immutable
    data object Selecting : MoveMediaUiState

    @Immutable
    data class Moving(val progress: Float) : MoveMediaUiState

    @Immutable
    data object Succeeded : MoveMediaUiState

    @Immutable
    data object Failed : MoveMediaUiState
}

// The media library can change while the write request or the move is in progress.
private data class PendingMove(
    val mediaList: List<Media>,
    val destinationPath: String,
)

@HiltViewModel
internal class MoveMediaViewModel @Inject constructor(
    private val mediaHandler: MediaHandler,
) : ViewModel() {

    private val _uiState = MutableStateFlow<MoveMediaUiState>(MoveMediaUiState.Selecting)
    private var pendingMove: PendingMove? = null

    val uiState: StateFlow<MoveMediaUiState> = _uiState.asStateFlow()

    fun onWriteAccessRequested(mediaList: List<Media>, destinationPath: String) {
        pendingMove = PendingMove(mediaList = mediaList, destinationPath = destinationPath)
    }

    fun onWriteAccessGranted() {
        val move = pendingMove
        pendingMove = null

        if (move == null || _uiState.value !is MoveMediaUiState.Selecting) {
            return
        }

        _uiState.update { MoveMediaUiState.Moving(progress = 0f) }
        viewModelScope.launch {
            val moved = moveAll(move = move)
            _uiState.update {
                when {
                    moved -> MoveMediaUiState.Succeeded
                    else -> MoveMediaUiState.Failed
                }
            }
        }
    }

    fun onMoveCancelled() {
        pendingMove = null
    }

    fun onResultHandled() {
        if (_uiState.value !is MoveMediaUiState.Moving) {
            _uiState.update { MoveMediaUiState.Selecting }
        }
    }

    private suspend fun moveAll(move: PendingMove): Boolean {
        val (mediaList, destinationPath) = move

        mediaList.forEachIndexed { index, media ->
            val moved = mediaHandler.moveMedia(media = media, newPath = destinationPath)
            if (!moved) {
                return false
            }

            _uiState.update {
                MoveMediaUiState.Moving(progress = (index + 1).toFloat() / mediaList.size)
            }
        }

        return true
    }
}
