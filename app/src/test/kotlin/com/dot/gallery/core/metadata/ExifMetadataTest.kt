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
    fun filterLocation_directoryLinksToItself_stops() {
        val tiff = orientationExif.copyOf()
        ByteBuffer.wrap(tiff).putInt(tiff.size - 4, 8)

        val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(orientationExif, filtered)
    }

    @Test
    fun filterLocation_directoryOutsideBlock_leavesOnlyOrientation() {
        val tiff = orientationExif.copyOf()
        ByteBuffer.wrap(tiff).putInt(4, Int.MAX_VALUE)

        val filtered = filterExif(tiff = tiff, mode = MetadataRemovalMode.LOCATION)

        assertNull(filtered)
    }
}
