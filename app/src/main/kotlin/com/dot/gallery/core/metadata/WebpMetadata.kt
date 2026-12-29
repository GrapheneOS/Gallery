package com.dot.gallery.core.metadata

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val FILE_HEADER_BYTES = 12
private const val CHUNK_HEADER_BYTES = 8
private const val FEATURES_BYTES = 10
private const val FEATURE_FLAGS_OFFSET = FILE_HEADER_BYTES + CHUNK_HEADER_BYTES
private const val EXIF_FLAG = 0x08
private const val XMP_FLAG = 0x04

private val riffHeader = "RIFF".toByteArray()
private val webpHeader = "WEBP".toByteArray()
private val extendedFormatHeader = "VP8X".toByteArray()
private val exifPrefix = "Exif\u0000\u0000".toByteArray()
private val pictureChunks = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP")

internal fun isWebp(source: ByteArray): Boolean {
    return source.matchesAt(offset = 0, expected = riffHeader) &&
            source.matchesAt(offset = 8, expected = webpHeader)
}

internal fun removeWebpMetadata(source: ByteArray, mode: MetadataRemovalMode): ByteArray {
    val input = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN)
    val contentEnd = (input.getInt(4).toLong() and 0xFFFFFFFFL) + CHUNK_HEADER_BYTES
    if (contentEnd !in FILE_HEADER_BYTES..source.size) {
        throw MalformedMediaException(message = "WebP has a wrong length")
    }

    val output = ByteArrayOutputStream(source.size)
    output.write(source, 0, FILE_HEADER_BYTES)
    var featureFlags = 0
    var position = FILE_HEADER_BYTES
    while (position < contentEnd) {
        val dataStart = position + CHUNK_HEADER_BYTES
        val dataBytes = when {
            dataStart > contentEnd -> -1
            else -> input.getInt(position + 4)
        }
        if (dataBytes < 0 || dataBytes > contentEnd - dataStart) {
            throw MalformedMediaException(message = "WebP chunk has a wrong length at $position")
        }

        val type = String(source, position, 4, Charsets.ISO_8859_1)
        if (type == "VP8X" && dataBytes != FEATURES_BYTES) {
            throw MalformedMediaException(message = "WebP features have a wrong length at $position")
        }

        val data = source.copyOfRange(fromIndex = dataStart, toIndex = dataStart + dataBytes)
        val filtered = when (type) {
            in pictureChunks -> data
            "EXIF" -> filterExif(tiff = data.withoutExifPrefix(), mode = mode)
            "XMP " -> filterXmp(packet = data, mode = mode)
            else -> null
        }
        if (filtered != null) {
            output.writeChunk(type = type, data = filtered)
            featureFlags = featureFlags or when (type) {
                "EXIF" -> EXIF_FLAG
                "XMP " -> XMP_FLAG
                else -> 0
            }
        }
        position = dataStart + dataBytes + dataBytes % 2
    }

    val result = output.toByteArray()
    ByteBuffer.wrap(result)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putInt(4, result.size - CHUNK_HEADER_BYTES)
    if (result.matchesAt(offset = FILE_HEADER_BYTES, expected = extendedFormatHeader)) {
        val pictureFlags = result.unsignedByteAt(offset = FEATURE_FLAGS_OFFSET) and
                (EXIF_FLAG or XMP_FLAG).inv()
        result[FEATURE_FLAGS_OFFSET] = (pictureFlags or featureFlags).toByte()
    }
    return result
}

private fun ByteArray.withoutExifPrefix(): ByteArray {
    return when {
        matchesAt(offset = 0, expected = exifPrefix) -> copyOfRange(fromIndex = exifPrefix.size, toIndex = size)
        else -> this
    }
}

private fun ByteArrayOutputStream.writeChunk(type: String, data: ByteArray) {
    write(type.toByteArray())
    write(
        ByteBuffer.allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(data.size)
            .array(),
    )
    write(data)
    repeat(times = data.size % 2) { write(0) }
}
