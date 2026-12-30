package com.dot.gallery.core.metadata

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val RESOURCE_IPTC = 0x0404
private const val RESOURCE_EXIF = 0x0422
private const val RESOURCE_EXIF_CONTINUED = 0x0423
private const val RESOURCE_XMP = 0x0424
private const val RESOURCE_IPTC_DIGEST = 0x0425
private const val RESOURCE_HEADER_BYTES = 6

private const val DATASET_MARKER: Byte = 0x1C
private const val DATASET_HEADER_BYTES = 5
private const val APPLICATION_RECORD: Byte = 2
private const val EXTENDED_DATASET_BYTES = 0x8000

private val resourceSignature = "8BIM".toByteArray()

/** Content location code and name, city, sublocation, province, country code and country name. */
private val locationDatasets = setOf(26, 27, 90, 92, 95, 100, 101)

/**
 * Removes the place from Photoshop image resources. Returns [resources] itself when there is
 * nothing to remove, and null when the block cannot be read.
 */
internal fun filterPhotoshopLocation(resources: ByteArray): ByteArray? {
    val output = ByteArrayOutputStream(resources.size)
    var isChanged = false
    var position = 0
    while (position < resources.size && resources[position] != 0.toByte()) {
        val dataStart = resourceDataStart(resources = resources, position = position) ?: return null
        val dataBytes = ByteBuffer.wrap(resources).getInt(dataStart - 4)
        if (dataBytes < 0 || dataBytes > resources.size - dataStart) {
            return null
        }

        val dataEnd = dataStart + dataBytes
        val resourceEnd = minOf(dataEnd + dataBytes % 2, resources.size)
        val identifier = ByteBuffer.wrap(resources).getShort(position + 4).toInt() and 0xFFFF
        val data = resources.copyOfRange(fromIndex = dataStart, toIndex = dataEnd)
        val filteredData = when (identifier) {
            RESOURCE_IPTC -> filterDatasets(datasets = data)
            RESOURCE_EXIF, RESOURCE_EXIF_CONTINUED, RESOURCE_XMP, RESOURCE_IPTC_DIGEST -> null
            else -> data
        }
        // The digest only describes the IPTC block, so on its own it is no reason to rewrite.
        if (filteredData !== data && identifier != RESOURCE_IPTC_DIGEST) {
            isChanged = true
        }
        when {
            filteredData === data -> output.write(resources, position, resourceEnd - position)

            filteredData != null -> {
                output.write(resources, position, dataStart - 4 - position)
                output.write(ByteBuffer.allocate(4).putInt(filteredData.size).array())
                output.write(filteredData)
                repeat(times = filteredData.size % 2) { output.write(0) }
            }
        }
        position = resourceEnd
    }

    return when {
        resources.hasContentFrom(offset = position) -> null
        isChanged -> output.toByteArray()
        else -> resources
    }
}

private fun resourceDataStart(resources: ByteArray, position: Int): Int? {
    val nameStart = position + RESOURCE_HEADER_BYTES
    if (!resources.matchesAt(offset = position, expected = resourceSignature) || nameStart >= resources.size) {
        return null
    }

    // The name is a length byte and its characters, padded together to an even size.
    val nameBytes = resources.unsignedByteAt(offset = nameStart) + 1
    val dataStart = nameStart + nameBytes + nameBytes % 2 + 4
    return dataStart.takeIf { it <= resources.size }
}

/** Returns [datasets] itself when it names no place, and null when it cannot be read. */
private fun filterDatasets(datasets: ByteArray): ByteArray? {
    val output = ByteArrayOutputStream(datasets.size)
    var position = 0
    while (position < datasets.size && datasets[position] == DATASET_MARKER) {
        if (position > datasets.size - DATASET_HEADER_BYTES) {
            return null
        }

        val valueBytes = ByteBuffer.wrap(datasets).getShort(position + 3).toInt() and 0xFFFF
        val end = position + DATASET_HEADER_BYTES + valueBytes
        if (valueBytes >= EXTENDED_DATASET_BYTES || end > datasets.size) {
            return null
        }

        val isLocation = datasets[position + 1] == APPLICATION_RECORD &&
                datasets.unsignedByteAt(offset = position + 2) in locationDatasets
        if (!isLocation) {
            output.write(datasets, position, end - position)
        }
        position = end
    }

    return when {
        datasets.hasContentFrom(offset = position) -> null
        output.size() == position -> datasets
        else -> output.toByteArray()
    }
}

private fun ByteArray.hasContentFrom(offset: Int): Boolean {
    return (offset until size).any { index -> this[index] != 0.toByte() }
}
