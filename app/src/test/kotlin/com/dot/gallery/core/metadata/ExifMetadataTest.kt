package com.dot.gallery.core.metadata

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ExifMetadataTest {

    @Test
    fun filterAll_eitherByteOrder_leavesOnlyOrientation() {
        for (order in listOf(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
            val filtered = filterExif(tiff = privateExif(order = order), mode = MetadataRemovalMode.ALL)

            assertArrayEquals(orientationExif, filtered)
        }
    }

    @Test
    fun filterAll_normalOrientation_leavesNothing() {
        val tiff = tiff(
            order = ByteOrder.BIG_ENDIAN,
            main = listOf(shortField(tag = 0x0112, value = 1, order = ByteOrder.BIG_ENDIAN)),
            exif = emptyList(),
            gps = emptyList(),
        )

        val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.ALL)

        assertNull(filtered)
    }

    @Test
    fun filterLocation_eitherByteOrder_erasesPlaceAndKeepsLength() {
        for (order in listOf(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
            val tiff = privateExif(order = order)

            val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

            assertEquals(tiff.size, filtered.size)
            assertFalse(filtered.contains(text = PLACE))
            assertTrue(filtered.contains(text = "2024:05:06 07:08:09"))
            assertTrue(filtered.contains(text = "serial of $AUTHOR"))
        }
    }

    @Test
    fun filterLocation_unreadablePositionDirectory_erasesPlaceAndKeepsCamera() {
        val tiff = privateExif()
        val buffer = ByteBuffer.wrap(tiff)
        val positionEntry = tiff.indexOfEntry(tag = 0x8825)
        buffer.putShort(buffer.getInt(positionEntry + 8), -1)

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertFalse(filtered.contains(text = PLACE))
        assertTrue(filtered.contains(text = "Canon"))
    }

    @Test
    fun filterLocation_positionOfUnknownType_isErased() {
        val tiff = privateExif()
        ByteBuffer.wrap(tiff).putShort(tiff.indexOfEntry(tag = 0x001C) + 2, 99)

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertFalse(filtered.contains(text = PLACE))
        assertTrue(filtered.contains(text = "Canon"))
    }

    @Test
    fun filterLocation_undocumentedTag_isErased() {
        val tiff = tiff(
            order = ByteOrder.BIG_ENDIAN,
            main = listOf(textField(tag = 0x010F, text = "Canon"), opaqueField(tag = 0xC634, text = "vendor $PLACE")),
            exif = listOf(opaqueField(tag = 0x9999, text = "{\"place\":\"$PLACE\"}")),
            gps = emptyList(),
        )

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertFalse(filtered.contains(text = PLACE))
        assertTrue(filtered.contains(text = "Canon"))
    }

    @Test
    fun filterLocation_thumbnailWithPosition_keepsPictureWithoutPlace() {
        val thumbnail = jpeg(exifSegment(tiff = privateExif()))
        val tiff = tiffWithThumbnail(tiff = privateExif(), thumbnail = thumbnail)

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertEquals(tiff.size, filtered.size)
        assertFalse(filtered.contains(text = PLACE))
        assertArrayEquals(jpegPicture, filtered.takeLast(jpegPicture.size).toByteArray())
    }

    @Test
    fun filterLocation_thumbnailThatIsNotAnImage_isErased() {
        val tiff = tiffWithThumbnail(tiff = privateExif(), thumbnail = "raw $PLACE".toByteArray())

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertFalse(filtered.contains(text = PLACE))
        assertTrue(filtered.contains(text = "Canon"))
    }

    @Test
    fun filterLocation_directoryLinksToItself_stops() {
        val tiff = orientationExif.copyOf()
        ByteBuffer.wrap(tiff).putInt(tiff.size - 4, 8)

        val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(orientationExif, filtered)
    }

    @Test
    fun filterLocation_endlessDirectories_stops() {
        val directoryCount = 100_000
        val directoryBytes = 6
        val buffer = ByteBuffer.allocate(8 + directoryCount * directoryBytes)
        buffer.put(orientationExif, 0, 8)
        for (index in 1 until directoryCount) {
            buffer.putShort(0).putInt(8 + index * directoryBytes)
        }

        val filtered = filterExif(tiff = buffer.array(), mode = MetadataRemovalMode.LOCATION)

        assertEquals(buffer.capacity(), filtered?.size)
    }

    @Test
    fun filterLocation_thumbnailsInsideThumbnails_stops() {
        val nested = (1..500).fold(initial = jpeg()) { thumbnail, _ ->
            jpeg(exifSegment(tiff = tiffWithThumbnail(tiff = orientationExif, thumbnail = thumbnail)))
        }
        val tiff = tiffWithThumbnail(tiff = orientationExif, thumbnail = nested)

        val filtered = requireNotNull(filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION))

        assertArrayEquals(jpegPicture, filtered.takeLast(jpegPicture.size).toByteArray())
    }

    @Test
    fun filterLocation_valueInPlaceOfNextDirectory_isKept() {
        val header = orientationExif.copyOf(newSize = 8)
        val mainDirectory = header + directoryWithoutNext(tag = 0x0110, start = header.size)
        val subdirectories = mapOf(0x8769 to 0xA434, 0xA005 to 0x1000).map { (pointerTag, tag) ->
            val pointer = shortBytes(value = 1) +
                    shortBytes(value = pointerTag) + shortBytes(value = 4) + intBytes(value = 1) +
                    intBytes(value = orientationExif.size) +
                    intBytes(value = 0)
            header + pointer + directoryWithoutNext(tag = tag, start = orientationExif.size)
        }

        for (tiff in subdirectories + mainDirectory) {
            val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION)

            assertArrayEquals(tiff, filtered)
        }
    }

    @Test
    fun filterLocation_directoryOutsideBlock_leavesOnlyOrientation() {
        val tiff = orientationExif.copyOf()
        ByteBuffer.wrap(tiff).putInt(4, Int.MAX_VALUE)

        val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION)

        assertNull(filtered)
    }

    private fun ByteArray.indexOfEntry(tag: Int): Int {
        return positionOf(text = String(shortBytes(value = tag), Charsets.ISO_8859_1))
    }

    /** The text starts where the position of the next directory belongs. */
    private fun directoryWithoutNext(tag: Int, start: Int): ByteArray {
        val text = "Pixel 7 Pro\u0000".toByteArray()
        return shortBytes(value = 1) +
                shortBytes(value = tag) + shortBytes(value = 2) + intBytes(value = text.size) +
                intBytes(value = start + 14) +
                text
    }

    /** Appends a second directory that holds only the thumbnail. */
    private fun tiffWithThumbnail(tiff: ByteArray, thumbnail: ByteArray): ByteArray {
        val directory = shortBytes(value = 2) +
                shortBytes(value = 0x0201) + shortBytes(value = 4) + intBytes(value = 1) +
                intBytes(value = tiff.size + THUMBNAIL_DIRECTORY_BYTES) +
                shortBytes(value = 0x0202) + shortBytes(value = 4) + intBytes(value = 1) +
                intBytes(value = thumbnail.size) +
                intBytes(value = 0)
        val linked = tiff.copyOf()
        val buffer = ByteBuffer.wrap(linked)
        buffer.putInt(10 + buffer.getShort(8) * 12, tiff.size)
        return linked + directory + thumbnail
    }

    companion object {
        private const val THUMBNAIL_DIRECTORY_BYTES = 30
    }
}
