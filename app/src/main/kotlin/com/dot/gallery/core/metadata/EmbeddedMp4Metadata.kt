package com.dot.gallery.core.metadata

import java.nio.ByteBuffer

private const val BOX_HEADER_BYTES = 8
private const val LARGE_BOX_HEADER_BYTES = 16
private const val SAMPLE_DESCRIPTIONS_START = 8

private val fileType = "ftyp".toByteArray()
private val freeSpace = "free".toByteArray()
private val containerTypes = setOf("moov", "trak", "mdia", "minf", "stbl")
private val metadataTypes = setOf("udta", "meta", "uuid", "free", "skip")
private val timestampedTypes = setOf("mvhd", "tkhd", "mdhd")

/** Tracks that record the position or vendor telemetry next to the video. */
private val telemetryTypes = setOf("camm", "gpmd", "mebx", "rtmd")

private class Mp4Box(
    val type: String,
    val start: Int,
    val payloadStart: Int,
    val end: Int,
)

internal fun isMp4(source: ByteArray, offset: Int): Boolean {
    return source.matchesAt(offset = offset + 4, expected = fileType)
}

/**
 * Blanks metadata of the video at [start] without moving any byte, and returns its end.
 *
 * @throws UnsupportedMediaFormatException when a track holds positions among its samples
 * @throws MalformedMediaException when the structure cannot be followed
 */
internal fun cleanEmbeddedMp4(media: ByteArray, start: Int, mode: MetadataRemovalMode): Int {
    var hasMovie = false
    var position = start
    while (true) {
        val box = readBox(media = media, start = position, limit = media.size) ?: break
        hasMovie = hasMovie || box.type == "moov"
        cleanBox(media = media, box = box, mode = mode)
        position = box.end
    }
    if (!hasMovie) {
        throw MalformedMediaException(message = "The embedded video has no description")
    }
    return position
}

private fun cleanBox(media: ByteArray, box: Mp4Box, mode: MetadataRemovalMode) {
    when (box.type) {
        in metadataTypes -> {
            freeSpace.copyInto(destination = media, destinationOffset = box.start + 4)
            media.fill(element = 0, fromIndex = box.payloadStart, toIndex = box.end)
        }

        in containerTypes -> {
            var position = box.payloadStart
            while (position < box.end) {
                val child = readBox(media = media, start = position, limit = box.end)
                    ?: throw MalformedMediaException(message = "Damaged video box at $position")
                cleanBox(media = media, box = child, mode = mode)
                position = child.end
            }
        }

        in timestampedTypes -> {
            if (mode == MetadataRemovalMode.ALL) {
                eraseTimestamps(media = media, box = box)
            }
        }

        "stsd" -> rejectTelemetry(media = media, box = box)
    }
}

private fun eraseTimestamps(media: ByteArray, box: Mp4Box) {
    val timestampsStart = box.payloadStart + 4
    val timestampBytes = when {
        box.payloadStart < box.end && media[box.payloadStart] == 1.toByte() -> 16
        else -> 8
    }
    if (timestampsStart + timestampBytes > box.end) {
        throw MalformedMediaException(message = "Video header is cut off")
    }
    media.fill(
        element = 0,
        fromIndex = timestampsStart,
        toIndex = timestampsStart + timestampBytes,
    )
}

private fun rejectTelemetry(media: ByteArray, box: Mp4Box) {
    var position = box.payloadStart + SAMPLE_DESCRIPTIONS_START
    while (position < box.end) {
        val description = readBox(media = media, start = position, limit = box.end)
            ?: throw MalformedMediaException(message = "Damaged sample description at $position")
        if (description.type in telemetryTypes) {
            throw UnsupportedMediaFormatException(message = "The embedded video records telemetry")
        }
        position = description.end
    }
}

private fun readBox(media: ByteArray, start: Int, limit: Int): Mp4Box? {
    if (start > limit - BOX_HEADER_BYTES) {
        return null
    }

    val buffer = ByteBuffer.wrap(media)
    val shortSize = buffer.getInt(start).toLong() and 0xFFFFFFFFL
    val headerBytes = when {
        shortSize == 1L && start <= limit - LARGE_BOX_HEADER_BYTES -> LARGE_BOX_HEADER_BYTES
        else -> BOX_HEADER_BYTES
    }
    val boxBytes = when {
        shortSize == 0L -> (limit - start).toLong()
        headerBytes == LARGE_BOX_HEADER_BYTES -> buffer.getLong(start + BOX_HEADER_BYTES)
        else -> shortSize
    }
    val isTypeReadable = (start + 4 until start + BOX_HEADER_BYTES).all { index ->
        // QuickTime names start with a copyright sign, a single byte in its encoding.
        media[index] in 0x20..0x7E || media[index] == 0xA9.toByte()
    }
    return when {
        !isTypeReadable || boxBytes !in headerBytes..limit - start -> null
        else -> Mp4Box(
            type = String(media, start + 4, 4, Charsets.ISO_8859_1),
            start = start,
            payloadStart = start + headerBytes,
            end = start + boxBytes.toInt(),
        )
    }
}
