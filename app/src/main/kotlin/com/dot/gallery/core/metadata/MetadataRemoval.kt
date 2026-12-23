package com.dot.gallery.core.metadata

import java.io.IOException
import java.util.Arrays

enum class MetadataRemovalMode {
    ALL,
    LOCATION,
}

/** The file is not a JPEG, PNG or WebP image, or it holds a video that cannot be cleaned. */
internal class UnsupportedMediaFormatException(message: String) : IOException(message)

/** The file does not follow its format closely enough to be rewritten safely. */
internal class MalformedMediaException(message: String) : IOException(message)

/**
 * Returns a copy of [source] without metadata and without re-encoding the picture.
 *
 * Orientation, colour data and the properties that make motion photos, HDR gain maps and panoramas
 * work are kept in both modes. Vendor blocks are dropped in both modes too: their content is
 * undocumented, so nothing can be promised about it.
 *
 * @throws UnsupportedMediaFormatException when the format cannot be cleaned
 * @throws MalformedMediaException when the file is damaged
 */
internal fun removeMetadata(source: ByteArray, mode: MetadataRemovalMode): ByteArray {
    return when {
        isJpeg(source = source, offset = 0) -> removeJpegMetadata(source = source, mode = mode)
        isPng(source = source) -> removePngMetadata(source = source, mode = mode)
        isWebp(source = source) -> removeWebpMetadata(source = source, mode = mode)
        else -> throw UnsupportedMediaFormatException(message = "Not a JPEG, PNG or WebP image")
    }
}

internal fun ByteArray.matchesAt(offset: Int, expected: ByteArray): Boolean {
    return when {
        offset < 0 || offset > size - expected.size -> false
        // Large blocks are searched byte by byte, and nearly all of them end here.
        this[offset] != expected[0] -> false
        else -> Arrays.equals(this, offset, offset + expected.size, expected, 0, expected.size)
    }
}

internal fun ByteArray.unsignedByteAt(offset: Int): Int {
    return this[offset].toInt() and 0xFF
}
