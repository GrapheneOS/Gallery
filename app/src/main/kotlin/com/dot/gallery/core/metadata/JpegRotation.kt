package com.dot.gallery.core.metadata

import java.io.EOFException
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.min

private const val MARKER_PREFIX = 0xFF
private const val MARKER_START_OF_IMAGE = 0xD8
private const val MARKER_START_OF_SCAN = 0xDA
private const val MARKER_END_OF_IMAGE = 0xD9
private const val MARKER_APP0 = 0xE0
private const val MARKER_APP1 = 0xE1
private const val MARKER_BYTES = 2
private const val SEGMENT_HEADER_BYTES = 4
private const val MAX_SEGMENT_LENGTH = 0xFFFF

private const val TIFF_LITTLE_ENDIAN: Short = 0x4949
private const val TIFF_BIG_ENDIAN: Short = 0x4D4D
private const val TIFF_MAGIC: Short = 42
private const val TIFF_HEADER_BYTES = 8
private const val DIRECTORY_POINTER_OFFSET = 4
private const val DIRECTORY_COUNT_BYTES = 2
private const val DIRECTORY_ENTRY_BYTES = 12
private const val NEXT_DIRECTORY_BYTES = 4
private const val ENTRY_TYPE_OFFSET = 2
private const val ENTRY_VALUE_OFFSET = 8

private const val TAG_ORIENTATION = 0x0112
private const val TYPE_SHORT: Short = 3
private const val TYPE_LONG: Short = 4
private const val ORIENTATION_NORMAL = 1
private const val RIGHT_ANGLE_DEGREES = 90

private val EXIF_SIGNATURE = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)

/** EXIF orientations in the order of clockwise quarter turns. */
private val PLAIN_ORIENTATIONS = listOf(1, 6, 3, 8)
private val MIRRORED_ORIENTATIONS = listOf(2, 7, 4, 5)

/** The [bytes] to put in place of [replacedByteCount] bytes at [offset]. */
internal class JpegEdit(
    val offset: Long,
    val replacedByteCount: Int,
    val bytes: ByteArray,
) {

    val keepsFileSize: Boolean
        get() = bytes.size == replacedByteCount

    fun copyEdited(jpeg: FileInputStream, destination: OutputStream) {
        jpeg.channel.position(0L)
        destination.write(jpeg.readNBytes(offset.toInt()))
        destination.write(bytes)
        jpeg.channel.position(offset + replacedByteCount)
        jpeg.copyTo(destination)
    }
}

/**
 * Finds the edit that turns [jpeg] clockwise by [degrees], a multiple of 90. It changes only the
 * EXIF orientation: the picture and the rest of the metadata, even unknown or damaged, stay.
 *
 * @throws IOException when the file is not a JPEG or its EXIF has no room for the orientation
 */
internal fun findJpegRotation(jpeg: FileChannel, degrees: Int): JpegEdit {
    var offset = MARKER_BYTES.toLong()

    if (readMarker(jpeg = jpeg, offset = 0L) != MARKER_START_OF_IMAGE) {
        throw IOException("Not a JPEG file")
    }

    var newSegmentOffset = offset

    while (true) {
        val marker = readMarker(jpeg = jpeg, offset = offset)

        if (marker == MARKER_START_OF_SCAN || marker == MARKER_END_OF_IMAGE) {
            break
        }

        // Any number of extra 0xFF bytes can precede a marker.
        if (marker == MARKER_PREFIX) {
            offset += 1
            continue
        }

        val segment = readSegment(jpeg = jpeg, offset = offset)

        if (marker == MARKER_APP1) {
            val edit = rotateExifSegment(segment = segment, segmentOffset = offset, degrees = degrees)

            if (edit != null) {
                return edit
            }
        }

        // JFIF requires its APP0 segments to stay first.
        if (marker == MARKER_APP0 && offset == newSegmentOffset) {
            newSegmentOffset += segment.size
        }

        offset += segment.size
    }

    val header = ByteBuffer.allocate(TIFF_HEADER_BYTES)
        .putShort(TIFF_BIG_ENDIAN)
        .putShort(TIFF_MAGIC)
        .putInt(0)

    return JpegEdit(
        offset = newSegmentOffset,
        replacedByteCount = 0,
        bytes = createExifSegment(
            tiff = addOrientation(
                tiff = header,
                directory = TiffDirectory(entriesOffset = TIFF_HEADER_BYTES, entryCount = 0),
                orientation = turnClockwise(orientation = ORIENTATION_NORMAL, degrees = degrees),
            ),
        ),
    )
}

private fun readMarker(jpeg: FileChannel, offset: Long): Int {
    val bytes = readBytes(jpeg = jpeg, offset = offset, count = MARKER_BYTES)

    if (bytes[0] != MARKER_PREFIX.toByte()) {
        throw IOException("Not a JPEG marker at $offset")
    }

    return bytes[1].toInt() and 0xFF
}

private fun readSegment(jpeg: FileChannel, offset: Long): ByteArray {
    val header = readBytes(jpeg = jpeg, offset = offset, count = SEGMENT_HEADER_BYTES)
    val length = ByteBuffer.wrap(header).getShort(MARKER_BYTES).toInt() and 0xFFFF

    return readBytes(jpeg = jpeg, offset = offset, count = MARKER_BYTES + length)
}

private fun readBytes(jpeg: FileChannel, offset: Long, count: Int): ByteArray {
    val buffer = ByteBuffer.allocate(count)

    while (buffer.hasRemaining()) {
        if (jpeg.read(buffer, offset + buffer.position()) == -1) {
            throw EOFException("The JPEG file ends too early")
        }
    }

    return buffer.array()
}

/** Returns null when the segment holds no EXIF that image viewers could read. */
private fun rotateExifSegment(segment: ByteArray, segmentOffset: Long, degrees: Int): JpegEdit? {
    val tiffOffset = SEGMENT_HEADER_BYTES + EXIF_SIGNATURE.size

    if (segment.size < tiffOffset + TIFF_HEADER_BYTES) {
        return null
    }

    val signature = segment.copyOfRange(fromIndex = SEGMENT_HEADER_BYTES, toIndex = tiffOffset)

    if (!signature.contentEquals(EXIF_SIGNATURE)) {
        return null
    }

    val tiff = ByteBuffer.wrap(segment, tiffOffset, segment.size - tiffOffset).slice()
    val directory = findMainDirectory(tiff = tiff) ?: return null
    val entryOffset = directory.findEntry(tiff = tiff, tag = TAG_ORIENTATION)
    val orientation = turnClockwise(
        orientation = readOrientation(tiff = tiff, entryOffset = entryOffset),
        degrees = degrees,
    )

    return when (entryOffset) {
        null -> {
            JpegEdit(
                offset = segmentOffset,
                replacedByteCount = segment.size,
                bytes = createExifSegment(
                    tiff = addOrientation(
                        tiff = tiff,
                        directory = directory,
                        orientation = orientation,
                    ),
                ),
            )
        }

        else -> {
            val entry = createOrientationEntry(order = tiff.order(), orientation = orientation)
            JpegEdit(
                offset = segmentOffset + tiffOffset + entryOffset,
                replacedByteCount = entry.size,
                bytes = entry,
            )
        }
    }
}

private class TiffDirectory(val entriesOffset: Int, val entryCount: Int) {

    val endOffset: Int
        get() = entriesOffset + entryCount * DIRECTORY_ENTRY_BYTES

    fun findEntry(tiff: ByteBuffer, tag: Int): Int? {
        return (entriesOffset until endOffset step DIRECTORY_ENTRY_BYTES).firstOrNull { offset ->
            tiff.getShort(offset).toInt() and 0xFFFF == tag
        }
    }
}

/**
 * Finds the entries that can be read, even in a directory that is cut off or missing. Also sets
 * the byte order of [tiff].
 */
private fun findMainDirectory(tiff: ByteBuffer): TiffDirectory? {
    val order = when (tiff.getShort(0)) {
        TIFF_LITTLE_ENDIAN -> ByteOrder.LITTLE_ENDIAN
        TIFF_BIG_ENDIAN -> ByteOrder.BIG_ENDIAN
        else -> return null
    }

    tiff.order(order)

    if (tiff.getShort(Short.SIZE_BYTES) != TIFF_MAGIC) {
        return null
    }

    val offset = tiff.getInt(DIRECTORY_POINTER_OFFSET)

    if (offset !in TIFF_HEADER_BYTES..tiff.limit() - DIRECTORY_COUNT_BYTES) {
        return TiffDirectory(entriesOffset = tiff.limit(), entryCount = 0)
    }

    val entriesOffset = offset + DIRECTORY_COUNT_BYTES
    val declaredEntryCount = tiff.getShort(offset).toInt() and 0xFFFF
    val readableEntryCount = (tiff.limit() - entriesOffset) / DIRECTORY_ENTRY_BYTES

    return TiffDirectory(
        entriesOffset = entriesOffset,
        entryCount = min(declaredEntryCount, readableEntryCount),
    )
}

private fun readOrientation(tiff: ByteBuffer, entryOffset: Int?): Int {
    if (entryOffset == null) {
        return ORIENTATION_NORMAL
    }

    return when (tiff.getShort(entryOffset + ENTRY_TYPE_OFFSET)) {
        TYPE_SHORT -> tiff.getShort(entryOffset + ENTRY_VALUE_OFFSET).toInt()
        TYPE_LONG -> tiff.getInt(entryOffset + ENTRY_VALUE_OFFSET)
        else -> ORIENTATION_NORMAL
    }
}

/** Viewers show an image with an [orientation] outside of the standard as it is stored. */
private fun turnClockwise(orientation: Int, degrees: Int): Int {
    val orientations = when (orientation) {
        in MIRRORED_ORIENTATIONS -> MIRRORED_ORIENTATIONS
        else -> PLAIN_ORIENTATIONS
    }

    val turns = orientations.indexOf(orientation).coerceAtLeast(0) + degrees / RIGHT_ANGLE_DEGREES

    return orientations[turns.mod(orientations.size)]
}

private fun createOrientationEntry(order: ByteOrder, orientation: Int): ByteArray {
    return ByteBuffer.allocate(DIRECTORY_ENTRY_BYTES)
        .order(order)
        .putShort(TAG_ORIENTATION.toShort())
        .putShort(TYPE_SHORT)
        .putInt(1)
        .putShort(orientation.toShort())
        .array()
}

/**
 * Appends a copy of [directory] with the orientation instead of shifting the data after it,
 * because maker notes can hold offsets that nobody else can update.
 */
private fun addOrientation(
    tiff: ByteBuffer,
    directory: TiffDirectory,
    orientation: Int,
): ByteArray {
    val bytes = ByteArray(tiff.limit())
    tiff.get(0, bytes)

    val entries = (directory.entriesOffset until directory.endOffset step DIRECTORY_ENTRY_BYTES)
        .map { offset -> bytes.copyOfRange(fromIndex = offset, toIndex = offset + DIRECTORY_ENTRY_BYTES) }
    val (entriesBefore, entriesAfter) = entries.partition { entry ->
        ByteBuffer.wrap(entry).order(tiff.order()).short.toInt() and 0xFFFF < TAG_ORIENTATION
    }

    val nextDirectoryOffset = when {
        directory.endOffset + NEXT_DIRECTORY_BYTES <= tiff.limit() -> tiff.getInt(directory.endOffset)
        else -> 0
    }

    // TIFF requires directories to start at an even offset.
    val newDirectoryOffset = bytes.size + bytes.size % 2
    val newDirectoryBytes = DIRECTORY_COUNT_BYTES +
        (entries.size + 1) * DIRECTORY_ENTRY_BYTES + NEXT_DIRECTORY_BYTES

    return ByteBuffer.allocate(newDirectoryOffset + newDirectoryBytes).apply {
        order(tiff.order())
        put(bytes)
        putInt(DIRECTORY_POINTER_OFFSET, newDirectoryOffset)
        position(newDirectoryOffset)
        putShort((entries.size + 1).toShort())
        entriesBefore.forEach(::put)
        put(createOrientationEntry(order = tiff.order(), orientation = orientation))
        entriesAfter.forEach(::put)
        putInt(nextDirectoryOffset)
    }.array()
}

private fun createExifSegment(tiff: ByteArray): ByteArray {
    val length = Short.SIZE_BYTES + EXIF_SIGNATURE.size + tiff.size

    if (length > MAX_SEGMENT_LENGTH) {
        throw IOException("EXIF has no room for the orientation")
    }

    return ByteBuffer.allocate(MARKER_BYTES + length)
        .put(MARKER_PREFIX.toByte())
        .put(MARKER_APP1.toByte())
        .putShort(length.toShort())
        .put(EXIF_SIGNATURE)
        .put(tiff)
        .array()
}
