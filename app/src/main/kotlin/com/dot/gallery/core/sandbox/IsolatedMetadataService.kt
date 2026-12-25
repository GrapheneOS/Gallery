/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.sandbox

import android.app.Service
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.core.metadata.readCaptureDetails
import com.dot.gallery.core.metadata.removeMetadataVerified
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_IMAGE
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_RAW_METADATA
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_VIDEO
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_READ_CAPTURE_DETAILS
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_REMOVE_METADATA
import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.Metadata
import com.drew.metadata.mov.media.QuickTimeVideoDirectory
import com.drew.metadata.mp4.media.Mp4VideoDirectory
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import com.drew.metadata.xmp.XmpDirectory
import java.io.FileInputStream
import java.io.IOException

/**
 * Isolated-process service for metadata parsing.
 *
 * Runs under a fake UID with no permissions, no app data, and no network.
 * If a malformed file exploits a bug in metadata-extractor or MediaMetadataRetriever,
 * the attacker cannot reach the user's media library or network.
 *
 * Communication is via [Messenger] IPC:
 * - Client sends a [Message] with [MSG_PARSE_IMAGE], [MSG_PARSE_VIDEO], [MSG_PARSE_RAW_METADATA],
 *   [MSG_REMOVE_METADATA], or [MSG_READ_CAPTURE_DETAILS]
 * - Data is passed as a [ParcelFileDescriptor] in the message Bundle
 * - Service replies via [Message.replyTo] with a result Bundle
 */
class IsolatedMetadataService : Service() {

    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        messenger = Messenger(IncomingHandler(Looper.getMainLooper()))
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private inner class IncomingHandler(looper: Looper) : Handler(looper) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo ?: return
            val data = msg.data
            data.classLoader = ParcelFileDescriptor::class.java.classLoader

            val reply = Message.obtain()
            reply.what = msg.what

            try {
                reply.data = when (msg.what) {
                    MSG_PARSE_IMAGE -> parseImageMetadata(data)
                    MSG_PARSE_VIDEO -> parseVideoMetadata(data)
                    MSG_PARSE_RAW_METADATA -> parseRawMetadata(data)
                    MSG_REMOVE_METADATA -> removeMetadata(input = data)
                    MSG_READ_CAPTURE_DETAILS -> readCaptureDetails(input = data)
                    else -> Bundle().apply { putBoolean(KEY_ERROR, true) }
                }
            } catch (e: Exception) {
                reply.data = Bundle().apply {
                    putBoolean(KEY_ERROR, true)
                    putString(KEY_ERROR_MESSAGE, e.message)
                }
            }

            try {
                replyTo.send(reply)
            } catch (_: Exception) {
                // Client is gone
            }
        }
    }

    // ── Metadata removal ──────────────────────────────────────────────────

    private fun removeMetadata(input: Bundle): Bundle {
        val source = input.getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)
        val destination = input.getParcelable(KEY_OUTPUT_PFD, ParcelFileDescriptor::class.java)
        val mode = MetadataRemovalMode.entries.find { it.name == input.getString(KEY_REMOVAL_MODE) }
        if (source == null || destination == null || mode == null) {
            throw IOException("Incomplete request to remove metadata")
        }

        val result = Bundle()
        try {
            ParcelFileDescriptor.AutoCloseInputStream(source).use { inputStream ->
                ParcelFileDescriptor.AutoCloseOutputStream(destination).use { outputStream ->
                    removeMetadataVerified(input = inputStream, output = outputStream, mode = mode)
                }
            }
        } catch (_: UnsupportedMediaFormatException) {
            result.putBoolean(KEY_IS_UNSUPPORTED, true)
        }
        return result
    }

    // ── Capture details for edited copies ─────────────────────────────────

    private fun readCaptureDetails(input: Bundle): Bundle {
        val source = input.getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)
            ?: throw IOException("Incomplete request to read capture details")
        val details = ParcelFileDescriptor.AutoCloseInputStream(source).use { inputStream ->
            readCaptureDetails(image = inputStream)
        }

        return Bundle().apply {
            for ((tag, value) in details) {
                putString(tag, value)
            }
        }
    }

    // ── Image EXIF/XMP parsing (metadata-extractor) ───────────────────────

    private fun parseImageMetadata(input: Bundle): Bundle {
        val pfd = input
            .getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)
            ?: return Bundle().apply { putBoolean(KEY_ERROR, true) }

        val label = input.getString(KEY_LABEL, "")

        return pfd.use { fd ->
            FileInputStream(fd.fileDescriptor).use { stream ->
                val meta = ImageMetadataReader.readMetadata(stream)
                bundleFromImageMetadata(meta, label)
            }
        }
    }

    private fun bundleFromImageMetadata(
        meta: com.drew.metadata.Metadata,
        label: String
    ): Bundle {
        val result = Bundle()

        // EXIF IFD0
        meta.getDirectoriesOfType(ExifIFD0Directory::class.java).forEach { dir ->
            if (!result.containsKey(KEY_IMAGE_DESCRIPTION))
                dir.getString(ExifIFD0Directory.TAG_IMAGE_DESCRIPTION)
                    ?.let { result.putString(KEY_IMAGE_DESCRIPTION, it) }
            if (!result.containsKey(KEY_MANUFACTURER))
                dir.getString(ExifIFD0Directory.TAG_MAKE)
                    ?.let { result.putString(KEY_MANUFACTURER, it) }
            if (!result.containsKey(KEY_MODEL))
                dir.getString(ExifIFD0Directory.TAG_MODEL)
                    ?.let { result.putString(KEY_MODEL, it) }
            if (result.getInt(KEY_IMAGE_WIDTH, 0) == 0)
                dir.getInteger(ExifIFD0Directory.TAG_IMAGE_WIDTH)
                    ?.let { result.putInt(KEY_IMAGE_WIDTH, it) }
            if (result.getInt(KEY_IMAGE_HEIGHT, 0) == 0)
                dir.getInteger(ExifIFD0Directory.TAG_IMAGE_HEIGHT)
                    ?.let { result.putInt(KEY_IMAGE_HEIGHT, it) }
            if (!result.containsKey(KEY_RES_X))
                dir.getDoubleObject(ExifIFD0Directory.TAG_X_RESOLUTION)
                    ?.let { result.putDouble(KEY_RES_X, it) }
            if (!result.containsKey(KEY_RES_Y))
                dir.getDoubleObject(ExifIFD0Directory.TAG_Y_RESOLUTION)
                    ?.let { result.putDouble(KEY_RES_Y, it) }
            if (!result.containsKey(KEY_RES_UNIT))
                dir.getInteger(ExifIFD0Directory.TAG_RESOLUTION_UNIT)
                    ?.let { result.putInt(KEY_RES_UNIT, it) }
        }

        // EXIF SubIFD
        meta.getDirectoriesOfType(ExifSubIFDDirectory::class.java).forEach { dir ->
            if (!result.containsKey(KEY_DATETIME_ORIGINAL))
                dir.getString(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL)
                    ?.let { result.putString(KEY_DATETIME_ORIGINAL, it) }
            if (!result.containsKey(KEY_APERTURE))
                dir.getDescription(ExifSubIFDDirectory.TAG_FNUMBER)
                    ?.let { result.putString(KEY_APERTURE, it) }
            if (!result.containsKey(KEY_EXPOSURE_TIME))
                dir.getDescription(ExifSubIFDDirectory.TAG_EXPOSURE_TIME)
                    ?.let { result.putString(KEY_EXPOSURE_TIME, it) }
            if (!result.containsKey(KEY_ISO))
                dir.getString(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT)
                    ?.let { result.putString(KEY_ISO, it) }
            if (result.getInt(KEY_IMAGE_WIDTH, 0) == 0)
                dir.getInteger(ExifSubIFDDirectory.TAG_EXIF_IMAGE_WIDTH)
                    ?.let { result.putInt(KEY_IMAGE_WIDTH, it) }
            if (result.getInt(KEY_IMAGE_HEIGHT, 0) == 0)
                dir.getInteger(ExifSubIFDDirectory.TAG_EXIF_IMAGE_HEIGHT)
                    ?.let { result.putInt(KEY_IMAGE_HEIGHT, it) }
        }

        // GPS
        meta.getDirectoriesOfType(GpsDirectory::class.java).forEach { dir ->
            dir.geoLocation?.let {
                if (!result.containsKey(KEY_GPS_LAT)) {
                    result.putDouble(KEY_GPS_LAT, it.latitude)
                    result.putDouble(KEY_GPS_LON, it.longitude)
                }
            }
        }

        // XMP + feature flags
        val xmps = meta.getDirectoriesOfType(XmpDirectory::class.java)

        // Night mode
        val isNightMode = meta.getDirectoriesOfType(ExifSubIFDDirectory::class.java).any { dir ->
            dir.containsTag(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT) &&
                    dir.containsTag(ExifSubIFDDirectory.TAG_EXPOSURE_TIME) &&
                    run {
                        val isoVal = dir.getInt(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT)
                        val expVal = dir.getDouble(ExifSubIFDDirectory.TAG_EXPOSURE_TIME)
                        label.matches("(?i).*\\.NIGHT\\..*".toRegex()) ||
                                (isoVal < 100 && expVal > 0.01)
                    }
        }
        result.putBoolean(KEY_IS_NIGHT_MODE, isNightMode)

        // Photosphere
        val isPhotosphere = xmps.any { xmp ->
            xmp.xmpProperties.any { prop ->
                (PHOTOSPHERE_KEYS.any { key -> prop.key.contains(key, true) }
                        && prop.value == PHOTOSPHERE_VALUES[0])
                        || prop.value == PHOTOSPHERE_VALUES[1]
            }
        }
        result.putBoolean(KEY_IS_PHOTOSPHERE, isPhotosphere)

        // Panorama (but not photosphere)
        val isPanorama = xmps.any { xmp ->
            xmp.xmpProperties.any { prop ->
                PANORAMA_KEYS.any { key -> prop.key.contains(key, true) }
            }
        } && !isPhotosphere
        result.putBoolean(KEY_IS_PANORAMA, isPanorama)

        // Long exposure
        val isLongExposure = xmps.any { xmp ->
            xmp.xmpProperties.any { prop ->
                LONG_EXPOSURE_KEYS.any { key -> prop.key.contains(key, true) }
            }
        }
        result.putBoolean(KEY_IS_LONG_EXPOSURE, isLongExposure)

        // Motion photo
        val isMotionPhoto = xmps.any { xmp ->
            xmp.xmpProperties.any { prop ->
                (prop.key == "GCamera:MotionPhoto" && prop.value == "1") ||
                        (prop.key == "GCamera:MicroVideo" && prop.value == "1")
            }
        }
        result.putBoolean(KEY_IS_MOTION_PHOTO, isMotionPhoto)

        // Fallback dimensions via BitmapFactory not possible in isolated process
        // (no content resolver), so we return what we have. The client can fallback.

        return result
    }

    // ── Video metadata parsing (MediaMetadataRetriever) ───────────────────

    private fun parseVideoMetadata(input: Bundle): Bundle {
        val pfd = input
            .getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)
            ?: return Bundle().apply { putBoolean(KEY_ERROR, true) }

        return pfd.use { fd ->
            val result = Bundle()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(fd.fileDescriptor)

                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { result.putLong(KEY_DURATION_MS, it) }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()?.let { result.putInt(KEY_VIDEO_WIDTH, it) }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()?.let { result.putInt(KEY_VIDEO_HEIGHT, it) }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull()?.let { result.putInt(KEY_BIT_RATE, it) }

                val frameRate = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                    ?.toFloatOrNull()
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                        ?.let { cnt ->
                            result.getLong(KEY_DURATION_MS, 0L).takeIf { it > 0 }
                                ?.let { d -> cnt.toFloat() / (d / 1000f) }
                        }
                frameRate?.let { result.putFloat(KEY_FRAME_RATE, it) }

            } catch (exception: Exception) {
                // Some MOV containers cannot be opened by the platform retriever.
            } finally {
                retriever.release()
            }
            if (!result.containsKey(KEY_VIDEO_WIDTH) || !result.containsKey(KEY_VIDEO_HEIGHT)) {
                try {
                    val metadata = readContainerMetadata(pfd = fd)
                    val quickTime = metadata.getFirstDirectoryOfType(QuickTimeVideoDirectory::class.java)
                    val mp4 = metadata.getFirstDirectoryOfType(Mp4VideoDirectory::class.java)
                    val width = quickTime?.getInteger(QuickTimeVideoDirectory.TAG_WIDTH)
                        ?: mp4?.getInteger(Mp4VideoDirectory.TAG_WIDTH)
                    val height = quickTime?.getInteger(QuickTimeVideoDirectory.TAG_HEIGHT)
                        ?: mp4?.getInteger(Mp4VideoDirectory.TAG_HEIGHT)
                    if (!result.containsKey(KEY_VIDEO_WIDTH) && width != null && width > 0) {
                        result.putInt(KEY_VIDEO_WIDTH, width)
                    }
                    if (!result.containsKey(KEY_VIDEO_HEIGHT) && height != null && height > 0) {
                        result.putInt(KEY_VIDEO_HEIGHT, height)
                    }
                } catch (exception: Exception) {
                    // Retain any fields the platform retriever could read.
                }
            }
            if (result.isEmpty) result.putBoolean(KEY_ERROR, true)
            result
        }
    }

    // ── Raw metadata for the "View all metadata" screen ───────────────────

    private fun parseRawMetadata(input: Bundle): Bundle {
        val pfd = input
            .getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)
            ?: return Bundle().apply { putBoolean(KEY_ERROR, true) }

        val isVideo = input.getBoolean(KEY_IS_VIDEO, false)

        return pfd.use { fd ->
            if (isVideo) {
                parseRawVideoMetadata(fd)
            } else {
                parseRawImageMetadata(fd)
            }
        }
    }

    private fun readContainerMetadata(pfd: ParcelFileDescriptor): Metadata {
        try {
            Os.lseek(pfd.fileDescriptor, 0, OsConstants.SEEK_SET)
        } catch (exception: ErrnoException) {
            if (exception.errno != OsConstants.ESPIPE) throw exception
        }
        return ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(pfd.fileDescriptor)).use { stream ->
            ImageMetadataReader.readMetadata(stream)
        }
    }

    private fun appendContainerTags(
        pfd: ParcelFileDescriptor,
        result: Bundle,
        directoryNames: ArrayList<String>,
    ) {
        val metadata = readContainerMetadata(pfd = pfd)
        var remainingTags = MAX_RAW_TAGS
        for (directory in metadata.directories) {
            if (directoryNames.size >= MAX_RAW_DIRECTORIES || remainingTags == 0) break
            val tagNames = ArrayList<String>()
            val tagDescriptions = ArrayList<String>()
            for (tag in directory.tags) {
                if (remainingTags == 0) break
                val description = tag.description ?: continue
                tagNames.add(tag.tagName.take(MAX_RAW_TEXT_LENGTH))
                tagDescriptions.add(description.take(MAX_RAW_TEXT_LENGTH))
                remainingTags--
            }
            if (tagNames.isEmpty()) continue
            val directoryKey = "dir_${directoryNames.size}"
            directoryNames.add(directory.name.take(MAX_RAW_TEXT_LENGTH))
            result.putStringArrayList("${directoryKey}_names", tagNames)
            result.putStringArrayList("${directoryKey}_descs", tagDescriptions)
        }
    }

    private fun parseRawImageMetadata(pfd: ParcelFileDescriptor): Bundle {
        val result = Bundle()
        val directoryNames = ArrayList<String>()
        appendContainerTags(pfd = pfd, result = result, directoryNames = directoryNames)
        result.putStringArrayList(KEY_RAW_DIR_NAMES, directoryNames)
        return result
    }

    @Suppress("DEPRECATION")
    private fun parseRawVideoMetadata(pfd: ParcelFileDescriptor): Bundle {
        val result = Bundle()
        val directoryNames = ArrayList<String>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(pfd.fileDescriptor)
            val tagNames = ArrayList<String>()
            val tagDescs = ArrayList<String>()

            val keyMap = mapOf(
                MediaMetadataRetriever.METADATA_KEY_ALBUM to "Album",
                MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST to "Album Artist",
                MediaMetadataRetriever.METADATA_KEY_ARTIST to "Artist",
                MediaMetadataRetriever.METADATA_KEY_AUTHOR to "Author",
                MediaMetadataRetriever.METADATA_KEY_BITRATE to "Bitrate",
                MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER to "Track Number",
                MediaMetadataRetriever.METADATA_KEY_COMPILATION to "Compilation",
                MediaMetadataRetriever.METADATA_KEY_COMPOSER to "Composer",
                MediaMetadataRetriever.METADATA_KEY_DATE to "Date",
                MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER to "Disc Number",
                MediaMetadataRetriever.METADATA_KEY_DURATION to "Duration",
                MediaMetadataRetriever.METADATA_KEY_GENRE to "Genre",
                MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO to "Has Audio",
                MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO to "Has Video",
                MediaMetadataRetriever.METADATA_KEY_LOCATION to "Location",
                MediaMetadataRetriever.METADATA_KEY_MIMETYPE to "MIME Type",
                MediaMetadataRetriever.METADATA_KEY_NUM_TRACKS to "Number of Tracks",
                MediaMetadataRetriever.METADATA_KEY_TITLE to "Title",
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT to "Video Height",
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH to "Video Width",
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION to "Video Rotation",
                MediaMetadataRetriever.METADATA_KEY_WRITER to "Writer",
                MediaMetadataRetriever.METADATA_KEY_YEAR to "Year",
                MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT to "Frame Count",
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE to "Capture Frame Rate",
                MediaMetadataRetriever.METADATA_KEY_COLOR_STANDARD to "Color Standard",
                MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER to "Color Transfer",
                MediaMetadataRetriever.METADATA_KEY_COLOR_RANGE to "Color Range",
                MediaMetadataRetriever.METADATA_KEY_SAMPLERATE to "Sample Rate",
                MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE to "Bits Per Sample",
            )
            for ((key, name) in keyMap) {
                retriever.extractMetadata(key)?.let { value ->
                    tagNames.add(name.take(MAX_RAW_TEXT_LENGTH))
                    tagDescs.add(value.take(MAX_RAW_TEXT_LENGTH))
                }
            }
            if (tagNames.isNotEmpty()) {
                directoryNames.add("Video Metadata")
                result.putStringArrayList("dir_0_names", tagNames)
                result.putStringArrayList("dir_0_descs", tagDescs)
            }
        } catch (exception: Exception) {
            // Continue with rich container tags if the platform cannot open the video.
        } finally {
            retriever.release()
        }
        try {
            appendContainerTags(pfd = pfd, result = result, directoryNames = directoryNames)
        } catch (exception: Exception) {
            // Keep platform tags when the container is unsupported or malformed.
        }
        result.putStringArrayList(KEY_RAW_DIR_NAMES, directoryNames)
        return result
    }

    companion object {
        // Bound raw-tag replies below Binder's transaction limit, including rich MOV tags.
        private const val MAX_RAW_DIRECTORIES = 32
        private const val MAX_RAW_TAGS = 256
        private const val MAX_RAW_TEXT_LENGTH = 512


        // Message types
        const val MSG_PARSE_IMAGE = 1
        const val MSG_PARSE_VIDEO = 2
        const val MSG_PARSE_RAW_METADATA = 3
        const val MSG_REMOVE_METADATA = 4
        const val MSG_READ_CAPTURE_DETAILS = 5

        // Bundle keys — input
        const val KEY_PFD = "pfd"
        const val KEY_LABEL = "label"
        const val KEY_IS_VIDEO = "is_video"
        const val KEY_OUTPUT_PFD = "output_pfd"
        const val KEY_REMOVAL_MODE = "removal_mode"

        // Bundle keys — output (image EXIF)
        const val KEY_IMAGE_DESCRIPTION = "image_description"
        const val KEY_DATETIME_ORIGINAL = "datetime_original"
        const val KEY_MANUFACTURER = "manufacturer"
        const val KEY_MODEL = "model"
        const val KEY_APERTURE = "aperture"
        const val KEY_EXPOSURE_TIME = "exposure_time"
        const val KEY_ISO = "iso"
        const val KEY_GPS_LAT = "gps_lat"
        const val KEY_GPS_LON = "gps_lon"
        const val KEY_IMAGE_WIDTH = "image_width"
        const val KEY_IMAGE_HEIGHT = "image_height"
        const val KEY_RES_X = "res_x"
        const val KEY_RES_Y = "res_y"
        const val KEY_RES_UNIT = "res_unit"

        // Bundle keys — output (video)
        const val KEY_DURATION_MS = "duration_ms"
        const val KEY_VIDEO_WIDTH = "video_width"
        const val KEY_VIDEO_HEIGHT = "video_height"
        const val KEY_FRAME_RATE = "frame_rate"
        const val KEY_BIT_RATE = "bit_rate"

        // Bundle keys — output (flags)
        const val KEY_IS_NIGHT_MODE = "is_night_mode"
        const val KEY_IS_PANORAMA = "is_panorama"
        const val KEY_IS_PHOTOSPHERE = "is_photosphere"
        const val KEY_IS_LONG_EXPOSURE = "is_long_exposure"
        const val KEY_IS_MOTION_PHOTO = "is_motion_photo"

        // Bundle keys — output (raw metadata)
        const val KEY_RAW_DIR_NAMES = "raw_dir_names"

        // Bundle keys — error
        const val KEY_ERROR = "error"
        const val KEY_IS_UNSUPPORTED = "is_unsupported"
        const val KEY_ERROR_MESSAGE = "error_message"

        // Feature flag detection constants (mirrored from MediaMetadata companion)
        val PANORAMA_KEYS = arrayOf("ProjectionType", "FullPanoHeightPixels", "FullPanoWidthPixels")
        val PHOTOSPHERE_KEYS = arrayOf("IsPhotosphere", "UsePanoramaViewer")
        val PHOTOSPHERE_VALUES = arrayOf(
            "True",
            "com.google.android.apps.camera.gallery.specialtype.SpecialType-PHOTOSPHERE"
        )
        val LONG_EXPOSURE_KEYS = arrayOf("BurstID", "CameraBurstID")
    }
}
