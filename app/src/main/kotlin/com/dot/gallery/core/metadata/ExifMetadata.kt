package com.dot.gallery.core.metadata

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HEADER_BYTES = 8
private const val ENTRY_BYTES = 12
private const val ORIENTATION_EXIF_BYTES = 26
private const val TIFF_MAGIC: Short = 42

private const val TAG_ORIENTATION = 0x0112
private const val TAG_SUB_DIRECTORIES = 0x014A
private const val TAG_XMP = 0x02BC
private const val TAG_IPTC = 0x83BB
private const val TAG_PHOTOSHOP = 0x8649
private const val TAG_EXIF_DIRECTORY = 0x8769
private const val TAG_GPS_DIRECTORY = 0x8825
private const val TAG_MAKER_NOTE = 0x927C
private const val TAG_INTEROPERABILITY_DIRECTORY = 0xA005

private const val TYPE_SHORT = 3
private const val NORMAL_ORIENTATION = 1
private const val LAST_ORIENTATION = 8

/** Byte size of each TIFF field type, indexed by the type number. */
private val typeSizes = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)

/** Maker notes and nested metadata blocks can repeat the place in a form that is not parsed here. */
private val opaqueTags = setOf(
    TAG_SUB_DIRECTORIES,
    TAG_XMP,
    TAG_IPTC,
    TAG_PHOTOSHOP,
    TAG_MAKER_NOTE,
)

/** Filters a TIFF block. The result is never longer than [tiff], and null when nothing is left. */
internal fun filterExif(tiff: ByteArray, mode: MetadataRemovalMode): ByteArray? {
    val withoutLocation = when (mode) {
        MetadataRemovalMode.ALL -> null
        MetadataRemovalMode.LOCATION -> removeExifLocation(tiff = tiff)
    }

    return withoutLocation ?: readOrientation(tiff = tiff)?.let { orientation ->
        createOrientationExif(orientation = orientation)
    }
}

private fun createOrientationExif(orientation: Int): ByteArray {
    return ByteBuffer.allocate(ORIENTATION_EXIF_BYTES)
        .put("MM".toByteArray())
        .putShort(TIFF_MAGIC)
        .putInt(HEADER_BYTES)
        .putShort(1)
        .putShort(TAG_ORIENTATION.toShort())
        .putShort(TYPE_SHORT.toShort())
        .putInt(1)
        .putShort(orientation.toShort())
        .array()
}

private fun readOrientation(tiff: ByteArray): Int? {
    val buffer = tiffBuffer(tiff = tiff) ?: return null
    val entries = directoryEntries(buffer = buffer, offset = buffer.getInt(4)) ?: return null
    val orientationEntry = entries.firstOrNull { entry ->
        buffer.unsignedShortAt(offset = entry) == TAG_ORIENTATION &&
                buffer.unsignedShortAt(offset = entry + 2) == TYPE_SHORT
    }

    return orientationEntry
        ?.let { entry -> buffer.unsignedShortAt(offset = entry + 8) }
        ?.takeIf { orientation -> orientation in NORMAL_ORIENTATION + 1..LAST_ORIENTATION }
}

/** Edits a copy in place, so offsets inside the block stay valid. Null when it is unreadable. */
private fun removeExifLocation(tiff: ByteArray): ByteArray? {
    val filtered = tiff.copyOf()
    val buffer = tiffBuffer(tiff = filtered) ?: return null
    val visitedDirectories = mutableSetOf<Int>()
    val isReadable = filterDirectory(
        buffer = buffer,
        offset = buffer.getInt(4),
        visitedDirectories = visitedDirectories,
        followsNextDirectory = true,
    )

    return filtered.takeIf { isReadable }
}

private fun filterDirectory(
    buffer: ByteBuffer,
    offset: Int,
    visitedDirectories: MutableSet<Int>,
    followsNextDirectory: Boolean,
): Boolean {
    val entries = directoryEntries(buffer = buffer, offset = offset)
    if (entries == null || !visitedDirectories.add(offset)) {
        return false
    }

    val nextDirectoryPosition = offset + 2 + entries.count() * ENTRY_BYTES
    val nextDirectory = when {
        !followsNextDirectory || nextDirectoryPosition > buffer.limit() - 4 -> 0
        else -> buffer.getInt(nextDirectoryPosition)
    }
    var retainedEnd = offset + 2
    for (entry in entries) {
        val isRetained = filterEntry(
            buffer = buffer,
            entry = entry,
            visitedDirectories = visitedDirectories,
        )
        if (isRetained) {
            buffer.array().copyInto(
                destination = buffer.array(),
                destinationOffset = retainedEnd,
                startIndex = entry,
                endIndex = entry + ENTRY_BYTES,
            )
            retainedEnd += ENTRY_BYTES
        }
    }

    buffer.putShort(offset, ((retainedEnd - offset - 2) / ENTRY_BYTES).toShort())
    buffer.erase(start = retainedEnd, byteCount = (nextDirectoryPosition - retainedEnd).toLong())
    if (nextDirectory != 0) {
        val isNextReadable = filterDirectory(
            buffer = buffer,
            offset = nextDirectory,
            visitedDirectories = visitedDirectories,
            followsNextDirectory = true,
        )
        buffer.putInt(retainedEnd, nextDirectory.takeIf { isNextReadable } ?: 0)
    }
    return true
}

private fun filterEntry(
    buffer: ByteBuffer,
    entry: Int,
    visitedDirectories: MutableSet<Int>,
): Boolean {
    return when (buffer.unsignedShortAt(offset = entry)) {
        TAG_GPS_DIRECTORY -> {
            eraseDirectory(buffer = buffer, offset = buffer.getInt(entry + 8))
            false
        }

        TAG_EXIF_DIRECTORY, TAG_INTEROPERABILITY_DIRECTORY -> filterDirectory(
            buffer = buffer,
            offset = buffer.getInt(entry + 8),
            visitedDirectories = visitedDirectories,
            followsNextDirectory = false,
        )

        in opaqueTags -> {
            eraseValue(buffer = buffer, entry = entry)
            false
        }

        else -> true
    }
}

private fun eraseDirectory(buffer: ByteBuffer, offset: Int) {
    val entries = directoryEntries(buffer = buffer, offset = offset) ?: return
    for (entry in entries) {
        eraseValue(buffer = buffer, entry = entry)
    }
    buffer.erase(start = offset, byteCount = 2L + entries.count() * ENTRY_BYTES)
}

private fun eraseValue(buffer: ByteBuffer, entry: Int) {
    val typeSize = typeSizes.getOrElse(buffer.unsignedShortAt(offset = entry + 2)) { 0 }
    val valueCount = buffer.getInt(entry + 4).toLong() and 0xFFFFFFFFL
    val valueBytes = typeSize * valueCount
    if (valueBytes > 4) {
        buffer.erase(start = buffer.getInt(entry + 8), byteCount = valueBytes)
    }
}

private fun tiffBuffer(tiff: ByteArray): ByteBuffer? {
    if (tiff.size < HEADER_BYTES) {
        return null
    }

    val buffer = ByteBuffer.wrap(tiff)
    val byteOrder = when (String(tiff, 0, 2, Charsets.US_ASCII)) {
        "II" -> ByteOrder.LITTLE_ENDIAN
        "MM" -> ByteOrder.BIG_ENDIAN
        else -> null
    }
    return byteOrder
        ?.let { order -> buffer.order(order) }
        ?.takeIf { it.getShort(2) == TIFF_MAGIC }
}

/** Positions of the directory's entries, or null when the directory leaves the block. */
private fun directoryEntries(buffer: ByteBuffer, offset: Int): IntProgression? {
    if (offset < HEADER_BYTES || offset > buffer.limit() - 2) {
        return null
    }

    val firstEntry = offset + 2
    val entriesEnd = firstEntry + buffer.unsignedShortAt(offset = offset) * ENTRY_BYTES
    return when {
        entriesEnd > buffer.limit() -> null
        else -> firstEntry until entriesEnd step ENTRY_BYTES
    }
}

private fun ByteBuffer.unsignedShortAt(offset: Int): Int {
    return getShort(offset).toInt() and 0xFFFF
}

private fun ByteBuffer.erase(start: Int, byteCount: Long) {
    if (start < HEADER_BYTES || start >= limit()) {
        return
    }

    val end = minOf(start + byteCount, limit().toLong()).toInt()
    array().fill(element = 0, fromIndex = start, toIndex = end)
}
