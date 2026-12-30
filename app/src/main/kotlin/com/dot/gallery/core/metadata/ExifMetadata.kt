package com.dot.gallery.core.metadata

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HEADER_BYTES = 8
private const val ENTRY_BYTES = 12
private const val ORIENTATION_EXIF_BYTES = 26
private const val TIFF_MAGIC: Short = 42

private const val TAG_ORIENTATION = 0x0112
private const val TAG_THUMBNAIL_START = 0x0201
private const val TAG_THUMBNAIL_BYTES = 0x0202
private const val TAG_EXIF_DIRECTORY = 0x8769
private const val TAG_INTEROPERABILITY_DIRECTORY = 0xA005

private const val TYPE_SHORT = 3
private const val TYPE_UTF_8 = 129
private const val NORMAL_ORIENTATION = 1
private const val LAST_ORIENTATION = 8

/** Far more than cameras write. A damaged file can chain enough to overflow the stack. */
private const val MAX_DIRECTORIES = 32

/** Byte size of each TIFF field type, indexed by the type number. */
private val typeSizes = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)

/**
 * Documented tags of TIFF 6.0 and Exif 3.0 that describe the camera, the picture and its author.
 * Maker notes, nested metadata blocks and vendor tags are left out, as they can repeat the place.
 */
private val retainedTags = listOf(
    0x00FE..0x0110,
    0x0112..0x0116,
    0x0118..0x0142,
    0x0211..0x0214,
    0x4746..0x4746,
    0x4749..0x4749,
    0x8298..0x8298,
    0x829A..0x829A,
    0x829D..0x829D,
    0x8773..0x8773,
    0x8822..0x8822,
    0x8824..0x8824,
    0x8827..0x8828,
    0x882A..0x882B,
    0x8830..0x8835,
    0x9000..0x9000,
    0x9003..0x9004,
    0x9010..0x9012,
    0x9101..0x9102,
    0x9201..0x920A,
    0x9214..0x9214,
    0x9286..0x9286,
    0x9290..0x9292,
    0x9400..0x9405,
    0x9C9B..0x9C9F,
    0xA000..0xA004,
    0xA20B..0xA217,
    0xA300..0xA302,
    0xA401..0xA40C,
    0xA420..0xA420,
    0xA430..0xA43C,
    0xA460..0xA462,
    0xA500..0xA500,
)
private val retainedInteroperabilityTags = listOf(0x0001..0x0002, 0x1000..0x1002)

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

/**
 * Copies what is known to be safe into a zeroed block of the same length, so offsets stay valid and
 * nothing else gets through, readable or not. Null when the block is unreadable.
 */
private fun removeExifLocation(tiff: ByteArray): ByteArray? {
    val source = tiffBuffer(tiff = tiff) ?: return null
    val output = ByteBuffer.allocate(tiff.size).order(source.order())
    source.copyTo(output = output, start = 0, byteCount = HEADER_BYTES)
    val isReadable = copyDirectory(
        source = source,
        output = output,
        offset = source.getInt(4),
        tags = retainedTags,
        hasNextDirectory = true,
        visitedDirectories = mutableSetOf(),
    )

    return output.array().takeIf { isReadable }
}

private fun copyDirectory(
    source: ByteBuffer,
    output: ByteBuffer,
    offset: Int,
    tags: List<IntRange>,
    hasNextDirectory: Boolean,
    visitedDirectories: MutableSet<Int>,
): Boolean {
    val entries = directoryEntries(buffer = source, offset = offset)
    val canFollow = visitedDirectories.size < MAX_DIRECTORIES && visitedDirectories.add(offset)
    if (entries == null || !canFollow) {
        return false
    }

    val hasThumbnail = copyThumbnail(source = source, output = output, entries = entries)
    var retainedEnd = offset + 2
    for (entry in entries) {
        val tag = source.unsignedShortAt(offset = entry)
        val isRetained = when (tag) {
            TAG_EXIF_DIRECTORY, TAG_INTEROPERABILITY_DIRECTORY -> {
                copyDirectory(
                    source = source,
                    output = output,
                    offset = source.getInt(entry + 8),
                    tags = when (tag) {
                        TAG_EXIF_DIRECTORY -> retainedTags
                        else -> retainedInteroperabilityTags
                    },
                    hasNextDirectory = false,
                    visitedDirectories = visitedDirectories,
                )
            }

            TAG_THUMBNAIL_START, TAG_THUMBNAIL_BYTES -> hasThumbnail

            else -> {
                tags.any { range -> tag in range } &&
                        copyValue(source = source, output = output, entry = entry)
            }
        }
        if (isRetained) {
            source.array().copyInto(
                destination = output.array(),
                destinationOffset = retainedEnd,
                startIndex = entry,
                endIndex = entry + ENTRY_BYTES,
            )
            retainedEnd += ENTRY_BYTES
        }
    }

    output.putShort(offset, ((retainedEnd - offset - 2) / ENTRY_BYTES).toShort())
    val nextDirectoryPosition = offset + 2 + entries.count() * ENTRY_BYTES
    if (hasNextDirectory && nextDirectoryPosition <= source.limit() - 4) {
        val nextDirectory = source.getInt(nextDirectoryPosition)
        val isNextReadable = copyDirectory(
            source = source,
            output = output,
            offset = nextDirectory,
            tags = tags,
            hasNextDirectory = true,
            visitedDirectories = visitedDirectories,
        )
        // Some files have a value here instead, and it is already copied.
        if (isNextReadable) {
            output.putInt(retainedEnd, nextDirectory)
        }
    }
    return true
}

/** Returns false when the value cannot be located. */
private fun copyValue(source: ByteBuffer, output: ByteBuffer, entry: Int): Boolean {
    val typeSize = when (val type = source.unsignedShortAt(offset = entry + 2)) {
        TYPE_UTF_8 -> 1
        else -> typeSizes.getOrElse(type) { 0 }
    }
    val valueBytes = typeSize * (source.getInt(entry + 4).toLong() and 0xFFFFFFFFL)
    return when {
        typeSize == 0 -> false
        valueBytes <= 4 -> true
        valueBytes > source.limit() -> false

        else -> {
            source.copyTo(
                output = output,
                start = source.getInt(entry + 8),
                byteCount = valueBytes.toInt(),
            )
        }
    }
}

/** The thumbnail is a whole JPEG file that can have its own metadata, which nothing displays. */
private fun copyThumbnail(source: ByteBuffer, output: ByteBuffer, entries: IntProgression): Boolean {
    val start = readNumber(buffer = source, entries = entries, tag = TAG_THUMBNAIL_START)
    val byteCount = readNumber(buffer = source, entries = entries, tag = TAG_THUMBNAIL_BYTES)
    if (start == null || byteCount == null) {
        return false
    }
    if (!source.hasRange(start = start, byteCount = byteCount)) {
        return false
    }

    val thumbnail = cleanEmbeddedImage(
        image = source.array().copyOfRange(fromIndex = start, toIndex = start + byteCount),
    )
    thumbnail?.copyInto(destination = output.array(), destinationOffset = start)
    return thumbnail != null
}

private fun readNumber(buffer: ByteBuffer, entries: IntProgression, tag: Int): Int? {
    return entries
        .firstOrNull { entry -> buffer.unsignedShortAt(offset = entry) == tag }
        ?.let { entry ->
            when (buffer.unsignedShortAt(offset = entry + 2)) {
                TYPE_SHORT -> buffer.unsignedShortAt(offset = entry + 8)
                else -> buffer.getInt(entry + 8)
            }
        }
}

/** Null when [tiff] does not start with a TIFF header. */
internal fun tiffBuffer(tiff: ByteArray): ByteBuffer? {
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

private fun ByteBuffer.hasRange(start: Int, byteCount: Int): Boolean {
    val isNegative = start < 0 || byteCount < 0
    return !isNegative && start <= limit() - byteCount
}

private fun ByteBuffer.copyTo(output: ByteBuffer, start: Int, byteCount: Int): Boolean {
    val isInside = hasRange(start = start, byteCount = byteCount)
    if (isInside) {
        array().copyInto(
            destination = output.array(),
            destinationOffset = start,
            startIndex = start,
            endIndex = start + byteCount,
        )
    }
    return isInside
}
