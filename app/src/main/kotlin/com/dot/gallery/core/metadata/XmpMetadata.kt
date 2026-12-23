package com.dot.gallery.core.metadata

import com.adobe.internal.xmp.XMPException
import com.adobe.internal.xmp.XMPMeta
import com.adobe.internal.xmp.XMPMetaFactory
import com.adobe.internal.xmp.options.SerializeOptions
import com.adobe.internal.xmp.properties.XMPPropertyInfo
import java.io.IOException
import java.util.Base64

private const val CAMERA_NAMESPACE = "http://ns.google.com/photos/1.0/camera/"
private const val CONTAINER_NAMESPACE = "http://ns.google.com/photos/1.0/container/"
private const val CONTAINER_ITEM_NAMESPACE = "http://ns.google.com/photos/1.0/container/item/"
private const val PANORAMA_NAMESPACE = "http://ns.google.com/photos/1.0/panorama/"
private const val GAIN_MAP_NAMESPACE = "http://ns.adobe.com/hdr-gain-map/1.0/"
private const val APPLE_GAIN_MAP_NAMESPACE = "http://ns.apple.com/HDRGainMap/1.0/"
private const val APPLE_PIXEL_DATA_NAMESPACE = "http://ns.apple.com/pixeldatainfo/1.0/"

/** Longer than any identifier or checksum, and shorter than any image. */
private const val MIN_EMBEDDED_DATA_CHARS = 256

/** Base64 in either alphabet, without the breaks between its lines. Words are shorter than this. */
private val embeddedDataLine = Regex(pattern = "[A-Za-z0-9+/=_-]{32,}")
private val embeddedDataText = Regex(pattern = "[A-Za-z0-9+/=_\\s-]+")
private val whitespace = Regex(pattern = "\\s+")

/** Image decoders look some of these properties up by prefix rather than by namespace. */
private val expectedPrefixes = mapOf(
    CAMERA_NAMESPACE to "GCamera",
    CONTAINER_NAMESPACE to "Container",
    CONTAINER_ITEM_NAMESPACE to "Item",
    PANORAMA_NAMESPACE to "GPano",
    GAIN_MAP_NAMESPACE to "hdrgm",
    APPLE_GAIN_MAP_NAMESPACE to "HDRGainMap",
    APPLE_PIXEL_DATA_NAMESPACE to "apdi",
)

/** Removing these would change how the picture is shown, not only what it says about its author. */
private val functionalProperties = Regex(
    pattern = "GCamera:(MotionPhoto|MicroVideo)(Version|Offset|PresentationTimestampUs)?" +
            "|GPano:(ProjectionType|UsePanoramaViewer|CroppedArea\\w+|FullPano\\w+)" +
            "|Container:Directory" +
            "|(hdrgm|HDRGainMap|apdi):\\w+",
)

private val locationName = Regex(
    pattern = ".*(gps|latitude|longitude|altitude|location|country).*" +
            "|city|state|province\\w*|lat|long|coverage",
    option = RegexOption.IGNORE_CASE,
)

/**
 * Filters an XMP packet. Returns [packet] itself when there is nothing to remove, and null when
 * nothing is left or the packet cannot be read.
 */
internal fun filterXmp(packet: ByteArray, mode: MetadataRemovalMode): ByteArray? {
    return try {
        parseXmp(packet = packet)?.let { metadata ->
            filterXmp(packet = packet, metadata = metadata, mode = mode)
        }
    } catch (_: XMPException) {
        null
    }
}

internal fun isLocationName(name: String): Boolean {
    return locationName.matches(name)
}

private fun filterXmp(packet: ByteArray, metadata: XMPMeta, mode: MetadataRemovalMode): ByteArray? {
    val removableNames = removablePropertyNames(metadata = metadata, mode = mode)
    val namesDocument = mode == MetadataRemovalMode.ALL && !metadata.objectName.isNullOrEmpty()
    for (name in removableNames) {
        val namespace = XMPMetaFactory.getSchemaRegistry().getNamespaceURI(name.substringBefore(':'))
        metadata.deleteProperty(namespace, name)
    }
    if (namesDocument) {
        metadata.objectName = ""
    }

    return when {
        !metadata.iterator().hasNext() -> null
        removableNames.isEmpty() && !namesDocument -> packet
        else -> {
            XMPMetaFactory.serializeToBuffer(
                metadata,
                SerializeOptions()
                    .setUseCompactFormat(true)
                    .setOmitPacketWrapper(true)
                    .setIndent(""),
            )
        }
    }
}

private fun parseXmp(packet: ByteArray): XMPMeta? {
    registerExpectedPrefixes()
    // The same characters read in one-byte or two-byte encodings once the zero bytes are gone.
    val markup = String(packet, Charsets.ISO_8859_1).replace(oldValue = "\u0000", newValue = "")
    val isTwoByteEncoded = packet.size > 1 && (packet[0] == 0.toByte() || packet[1] == 0.toByte())

    return when {
        "<!DOCTYPE" in markup || "<!ENTITY" in markup -> null
        isTwoByteEncoded -> XMPMetaFactory.parseFromBuffer(packet)
        else -> {
            val contentEnd = packet.indexOfLast { byte -> byte != 0.toByte() } + 1
            XMPMetaFactory.parseFromBuffer(packet.copyOf(newSize = contentEnd))
        }
    }
}

/** The registry is shared by the whole process, and earlier files may have claimed the prefixes. */
private fun registerExpectedPrefixes() {
    val registry = XMPMetaFactory.getSchemaRegistry()
    for ((namespace, prefix) in expectedPrefixes) {
        if (registry.getNamespaceURI(prefix) != namespace) {
            registry.deleteNamespace(registry.getNamespaceURI(prefix).orEmpty())
            registry.deleteNamespace(namespace)
            registry.registerNamespace(namespace, prefix)
        }
    }
}

private fun removablePropertyNames(metadata: XMPMeta, mode: MetadataRemovalMode): Set<String> {
    val names = mutableSetOf<String>()
    for (node in metadata.iterator()) {
        val property = node as XMPPropertyInfo
        val path = property.path.orEmpty()
        val topLevelName = path.substringBefore('/').substringBefore('[')
        val isRemovable = when (mode) {
            MetadataRemovalMode.ALL -> !functionalProperties.matches(topLevelName)
            MetadataRemovalMode.LOCATION -> {
                val leafName = path.substringAfterLast('/').substringBefore('[').substringAfter(':')
                isLocationName(name = leafName) || canEmbeddedDataHoldPlace(value = property.value.orEmpty())
            }
        }
        if (path.isNotEmpty() && isRemovable) {
            names += topLevelName
        }
    }
    return names
}

/** Depth maps, thumbnails and vendor data are stored as Base64, and can have their own metadata. */
private fun canEmbeddedDataHoldPlace(value: String): Boolean {
    val longLineChars = embeddedDataLine.findAll(input = value).sumOf { line -> line.value.length }
    if (longLineChars < MIN_EMBEDDED_DATA_CHARS && !isSplitIntoEqualLines(value = value)) {
        return false
    }

    return try {
        val standardAlphabet = value.replace(oldChar = '-', newChar = '+').replace(oldChar = '_', newChar = '/')
        val data = Base64.getMimeDecoder().decode(standardAlphabet)
        !removeMetadata(source = data, mode = MetadataRemovalMode.LOCATION).contentEquals(data)
    } catch (_: IllegalArgumentException) {
        true
    } catch (_: IOException) {
        true
    }
}

/** Encoders break Base64 at a fixed length, which words in a text do not have. */
private fun isSplitIntoEqualLines(value: String): Boolean {
    if (value.length < MIN_EMBEDDED_DATA_CHARS || !embeddedDataText.matches(input = value)) {
        return false
    }

    val lines = value.trim().split(regex = whitespace)
    return lines.sumOf { line -> line.length } >= MIN_EMBEDDED_DATA_CHARS &&
            lines.dropLast(n = 1).all { line -> line.length == lines.first().length }
}
