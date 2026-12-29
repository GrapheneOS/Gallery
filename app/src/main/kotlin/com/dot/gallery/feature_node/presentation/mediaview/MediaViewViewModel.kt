package com.dot.gallery.feature_node.presentation.mediaview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.dot.gallery.R
import com.dot.gallery.core.workers.RotateMediaWorker
import com.dot.gallery.core.workers.rotateImage
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.repository.MediaRepository
import com.dot.gallery.feature_node.data.repository.MotionPhotoInfo
import com.dot.gallery.feature_node.data.repository.MotionPhotoRepository
import com.dot.gallery.feature_node.data.util.getUri
import com.dot.gallery.feature_node.data.util.isVideo
import com.dot.gallery.feature_node.domain.model.MediaMetadataState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val NUM_FILMSTRIP_FRAMES = 12
private const val FILMSTRIP_THUMB_HEIGHT = 108 // px, ~36dp @ 3x

@HiltViewModel
class MediaViewViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    private val repository: MediaRepository,
    private val motionPhotoRepository: MotionPhotoRepository,
) : ViewModel() {

    private val _uiEvents = MutableSharedFlow<MediaViewEvent>(extraBufferCapacity = 1)
    val uiEvents: SharedFlow<MediaViewEvent> = _uiEvents

    private val rotatingMediaIds = mutableSetOf<Long>()

    // ======================== On-demand Metadata Fetching ========================

    private var lastMetadataFetchId: Long? = null

    fun ensureMetadataAvailable(media: Media?, metadataState: MediaMetadataState) {
        if (media == null) return
        if (media.id == lastMetadataFetchId) return
        if (metadataState.metadata.any { it.mediaId == media.id }) return
        lastMetadataFetchId = media.id
        viewModelScope.launch(Dispatchers.IO) {
            repository.collectMetadataFor(media)
        }
    }

    // ======================== Motion Photo Extraction ========================

    data class MotionPhotoExtraction(
        val info: MotionPhotoInfo? = null,
        val videoFile: File? = null,
        val durationMs: Long = 0L,
        val thumbnails: List<Bitmap> = emptyList(),
        val compositeFilmstrip: Bitmap? = null
    )

    private val _motionPhotoExtraction = MutableStateFlow(MotionPhotoExtraction())
    val motionPhotoExtraction: StateFlow<MotionPhotoExtraction> = _motionPhotoExtraction.asStateFlow()

    private var currentMotionMediaId: Long? = null
    private var extractionJob: Job? = null

    fun prepareMotionPhoto(media: Media?) {
        if (media == null || media.isVideo) {
            cleanupMotionPhoto()
            return
        }
        if (media.id == currentMotionMediaId) return

        // Release any playing motion player before switching to a new media item,
        // otherwise the old player + progress loop keeps running and its surface
        // overlays the next page's image (black screen bug).
        releaseMotionPlayer()

        extractionJob?.cancel()
        val oldFile = _motionPhotoExtraction.value.videoFile

        currentMotionMediaId = media.id
        _motionPhotoExtraction.value = MotionPhotoExtraction()

        extractionJob = viewModelScope.launch(Dispatchers.IO) {
            oldFile?.delete()

            val uri: Uri = media.getUri()
            val info = motionPhotoRepository.parseInfo(uri = uri) ?: return@launch
            _motionPhotoExtraction.value = MotionPhotoExtraction(info = info)

            val file = motionPhotoRepository.extractVideo(uri = uri, info = info) ?: return@launch

            val duration = try {
                MediaMetadataRetriever().use { mmr ->
                    mmr.setDataSource(file.absolutePath)
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }
            } catch (_: Exception) { 0L }

            _motionPhotoExtraction.value = MotionPhotoExtraction(
                info = info, videoFile = file, durationMs = duration
            )

            val frames = motionPhotoRepository.extractFrames(
                file = file,
                frameCount = NUM_FILMSTRIP_FRAMES,
            )
            val composite = stitchFrames(frames, FILMSTRIP_THUMB_HEIGHT)
            _motionPhotoExtraction.value = MotionPhotoExtraction(
                info = info, videoFile = file, durationMs = duration,
                thumbnails = frames, compositeFilmstrip = composite
            )
        }
    }

    private fun cleanupMotionPhoto() {
        extractionJob?.cancel()
        releaseMotionPlayer()
        _motionPhotoExtraction.value.videoFile?.delete()
        _motionPhotoExtraction.value = MotionPhotoExtraction()
        currentMotionMediaId = null
    }

    // ======================== Motion Photo Playback ========================

    data class MotionPlaybackState(
        val isPlaying: Boolean = false,
        val isLoading: Boolean = false,
        val videoReady: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L
    )

    private val _motionPlayback = MutableStateFlow(MotionPlaybackState())
    val motionPlayback: StateFlow<MotionPlaybackState> = _motionPlayback.asStateFlow()

    var motionPlayer: ExoPlayer? = null
        private set

    private var motionProgressJob: Job? = null

    fun startMotionPlayback() {
        if (_motionPlayback.value.isLoading) return
        val file = _motionPhotoExtraction.value.videoFile ?: return

        motionPlayer?.let { exo ->
            exo.play()
            _motionPlayback.update { it.copy(isPlaying = true) }
            startMotionProgressLoop()
            return
        }

        _motionPlayback.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            val exo = ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(file))
                        .setMimeType("video/mp4")
                        .build()
                )
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            val dur = duration.coerceAtLeast(0L)
                            _motionPlayback.update {
                                it.copy(videoReady = true, durationMs = dur)
                            }
                        }
                    }
                })
                prepare()
                playWhenReady = true
            }
            motionPlayer = exo
            _motionPlayback.update { it.copy(isPlaying = true, isLoading = false) }
            startMotionProgressLoop()
        }
    }

    fun stopMotionPlayback() {
        motionPlayer?.pause()
        _motionPlayback.update { it.copy(isPlaying = false) }
    }

    fun toggleMotionPlayback() {
        if (_motionPlayback.value.isPlaying) stopMotionPlayback() else startMotionPlayback()
    }

    fun seekMotionTo(ms: Long) {
        motionPlayer?.seekTo(ms)
        _motionPlayback.update { it.copy(positionMs = ms) }
    }

    fun seekMotionAndPause(ms: Long) {
        _motionPlayback.update { it.copy(positionMs = ms) }
        motionPlayer?.let { p ->
            p.seekTo(ms)
            p.pause()
            _motionPlayback.update { it.copy(isPlaying = true) }
        } ?: startMotionPlayback()
    }

    private fun startMotionProgressLoop() {
        motionProgressJob?.cancel()
        motionProgressJob = viewModelScope.launch {
            while (isActive) {
                motionPlayer?.let { p ->
                    _motionPlayback.update { it.copy(positionMs = p.currentPosition) }
                }
                delay(33)
            }
        }
    }

    fun releaseMotionPlayer() {
        motionProgressJob?.cancel()
        motionProgressJob = null
        try { motionPlayer?.release() } catch (_: Throwable) { }
        motionPlayer = null
        _motionPlayback.value = MotionPlaybackState(
            durationMs = _motionPhotoExtraction.value.durationMs
        )
    }

    /**
     * Scale frames to [thumbHeight] px and stitch into a single wide bitmap.
     * Runs on the calling (IO) thread.
     */
    private fun stitchFrames(frames: List<Bitmap>, thumbHeight: Int): Bitmap? {
        if (frames.isEmpty()) return null
        val scaled = frames.map { bmp ->
            val scale = thumbHeight.toFloat() / bmp.height
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, w, thumbHeight, true)
        }
        val totalWidth = scaled.sumOf { it.width }
        val composite = Bitmap.createBitmap(totalWidth, thumbHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composite)
        var x = 0f
        for (i in scaled.indices) {
            canvas.drawBitmap(scaled[i], x, 0f, null)
            x += scaled[i].width
            if (scaled[i] !== frames[i]) scaled[i].recycle()
        }
        return composite
    }

    // ======================== Image Rotation ========================

    fun rotateImage(media: Media, degrees: Int) {
        // A second tap before the preview resets would turn the saved photo again.
        if (!rotatingMediaIds.add(media.id)) {
            return
        }

        val id = workManager.rotateImage(media, degrees)
        observeRotateWork(id = id, mediaId = media.id)
    }

    private fun observeRotateWork(id: UUID, mediaId: Long) {
        viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(id).filterNotNull().collect { info ->
                if (info.state.isFinished) {
                    when (info.state) {
                        WorkInfo.State.SUCCEEDED -> {
                            delay(300) // wait for media store to be updated
                            _uiEvents.emit(MediaViewEvent.RotationSaved(mediaId = mediaId))
                        }

                        WorkInfo.State.FAILED -> {
                            _uiEvents.emit(
                                MediaViewEvent.ShowMessage(
                                    messageResource = rotationFailureMessage(workInfo = info),
                                ),
                            )
                        }

                        else -> Unit
                    }
                    rotatingMediaIds.remove(mediaId)
                }
            }
        }
    }

    @StringRes
    private fun rotationFailureMessage(workInfo: WorkInfo): Int {
        return when (workInfo.outputData.getInt(
            RotateMediaWorker.KEY_FAILURE_REASON,
            RotateMediaWorker.FAILURE_REASON_GENERIC,
        )) {
            RotateMediaWorker.FAILURE_REASON_TOO_LARGE -> R.string.rotation_failed_too_large
            RotateMediaWorker.FAILURE_REASON_UNSUPPORTED_FORMAT -> {
                R.string.rotation_failed_unsupported_format
            }

            else -> R.string.rotation_failed
        }
    }

    override fun onCleared() {
        releaseMotionPlayer()
        _motionPhotoExtraction.value.videoFile?.delete()
        super.onCleared()
    }

    sealed interface MediaViewEvent {
        data class RotationSaved(val mediaId: Long) : MediaViewEvent

        data class ShowMessage(
            @param:StringRes val messageResource: Int,
        ) : MediaViewEvent
    }
}
