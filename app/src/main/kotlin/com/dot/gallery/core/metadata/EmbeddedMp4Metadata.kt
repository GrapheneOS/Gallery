package com.dot.gallery.core.metadata

import java.nio.ByteBuffer

private const val BOX_HEADER_BYTES = 8
private const val LARGE_BOX_HEADER_BYTES = 16
private const val BOX_TYPE_OFFSET = 4
private const val HANDLER_TYPE_START = 8

/** The version and flags at the start of the payload of many boxes. */
private const val FULL_BOX_HEADER_BYTES = 4
private const val SAMPLE_COUNT_OFFSET = 8
private const val SAMPLE_SIZES_START = 12
private const val COMPACT_SIZE_BITS_OFFSET = 7
private const val CHUNK_TABLE_START = 8
private const val CHUNK_RUN_BYTES = 12

private val fileType = "ftyp".toByteArray()
private val freeSpace = "free".toByteArray()

/** Boxes to look into, and where they belong. Null is the top level. */
private val containerParents = mapOf(
    "moov" to null,
    "trak" to "moov",
    "mdia" to "trak",
    "minf" to "mdia",
    "stbl" to "minf",
)
private val timestampedTypes = setOf("mvhd", "tkhd", "mdhd")
private val fragmentTypes = setOf("moof", "mvex")
private val playableHandlers = setOf("vide", "soun")

/** What players need to show the video. Boxes of any other type are blanked. */
private val playbackTypes = setOf(
    "ftyp", "mdat", "edts", "hdlr", "vmhd", "smhd", "dinf", "stsd", "stts", "ctts", "cslg",
    "stss", "stsz", "stz2", "stsc", "stco", "co64", "sdtp", "sgpd", "sbgp",
)

private class Mp4Box(
    val type: String,
    val start: Int,
    val payloadStart: Int,
    val end: Int,
)

private class Mp4Chunk(
    val offset: Long,
    val byteCount: Long,
)

/** Other data can hold the text "ftyp" by chance, so the box around it has to be valid too. */
internal fun isMp4(source: ByteArray, offset: Int): Boolean {
    if (!source.matchesAt(offset = offset + BOX_TYPE_OFFSET, expected = fileType)) {
        return false
    }

    // A file type that takes all of the remaining bytes leaves none for a video.
    val box = readBox(media = source, start = offset, limit = source.size)
    return box != null && box.end < source.size
}

/**
 * Blanks metadata of the video at [start] without moving any byte, and returns its end.
 *
 * Only picture and sound are kept. Cameras also write tracks with positions or motion sensor data.
 *
 * @throws UnsupportedMediaFormatException when there is no picture or the video is fragmented
 * @throws MalformedMediaException when the structure cannot be followed
 */
internal fun cleanEmbeddedMp4(media: ByteArray, start: Int, mode: MetadataRemovalMode): Int {
    val boxes = generateSequence(readBox(media = media, start = start, limit = media.size)) { box ->
        readBox(media = media, start = box.end, limit = media.size)
    }.toList()
    val tracks = boxes
        .filter { box -> box.type == "moov" }
        .flatMap { movie -> readChildren(media = media, box = movie) }
        .filter { box -> box.type == "trak" }
    val handlers = tracks.map { track -> readHandler(media = media, track = track) }
    if (boxes.none { box -> box.type == "moov" }) {
        throw MalformedMediaException(message = "The embedded video has no description")
    }
    if ("vide" !in handlers) {
        throw UnsupportedMediaFormatException(message = "The embedded video has no picture")
    }

    val samples = boxes.filter { box -> box.type == "mdat" }
    for ((track, handler) in tracks.zip(handlers)) {
        if (handler !in playableHandlers) {
            eraseSamples(media = media, videoStart = start, track = track, samples = samples)
            eraseBox(media = media, box = track)
        }
    }
    for (box in boxes) {
        cleanBox(media = media, box = box, parentType = null, mode = mode)
    }
    return boxes.last().end
}

private fun cleanBox(media: ByteArray, box: Mp4Box, parentType: String?, mode: MetadataRemovalMode) {
    when (box.type) {
        in containerParents if containerParents[box.type] == parentType -> {
            for (child in readChildren(media = media, box = box)) {
                cleanBox(media = media, box = child, parentType = box.type, mode = mode)
            }
        }

        in timestampedTypes -> {
            if (mode == MetadataRemovalMode.ALL) {
                eraseTimestamps(media = media, box = box)
            }
        }

        in fragmentTypes -> {
            throw UnsupportedMediaFormatException(message = "The embedded video is fragmented")
        }

        !in playbackTypes -> eraseBox(media = media, box = box)
    }
}

private fun eraseBox(media: ByteArray, box: Mp4Box) {
    freeSpace.copyInto(destination = media, destinationOffset = box.start + BOX_TYPE_OFFSET)
    media.fill(element = 0, fromIndex = box.payloadStart, toIndex = box.end)
}

/** Erases what the track stores in [samples]. Its chunk offsets count from [videoStart]. */
private fun eraseSamples(media: ByteArray, videoStart: Int, track: Mp4Box, samples: List<Mp4Box>) {
    for (chunk in readChunks(media = media, track = track)) {
        val start = videoStart + chunk.offset
        val end = start + chunk.byteCount
        val isInside = samples.any { box -> start >= box.payloadStart && end <= box.end }
        if (start > end || !isInside) {
            throw MalformedMediaException(message = "Samples are outside the embedded video")
        }
        media.fill(element = 0, fromIndex = start.toInt(), toIndex = end.toInt())
    }
}

private fun readChunks(media: ByteArray, track: Mp4Box): List<Mp4Chunk> {
    val tables = listOf("mdia", "minf", "stbl")
        .fold(initial = track) { box, type -> readChild(media = media, box = box, type = type) }
        .let { sampleTable -> readChildren(media = media, box = sampleTable) }
        .associate { box -> box.type to payloadBuffer(media = media, box = box) }
    val sizes = tables["stsz"] ?: tables["stz2"]
    val chunkRuns = tables["stsc"]
    val offsets = tables["co64"] ?: tables["stco"]
    val hasSizes = sizes != null && chunkRuns != null
    if (!hasSizes || offsets == null) {
        throw MalformedMediaException(message = "A track of the embedded video has no sample table")
    }

    return try {
        readChunks(
            sizes = sizes,
            chunkRuns = chunkRuns,
            offsets = offsets,
            hasCompactSizes = "stsz" !in tables,
            hasLongOffsets = "co64" in tables,
        )
    } catch (_: IndexOutOfBoundsException) {
        throw MalformedMediaException(message = "A sample table of the embedded video is cut off")
    }
}

/** The buffers are payloads from ISO/IEC 14496-12: `stsz` or `stz2`, `stsc`, `stco` or `co64`. */
private fun readChunks(
    sizes: ByteBuffer,
    chunkRuns: ByteBuffer,
    offsets: ByteBuffer,
    hasCompactSizes: Boolean,
    hasLongOffsets: Boolean,
): List<Mp4Chunk> {
    val commonSize = when {
        hasCompactSizes -> 0L
        else -> sizes.unsignedIntAt(offset = FULL_BOX_HEADER_BYTES)
    }
    val sizeBits = when {
        hasCompactSizes -> sizes.get(COMPACT_SIZE_BITS_OFFSET).toInt()
        else -> Int.SIZE_BITS
    }
    val sampleCount = sizes.unsignedIntAt(offset = SAMPLE_COUNT_OFFSET)
    val chunkCount = offsets.unsignedIntAt(offset = FULL_BOX_HEADER_BYTES)
    val firstChunks = readFirstChunks(chunkRuns = chunkRuns, chunkCount = chunkCount)
    val chunks = mutableListOf<Mp4Chunk>()
    var sample = 0L
    var run = 0
    for (index in 0 until chunkCount) {
        while (run + 1 < firstChunks.size && firstChunks[run + 1] <= index + 1) {
            run++
        }
        val samplesInChunk = chunkRuns.unsignedIntAt(offset = CHUNK_TABLE_START + run * CHUNK_RUN_BYTES + 4)
        val chunkEnd = minOf(sample + samplesInChunk, sampleCount)
        val byteCount = when (commonSize) {
            0L -> (sample until chunkEnd).sumOf { sizes.sampleSizeAt(index = it.toInt(), bits = sizeBits) }
            else -> (chunkEnd - sample) * commonSize
        }
        val offset = when {
            hasLongOffsets -> offsets.getLong(CHUNK_TABLE_START + index.toInt() * 8)
            else -> offsets.unsignedIntAt(offset = CHUNK_TABLE_START + index.toInt() * 4)
        }
        chunks += Mp4Chunk(offset = offset, byteCount = byteCount)
        sample = chunkEnd
    }
    if (sample != sampleCount) {
        throw MalformedMediaException(message = "Some samples of the embedded video are not located")
    }
    return chunks
}

/**
 * The number of the first chunk in each run of `stsc`. Every chunk has to belong to a run, or samples
 * would be erased in the wrong place and the private ones would stay.
 */
private fun readFirstChunks(chunkRuns: ByteBuffer, chunkCount: Long): List<Long> {
    val runCount = chunkRuns.unsignedIntAt(offset = FULL_BOX_HEADER_BYTES)
    val firstChunks = (0 until runCount).map { run ->
        chunkRuns.unsignedIntAt(offset = CHUNK_TABLE_START + run.toInt() * CHUNK_RUN_BYTES)
    }
    val startsAtFirstChunk = chunkCount == 0L || firstChunks.firstOrNull() == 1L
    val isOrdered = firstChunks.zipWithNext().all { (current, next) -> current < next }
    if (!startsAtFirstChunk || !isOrdered) {
        throw MalformedMediaException(message = "Chunks of the embedded video are not in order")
    }
    return firstChunks
}

private fun ByteBuffer.sampleSizeAt(index: Int, bits: Int): Long {
    return when (bits) {
        4 -> {
            val pair = get(SAMPLE_SIZES_START + index / 2).toInt()
            val size = when (index % 2) {
                0 -> pair shr 4
                else -> pair
            }
            (size and 0xF).toLong()
        }

        8 -> get(SAMPLE_SIZES_START + index).toLong() and 0xFF
        16 -> getShort(SAMPLE_SIZES_START + index * 2).toLong() and 0xFFFF
        32 -> unsignedIntAt(offset = SAMPLE_SIZES_START + index * 4)
        else -> throw MalformedMediaException(message = "Sample sizes of $bits bits do not exist")
    }
}

/** Null when the track does not say what it holds. */
private fun readHandler(media: ByteArray, track: Mp4Box): String? {
    return readChildren(media = media, box = track)
        .filter { box -> box.type == "mdia" }
        .flatMap { box -> readChildren(media = media, box = box) }
        .firstOrNull { box -> box.type == "hdlr" && box.end - box.payloadStart >= HANDLER_TYPE_START + 4 }
        ?.let { box -> String(media, box.payloadStart + HANDLER_TYPE_START, 4, Charsets.ISO_8859_1) }
}

private fun readChild(media: ByteArray, box: Mp4Box, type: String): Mp4Box {
    return readChildren(media = media, box = box).firstOrNull { child -> child.type == type }
        ?: throw MalformedMediaException(message = "A track of the embedded video has no $type box")
}

private fun readChildren(media: ByteArray, box: Mp4Box): List<Mp4Box> {
    val children = mutableListOf<Mp4Box>()
    var position = box.payloadStart
    while (position < box.end) {
        val child = readBox(media = media, start = position, limit = box.end)
            ?: throw MalformedMediaException(message = "Damaged video box at $position")
        children += child
        position = child.end
    }
    return children
}

private fun payloadBuffer(media: ByteArray, box: Mp4Box): ByteBuffer {
    return ByteBuffer.wrap(media, box.payloadStart, box.end - box.payloadStart).slice()
}

private fun ByteBuffer.unsignedIntAt(offset: Int): Long {
    return getInt(offset).toLong() and 0xFFFFFFFFL
}

private fun eraseTimestamps(media: ByteArray, box: Mp4Box) {
    val timestampsStart = box.payloadStart + FULL_BOX_HEADER_BYTES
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
    val isTypeReadable = (start + BOX_TYPE_OFFSET until start + BOX_HEADER_BYTES).all { index ->
        // QuickTime names start with a copyright sign, a single byte in its encoding.
        media[index] in 0x20..0x7E || media[index] == 0xA9.toByte()
    }
    return when {
        !isTypeReadable || boxBytes !in headerBytes..limit - start -> null

        else -> {
            Mp4Box(
                type = String(media, start + BOX_TYPE_OFFSET, 4, Charsets.ISO_8859_1),
                start = start,
                payloadStart = start + headerBytes,
                end = start + boxBytes.toInt(),
            )
        }
    }
}
