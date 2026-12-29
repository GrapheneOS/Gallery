package com.dot.gallery.core.metadata

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val MARKER_PREFIX = 0xFF
private const val TEMPORARY = 0x01
private const val FRAME_HEADERS_START = 0xC0
private const val FRAME_HEADERS_END = 0xCF
private const val FIRST_RESTART = 0xD0
private const val LAST_RESTART = 0xD7
private const val START_OF_IMAGE = 0xD8
private const val END_OF_IMAGE = 0xD9
private const val START_OF_SCAN = 0xDA
private const val HIERARCHICAL_EXPANSION = 0xDF
private const val APP0 = 0xE0
private const val APP1 = 0xE1
private const val APP2 = 0xE2
private const val APP13 = 0xED
private const val APP14 = 0xEE
private const val COMMENT = 0xFE

private const val MAX_PAYLOAD_BYTES = 0xFFFF - 2
private const val JFIF_BYTES = 14
private const val JFIF_THUMBNAIL_WIDTH = 12
private const val EXTENDED_XMP_CHUNK_OFFSET = 71
private const val EXTENDED_XMP_HEADER_BYTES = 75

private const val TAG_MULTI_PICTURE_ENTRIES = 0xB002
private const val MULTI_PICTURE_ENTRY_BYTES = 16

private val jpegHeader = byteArrayOf(-1, START_OF_IMAGE.toByte(), -1)
private val jfifHeader = "JFIF\u0000".toByteArray()
private val exifHeader = "Exif\u0000\u0000".toByteArray()
private val xmpHeader = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray()
private val extendedXmpHeader = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray()
private val photoshopHeader = "Photoshop 3.0\u0000".toByteArray()
private val adobeHeader = "Adobe".toByteArray()
private val multiPictureHeader = "MPF\u0000".toByteArray()

/** Colour profile, the directory of images after the main one, and ISO 21496-1 gain map data. */
private val functionalApp2Headers = listOf(
    "ICC_PROFILE\u0000".toByteArray(),
    multiPictureHeader,
    "urn:iso:std:iso:ts:21496:-1\u0000".toByteArray(),
)

/** Players find the video of a Samsung motion photo by this text. */
private val samsungVideoMarker = "MotionPhoto_Data".toByteArray()

/** [end] is past [payloadEnd] only for a scan, which is followed by its compressed data. */
private class JpegSegment(
    val marker: Int,
    val payloadStart: Int,
    val payloadEnd: Int,
    val end: Int,
)

private class JpegImage(
    val segments: List<JpegSegment>,
    val end: Int,
    val hasEndMarker: Boolean,
)

internal fun isJpeg(source: ByteArray, offset: Int): Boolean {
    return source.matchesAt(offset = offset, expected = jpegHeader)
}

internal fun removeJpegMetadata(source: ByteArray, mode: MetadataRemovalMode): ByteArray {
    val image = parseJpeg(source = source, start = 0)
    val payloads = filterPayloads(source = source, segments = image.segments, mode = mode)
    val trailer = cleanTrailer(source = source, start = image.end, mode = mode)
    val output = ByteArrayOutputStream(source.size)
    var directoryRange: IntRange? = null
    var directoryShift = 0

    output.writeMarker(marker = START_OF_IMAGE)
    for ((segment, payload) in image.segments.zip(payloads)) {
        val isDirectory = segment.marker == APP2 &&
                payload?.matchesAt(offset = 0, expected = multiPictureHeader) == true
        // The directory lists the images of the trailer.
        val isWritten = !isDirectory || trailer != null
        if (payload != null && isWritten) {
            output.writeMarker(marker = segment.marker)
            output.write(ByteBuffer.allocate(2).putShort((payload.size + 2).toShort()).array())
            if (isDirectory) {
                directoryRange = output.size() until output.size() + payload.size
                directoryShift = output.size() - segment.payloadStart
            }
            output.write(payload)
            output.write(source, segment.payloadEnd, segment.end - segment.payloadEnd)
        }
    }
    output.writeMarker(marker = END_OF_IMAGE)

    val imageEnd = output.size()
    if (trailer != null) {
        output.write(trailer)
    }
    val result = output.toByteArray()
    if (directoryRange != null) {
        moveMultiPictureEntries(
            image = result,
            directoryRange = directoryRange,
            directoryShift = directoryShift,
            imageShift = imageEnd - image.end,
        )
    }
    return result
}

private fun parseJpeg(source: ByteArray, start: Int): JpegImage {
    val segments = mutableListOf<JpegSegment>()
    var position = start + 2
    while (position < source.size) {
        if (source.unsignedByteAt(offset = position) != MARKER_PREFIX) {
            throw MalformedMediaException(message = "JPEG marker expected at $position")
        }
        while (position < source.size && source.unsignedByteAt(offset = position) == MARKER_PREFIX) {
            position++
        }
        if (position == source.size) {
            break
        }

        val marker = source.unsignedByteAt(offset = position++)
        when (marker) {
            END_OF_IMAGE -> {
                requireScan(segments = segments)
                return JpegImage(segments = segments, end = position, hasEndMarker = true)
            }

            TEMPORARY, in FIRST_RESTART..LAST_RESTART -> Unit

            else -> {
                val segment = readSegment(source = source, marker = marker, lengthPosition = position)
                segments += segment
                position = segment.end
            }
        }
    }

    requireScan(segments = segments)
    return JpegImage(segments = segments, end = source.size, hasEndMarker = false)
}

private fun requireScan(segments: List<JpegSegment>) {
    if (segments.none { segment -> segment.marker == START_OF_SCAN }) {
        throw MalformedMediaException(message = "JPEG has no picture data")
    }
}

private fun readSegment(source: ByteArray, marker: Int, lengthPosition: Int): JpegSegment {
    if (lengthPosition > source.size - 2) {
        throw MalformedMediaException(message = "JPEG segment is cut off at $lengthPosition")
    }

    val segmentBytes = ByteBuffer.wrap(source).getShort(lengthPosition).toInt() and 0xFFFF
    val payloadEnd = lengthPosition + segmentBytes
    if (segmentBytes < 2 || payloadEnd > source.size) {
        throw MalformedMediaException(message = "JPEG segment has a wrong length at $lengthPosition")
    }

    return JpegSegment(
        marker = marker,
        payloadStart = lengthPosition + 2,
        payloadEnd = payloadEnd,
        end = when (marker) {
            START_OF_SCAN -> findScanEnd(source = source, start = payloadEnd)
            else -> payloadEnd
        },
    )
}

private fun findScanEnd(source: ByteArray, start: Int): Int {
    val markerPrefix = MARKER_PREFIX.toByte()
    var position = start
    while (position < source.size - 1) {
        // Nearly every byte of a photo passes here, and calls would take most of the time.
        if (source[position] != markerPrefix) {
            position++
            continue
        }

        when (source.unsignedByteAt(offset = position + 1)) {
            MARKER_PREFIX -> position++
            0, in FIRST_RESTART..LAST_RESTART -> position += 2
            else -> return position
        }
    }
    return source.size
}

/** Filtered payloads in segment order: null when dropped, the same content when kept. */
private fun filterPayloads(
    source: ByteArray,
    segments: List<JpegSegment>,
    mode: MetadataRemovalMode,
): List<ByteArray?> {
    val payloads = segments.map { segment ->
        source.copyOfRange(fromIndex = segment.payloadStart, toIndex = segment.payloadEnd)
    }
    val keepsExtendedXmp = mode == MetadataRemovalMode.LOCATION &&
            !hasRemovableExtendedXmp(payloads = payloads)

    return segments.zip(payloads) { segment, payload ->
        when (segment.marker) {
            APP0 -> filterJfif(payload = payload)
            APP1 -> filterApp1(payload = payload, mode = mode, keepsExtendedXmp = keepsExtendedXmp)

            APP2 -> {
                payload.takeIf {
                    functionalApp2Headers.any { header -> payload.matchesAt(offset = 0, expected = header) }
                }
            }

            APP13 -> {
                filterHeadedPayload(payload = payload, header = photoshopHeader) { resources ->
                    when (mode) {
                        MetadataRemovalMode.ALL -> null
                        MetadataRemovalMode.LOCATION -> filterPhotoshopLocation(resources = resources)
                    }
                }
            }

            APP14 -> payload.takeIf { payload.matchesAt(offset = 0, expected = adobeHeader) }
            COMMENT -> payload.takeIf { mode == MetadataRemovalMode.LOCATION }
            in FRAME_HEADERS_START..FRAME_HEADERS_END -> payload
            in START_OF_SCAN..HIERARCHICAL_EXPANSION -> payload
            else -> null
        }
    }
}

private fun filterJfif(payload: ByteArray): ByteArray? {
    return when {
        payload.size < JFIF_BYTES || !payload.matchesAt(offset = 0, expected = jfifHeader) -> null
        payload.size == JFIF_BYTES -> payload

        else -> {
            payload.copyOf(newSize = JFIF_BYTES).also { header ->
                header.fill(element = 0, fromIndex = JFIF_THUMBNAIL_WIDTH)
            }
        }
    }
}

private fun filterApp1(
    payload: ByteArray,
    mode: MetadataRemovalMode,
    keepsExtendedXmp: Boolean,
): ByteArray? {
    return when {
        payload.matchesAt(offset = 0, expected = exifHeader) -> {
            filterHeadedPayload(payload = payload, header = exifHeader) { tiff ->
                filterExif(tiff = tiff, mode = mode)
            }
        }

        payload.matchesAt(offset = 0, expected = xmpHeader) -> {
            filterHeadedPayload(payload = payload, header = xmpHeader) { packet ->
                filterXmp(packet = packet, mode = mode)
            }
        }

        payload.matchesAt(offset = 0, expected = extendedXmpHeader) -> payload.takeIf { keepsExtendedXmp }
        else -> null
    }
}

private fun filterHeadedPayload(
    payload: ByteArray,
    header: ByteArray,
    filter: (ByteArray) -> ByteArray?,
): ByteArray? {
    if (!payload.matchesAt(offset = 0, expected = header)) {
        return null
    }

    return filter(payload.copyOfRange(fromIndex = header.size, toIndex = payload.size))
        ?.let { filtered -> header + filtered }
        ?.takeIf { it.size <= MAX_PAYLOAD_BYTES }
}

/** XMP over 64 KiB is split between segments, so it can only be read as a whole. */
private fun hasRemovableExtendedXmp(payloads: List<ByteArray>): Boolean {
    val chunks = payloads.filter { payload ->
        payload.size >= EXTENDED_XMP_HEADER_BYTES &&
                payload.matchesAt(offset = 0, expected = extendedXmpHeader)
    }
    val output = ByteArrayOutputStream()
    for (chunk in chunks.sortedBy { ByteBuffer.wrap(it).getInt(EXTENDED_XMP_CHUNK_OFFSET) }) {
        output.write(chunk, EXTENDED_XMP_HEADER_BYTES, chunk.size - EXTENDED_XMP_HEADER_BYTES)
    }

    val packet = output.toByteArray()
    return filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION) !== packet
}

/**
 * Cleans what follows the main image: gain maps, motion photo videos and vendor data. The length
 * never changes, because XMP and vendor formats locate these parts by their distance to the end
 * of the file. Null when nothing useful is there.
 */
private fun cleanTrailer(source: ByteArray, start: Int, mode: MetadataRemovalMode): ByteArray? {
    val trailer = source.copyOfRange(fromIndex = start, toIndex = source.size)
    var hasMedia = false
    var position = 0
    while (position < trailer.size) {
        val mediaEnd = when {
            isJpeg(source = trailer, offset = position) -> {
                cleanEmbeddedJpeg(media = trailer, start = position, mode = mode)
            }

            isMp4(source = trailer, offset = position) -> {
                cleanEmbeddedMp4(media = trailer, start = position, mode = mode)
            }

            else -> null
        }
        when {
            mediaEnd != null -> {
                hasMedia = true
                position = mediaEnd
            }

            trailer.matchesAt(offset = position, expected = samsungVideoMarker) -> {
                position += samsungVideoMarker.size
            }

            else -> trailer[position++] = 0
        }
    }
    return trailer.takeIf { hasMedia }
}

/** Returns a copy of the same length without metadata, or null when [image] is not a whole JPEG. */
internal fun cleanEmbeddedImage(image: ByteArray): ByteArray? {
    val cleaned = image.copyOf()
    val end = when {
        isJpeg(source = cleaned, offset = 0) -> {
            cleanEmbeddedJpeg(media = cleaned, start = 0, mode = MetadataRemovalMode.ALL)
        }

        else -> null
    }
    return end?.let { imageEnd ->
        cleaned.fill(element = 0, fromIndex = imageEnd)
        cleaned
    }
}

/** Returns the position after the image, or null when the bytes only look like one. */
private fun cleanEmbeddedJpeg(media: ByteArray, start: Int, mode: MetadataRemovalMode): Int? {
    val image = try {
        parseJpeg(source = media, start = start)
    } catch (_: MalformedMediaException) {
        null
    }
    if (image == null || !image.hasEndMarker) {
        return null
    }

    val payloads = filterPayloads(source = media, segments = image.segments, mode = mode)
    for ((segment, payload) in image.segments.zip(payloads)) {
        val capacity = segment.payloadEnd - segment.payloadStart
        val isXmp = payload?.matchesAt(offset = 0, expected = xmpHeader) == true
        val padding = when {
            payload == null || isXmp -> ' '.code.toByte()
            else -> 0
        }
        media.fill(element = padding, fromIndex = segment.payloadStart, toIndex = segment.payloadEnd)
        when {
            payload == null || payload.size > capacity -> {
                media[segment.payloadStart - 3] = COMMENT.toByte()
            }

            else -> payload.copyInto(destination = media, destinationOffset = segment.payloadStart)
        }
    }
    return image.end
}

/** Offsets in the directory count from its own header, which moves along with the segments. */
private fun moveMultiPictureEntries(
    image: ByteArray,
    directoryRange: IntRange,
    directoryShift: Int,
    imageShift: Int,
) {
    val headerStart = directoryRange.first + multiPictureHeader.size
    // A copy, so that a damaged directory cannot point to the bytes after its segment.
    val tiff = image.copyOfRange(fromIndex = headerStart, toIndex = directoryRange.last + 1)
    val buffer = tiffBuffer(tiff = tiff)
        ?: throw MalformedMediaException(message = "The directory of embedded images has a wrong header")
    try {
        val directory = buffer.getInt(4)
        val tagCount = buffer.getShort(directory).toInt() and 0xFFFF
        for (index in 0 until tagCount) {
            val tag = directory + 2 + index * 12
            if (buffer.getShort(tag).toInt() and 0xFFFF == TAG_MULTI_PICTURE_ENTRIES) {
                val entriesStart = buffer.getInt(tag + 8)
                val entryCount = buffer.getInt(tag + 4) / MULTI_PICTURE_ENTRY_BYTES
                for (entry in 0 until entryCount) {
                    val sizePosition = entriesStart + entry * MULTI_PICTURE_ENTRY_BYTES + 4
                    val offset = buffer.getInt(sizePosition + 4)
                    when (offset) {
                        0 -> buffer.putInt(sizePosition, buffer.getInt(sizePosition) + imageShift)
                        else -> buffer.putInt(sizePosition + 4, offset + imageShift - directoryShift)
                    }
                }
            }
        }
    } catch (_: IndexOutOfBoundsException) {
        throw MalformedMediaException(message = "The directory of embedded images is damaged")
    }
    tiff.copyInto(destination = image, destinationOffset = headerStart)
}

private fun ByteArrayOutputStream.writeMarker(marker: Int) {
    write(MARKER_PREFIX)
    write(marker)
}
