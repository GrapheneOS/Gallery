package com.dot.gallery.core.metadata

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

internal class IptcMetadataTest {

    @Test
    fun filterLocation_placeNextToCaption_removesPlaceAndStaleDigest() {
        val clippingPath = photoshopResource(identifier = 0x07D0, data = byteArrayOf(1, 2, 3))
        val caption = iptcDataset(number = 120, text = AUTHOR)
        val resources = clippingPath +
                photoshopResource(
                    identifier = 0x0404,
                    data = iptcDataset(number = 90, text = PLACE) + caption + iptcDataset(number = 101, text = PLACE),
                ) +
                photoshopResource(identifier = 0x0425, data = ByteArray(16) { 7 })

        val filtered = filterPhotoshopLocation(resources = resources)

        assertArrayEquals(clippingPath + photoshopResource(identifier = 0x0404, data = caption), filtered)
    }

    @Test
    fun filterLocation_noPlace_returnsSameBlock() {
        val resources = photoshopResource(identifier = 0x0404, data = iptcDataset(number = 120, text = AUTHOR))

        val filtered = filterPhotoshopLocation(resources = resources)

        assertSame(resources, filtered)
    }

    @Test
    fun filterLocation_damagedBlock_isDropped() {
        val resources = photoshopResource(identifier = 0x0404, data = iptcDataset(number = 90, text = PLACE))
        val cutOff = resources.copyOf(newSize = resources.size - 4)
        val unknownSignature = "ABCD $PLACE".toByteArray()

        for (damaged in listOf(cutOff, unknownSignature, resources + unknownSignature)) {
            assertNull(filterPhotoshopLocation(resources = damaged))
        }
    }
}
