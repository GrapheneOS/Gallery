package com.dot.gallery.core.metadata

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

private const val LENGTH_AND_TYPE_BYTES = 8
private const val CHECKSUM_BYTES = 4
private const val MAX_KEYWORD_BYTES = 79
private const val XMP_KEYWORD = "XML:com.adobe.xmp"
private const val GAIN_MAP_IMAGE = "gdAT"

private val pngSignature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
private val keptChunks = setOf(
    "IHDR", "PLTE", "IDAT", "IEND",
    "tRNS", "cHRM", "gAMA", "iCCP", "sRGB", "sBIT", "cICP", "mDCV", "cLLI", "bKGD", "pHYs", "hIST",
    "sPLT", "acTL", "fcTL", "fdAT", "gmAP",
)

/** The bytes between the keyword and the text of an uncompressed iTXt chunk without a language. */
private val plainTextFields = ByteArray(5)

private class PngChunk(
    val type: String,
    val end: Int,
)

internal fun isPng(source: ByteArray): Boolean {
    return source.matchesAt(offset = 0, expected = pngSignature)
}

internal fun removePngMetadata(source: ByteArray, mode: MetadataRemovalMode): ByteArray {
    return rewritePng(source = source, mode = mode, isGainMap = false)
}

private fun rewritePng(source: ByteArray, mode: MetadataRemovalMode, isGainMap: Boolean): ByteArray {
    val output = ByteArrayOutputStream(source.size)
    output.write(pngSignature)
    var position = pngSignature.size
    do {
        val chunk = readChunk(source = source, start = position)
        when {
            chunk.type in keptChunks -> {
                output.write(source, position, chunk.end - position)
            }

            else -> {
                val data = source.copyOfRange(
                    fromIndex = position + LENGTH_AND_TYPE_BYTES,
                    toIndex = chunk.end - CHECKSUM_BYTES,
                )
                val filtered = when {
                    chunk.type == GAIN_MAP_IMAGE && !isGainMap -> filterGainMap(image = data, mode = mode)
                    else -> filterMetadataChunk(type = chunk.type, data = data, mode = mode)
                }
                if (filtered != null) {
                    output.writeChunk(type = chunk.type, data = filtered)
                }
            }
        }
        position = chunk.end
    } while (chunk.type != "IEND")

    // Bytes after the last chunk are not shown: usually they remain from a larger, cropped picture.
    return output.toByteArray()
}

private fun readChunk(source: ByteArray, start: Int): PngChunk {
    val dataStart = start + LENGTH_AND_TYPE_BYTES
    if (dataStart > source.size) {
        throw MalformedMediaException(message = "PNG ends without its last chunk")
    }

    val dataBytes = ByteBuffer.wrap(source).getInt(start)
    if (dataBytes < 0 || dataBytes > source.size - dataStart - CHECKSUM_BYTES) {
        throw MalformedMediaException(message = "PNG chunk has a wrong length at $start")
    }

    return PngChunk(
        type = String(source, start + 4, 4, Charsets.ISO_8859_1),
        end = dataStart + dataBytes + CHECKSUM_BYTES,
    )
}

/** The HDR gain map is a whole PNG file, which can have its own metadata but no other gain map. */
private fun filterGainMap(image: ByteArray, mode: MetadataRemovalMode): ByteArray {
    if (!isPng(source = image)) {
        throw MalformedMediaException(message = "The HDR gain map is not a PNG image")
    }

    return rewritePng(source = image, mode = mode, isGainMap = true)
}

private fun filterMetadataChunk(
    type: String,
    data: ByteArray,
    mode: MetadataRemovalMode,
): ByteArray? {
    return when {
        type == "eXIf" -> filterExif(tiff = data, mode = mode)
        mode == MetadataRemovalMode.ALL -> null
        else -> filterDescriptiveChunk(type = type, data = data)
    }
}

private fun filterDescriptiveChunk(type: String, data: ByteArray): ByteArray? {
    val keywordBytes = data.indexOf(0)
    if (type == "tIME" || keywordBytes !in 1..MAX_KEYWORD_BYTES) {
        return data.takeIf { type == "tIME" }
    }

    val keyword = String(data, 0, keywordBytes, Charsets.ISO_8859_1)
    return when {
        type !in setOf("tEXt", "zTXt", "iTXt") -> null
        keyword == XMP_KEYWORD -> filterXmpText(data = data)
        keyword.startsWith("Raw profile type") || isLocationName(name = keyword) -> null
        else -> data
    }
}

private fun filterXmpText(data: ByteArray): ByteArray? {
    val header = XMP_KEYWORD.toByteArray() + plainTextFields
    // Compressed XMP is rare enough to be dropped rather than unpacked.
    if (!data.matchesAt(offset = 0, expected = header)) {
        return null
    }

    val packet = data.copyOfRange(fromIndex = header.size, toIndex = data.size)
    return filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION)
        ?.let { filtered -> header + filtered }
}

private fun ByteArrayOutputStream.writeChunk(type: String, data: ByteArray) {
    val typeAndData = type.toByteArray() + data
    val checksum = CRC32().apply { update(typeAndData) }
    write(ByteBuffer.allocate(4).putInt(data.size).array())
    write(typeAndData)
    write(ByteBuffer.allocate(4).putInt(checksum.value.toInt()).array())
}
