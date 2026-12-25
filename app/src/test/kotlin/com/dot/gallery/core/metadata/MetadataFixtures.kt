package com.dot.gallery.core.metadata

import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.Directory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Every private value in the fixtures that names the place contains this text. */
internal const val PLACE = "Zurich"

/** Every other private value in the fixtures contains this text. */
internal const val AUTHOR = "Ada Lovelace"

internal const val ORIENTATION_ROTATED = 6

private const val TYPE_ASCII = 2
private const val TYPE_SHORT = 3
private const val TYPE_LONG = 4
private const val TYPE_UNDEFINED = 7

internal class TiffField(
    val tag: Int,
    val type: Int,
    val count: Int,
    val value: ByteArray,
)

/** An orientation-only block, written out by hand from the TIFF 6.0 specification. */
internal val orientationExif = byteArrayOf(
    0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
    0x00, 0x01,
    0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x06, 0x00, 0x00,
    0x00, 0x00, 0x00, 0x00,
)

internal fun textField(tag: Int, text: String): TiffField {
    val value = text.toByteArray() + 0
    return TiffField(tag = tag, type = TYPE_ASCII, count = value.size, value = value)
}

internal fun opaqueField(tag: Int, text: String): TiffField {
    val value = text.toByteArray()
    return TiffField(tag = tag, type = TYPE_UNDEFINED, count = value.size, value = value)
}

internal fun shortField(tag: Int, value: Int, order: ByteOrder): TiffField {
    return TiffField(
        tag = tag,
        type = TYPE_SHORT,
        count = 1,
        value = ByteBuffer.allocate(4).order(order).putShort(value.toShort()).array(),
    )
}

private fun offsetField(tag: Int, offset: Int, order: ByteOrder): TiffField {
    return TiffField(
        tag = tag,
        type = TYPE_LONG,
        count = 1,
        value = ByteBuffer.allocate(4).order(order).putInt(offset).array(),
    )
}

/** Camera, author, date, serial number, maker note and a position in every place EXIF allows. */
internal fun privateExif(order: ByteOrder = ByteOrder.BIG_ENDIAN): ByteArray {
    return tiff(
        order = order,
        main = listOf(
            textField(tag = 0x010F, text = "Canon"),
            shortField(tag = 0x0112, value = ORIENTATION_ROTATED, order = order),
            textField(tag = 0x013B, text = AUTHOR),
            opaqueField(tag = 0x83BB, text = "nested IPTC $PLACE"),
        ),
        exif = listOf(
            textField(tag = 0x9003, text = "2024:05:06 07:08:09"),
            opaqueField(tag = 0x927C, text = "maker note $PLACE"),
            textField(tag = 0xA431, text = "serial of $AUTHOR"),
        ),
        gps = listOf(
            textField(tag = 0x0001, text = "N"),
            textField(tag = 0x0012, text = "datum $PLACE"),
            opaqueField(tag = 0x001C, text = "area $PLACE"),
        ),
    )
}

internal fun tiff(
    order: ByteOrder,
    main: List<TiffField>,
    exif: List<TiffField>,
    gps: List<TiffField>,
): ByteArray {
    val mainStart = 8
    val exifStart = mainStart + directoryBytes(fieldCount = main.size + 2)
    val gpsStart = exifStart + directoryBytes(fieldCount = exif.size)
    val valuesStart = gpsStart + directoryBytes(fieldCount = gps.size)
    val directories = ByteArrayOutputStream()
    val values = ByteArrayOutputStream()
    val mainWithPointers = main +
            offsetField(tag = 0x8769, offset = exifStart, order = order) +
            offsetField(tag = 0x8825, offset = gpsStart, order = order)

    for (fields in listOf(mainWithPointers, exif, gps)) {
        directories.write(shortBytes(value = fields.size, order = order))
        for (field in fields) {
            directories.write(shortBytes(value = field.tag, order = order))
            directories.write(shortBytes(value = field.type, order = order))
            directories.write(intBytes(value = field.count, order = order))
            when {
                field.value.size <= 4 -> directories.write(field.value.copyOf(newSize = 4))
                else -> {
                    directories.write(intBytes(value = valuesStart + values.size(), order = order))
                    values.write(field.value)
                    repeat(times = field.value.size % 2) { values.write(0) }
                }
            }
        }
        directories.write(intBytes(value = 0, order = order))
    }

    val byteOrderMark = when (order) {
        ByteOrder.BIG_ENDIAN -> "MM"
        else -> "II"
    }
    return byteOrderMark.toByteArray() +
            shortBytes(value = 42, order = order) +
            intBytes(value = mainStart, order = order) +
            directories.toByteArray() +
            values.toByteArray()
}

private fun directoryBytes(fieldCount: Int): Int {
    return 2 + fieldCount * 12 + 4
}

internal fun xmp(properties: String): ByteArray {
    return (
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">" +
                    "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
                    "<rdf:Description rdf:about=\"\"" +
                    " xmlns:dc=\"http://purl.org/dc/elements/1.1/\"" +
                    " xmlns:exif=\"http://ns.adobe.com/exif/1.0/\"" +
                    " xmlns:photoshop=\"http://ns.adobe.com/photoshop/1.0/\"" +
                    " xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-29/\"" +
                    " xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"" +
                    " xmlns:GImage=\"http://ns.google.com/photos/1.0/image/\"" +
                    " xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"" +
                    " xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"" +
                    " xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\">" +
                    properties +
                    "</rdf:Description></rdf:RDF></x:xmpmeta>"
            ).toByteArray()
}

internal const val XMP_AUTHOR = "<dc:source>$AUTHOR</dc:source>"
internal const val XMP_PLACE = "<photoshop:City>$PLACE</photoshop:City>" +
        "<exif:GPSAreaInformation>$PLACE</exif:GPSAreaInformation>"

internal fun photoshopResource(identifier: Int, data: ByteArray): ByteArray {
    return "8BIM".toByteArray() +
            shortBytes(value = identifier) +
            byteArrayOf(0, 0) +
            intBytes(value = data.size) +
            data +
            ByteArray(size = data.size % 2)
}

internal fun iptcDataset(number: Int, text: String): ByteArray {
    return byteArrayOf(0x1C, 2, number.toByte()) + shortBytes(value = text.length) + text.toByteArray()
}

internal fun jpegSegment(marker: Int, payload: ByteArray): ByteArray {
    return byteArrayOf(-1, marker.toByte()) + shortBytes(value = payload.size + 2) + payload
}

internal fun exifSegment(tiff: ByteArray): ByteArray {
    return jpegSegment(marker = 0xE1, payload = "Exif\u0000\u0000".toByteArray() + tiff)
}

internal fun xmpSegment(packet: ByteArray): ByteArray {
    return jpegSegment(marker = 0xE1, payload = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + packet)
}

/** Frame, scan header and scan data with a stuffed byte and a restart marker, up to the end marker. */
internal val jpegPicture = jpegSegment(marker = 0xC0, payload = ByteArray(15) { 1 }) +
        jpegSegment(marker = 0xDA, payload = ByteArray(10) { 2 }) +
        byteArrayOf(5, -1, 0, 6, -1, 0xD0.toByte(), 7) +
        byteArrayOf(-1, 0xD9.toByte())

internal fun jpeg(vararg segments: ByteArray): ByteArray {
    return segments.fold(initial = byteArrayOf(-1, 0xD8.toByte())) { image, segment -> image + segment } +
            jpegPicture
}

internal fun pngChunk(type: String, data: ByteArray): ByteArray {
    val typeAndData = type.toByteArray() + data
    val checksum = CRC32()
    checksum.update(typeAndData)
    return intBytes(value = data.size) + typeAndData + intBytes(value = checksum.value.toInt())
}

internal fun png(vararg chunks: ByteArray): ByteArray {
    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    return chunks.fold(initial = signature) { image, chunk -> image + chunk }
}

internal fun webpChunk(type: String, data: ByteArray): ByteArray {
    return type.toByteArray() +
            intBytes(value = data.size, order = ByteOrder.LITTLE_ENDIAN) +
            data +
            ByteArray(size = data.size % 2)
}

internal fun webp(vararg chunks: ByteArray): ByteArray {
    val content = chunks.fold(initial = "WEBP".toByteArray()) { image, chunk -> image + chunk }
    return "RIFF".toByteArray() +
            intBytes(value = content.size, order = ByteOrder.LITTLE_ENDIAN) +
            content
}

internal fun mp4Box(type: String, payload: ByteArray): ByteArray {
    return intBytes(value = payload.size + 8) + type.toByteArray(Charsets.ISO_8859_1) + payload
}

/** Without a picture: only the boxes that lead to the EXIF block. */
internal fun heic(tiff: ByteArray): ByteArray {
    val exif = intBytes(value = 6) + "Exif\u0000\u0000".toByteArray() + tiff
    val brands = "heic".toByteArray() + intBytes(value = 0) + "mif1heic".toByteArray()
    val fileType = mp4Box(type = "ftyp", payload = brands)
    val handler = mp4Box(
        type = "hdlr",
        payload = ByteArray(size = 8) + "pict".toByteArray() + ByteArray(size = 13),
    )
    val itemInfo = mp4Box(
        type = "iinf",
        payload = intBytes(value = 0) +
                shortBytes(value = 1) +
                mp4Box(
                    type = "infe",
                    payload = intBytes(value = 0x02000000) +
                            shortBytes(value = 1) +
                            shortBytes(value = 0) +
                            "Exif\u0000".toByteArray(),
                ),
    )

    fun metadata(exifOffset: Int): ByteArray {
        val itemLocation = intBytes(value = 0) +
                shortBytes(value = 0x4400) +
                shortBytes(value = 1) +
                shortBytes(value = 1) +
                shortBytes(value = 0) +
                shortBytes(value = 1) +
                intBytes(value = exifOffset) +
                intBytes(value = exif.size)
        return mp4Box(
            type = "meta",
            payload = intBytes(value = 0) + handler + itemInfo + mp4Box(type = "iloc", payload = itemLocation),
        )
    }

    val exifOffset = fileType.size + metadata(exifOffset = 0).size + 8
    return fileType + metadata(exifOffset = exifOffset) + mp4Box(type = "mdat", payload = exif)
}

internal fun shortBytes(value: Int, order: ByteOrder = ByteOrder.BIG_ENDIAN): ByteArray {
    return ByteBuffer.allocate(2).order(order).putShort(value.toShort()).array()
}

internal fun intBytes(value: Int, order: ByteOrder = ByteOrder.BIG_ENDIAN): ByteArray {
    return ByteBuffer.allocate(4).order(order).putInt(value).array()
}

internal fun ByteArray.contains(text: String): Boolean {
    return positionOf(text = text) >= 0
}

/** Position in bytes, or -1. */
internal fun ByteArray.positionOf(text: String): Int {
    return String(this, Charsets.ISO_8859_1).indexOf(text)
}

/** Read with metadata-extractor, which shares no code with the removal. */
internal fun readDirectories(image: ByteArray): List<Directory> {
    return ImageMetadataReader.readMetadata(ByteArrayInputStream(image)).directories.toList()
}
