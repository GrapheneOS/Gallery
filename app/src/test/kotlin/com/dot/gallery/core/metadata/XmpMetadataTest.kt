package com.dot.gallery.core.metadata

import com.adobe.internal.xmp.XMPMetaFactory
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

internal class XmpMetadataTest {

    @Test
    fun filterAll_onlyDescriptiveProperties_leavesNothing() {
        val packet = xmp(properties = XMP_AUTHOR + XMP_PLACE)

        val filtered = filterXmp(packet = packet, mode = MetadataRemovalMode.ALL)

        assertNull(filtered)
    }

    @Test
    fun filterAll_motionPhotoAndGainMap_keepsWhatViewersNeed() {
        val packet = xmp(properties = XMP_AUTHOR + FUNCTIONAL_PROPERTIES)

        val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.ALL))

        val metadata = XMPMetaFactory.parseFromBuffer(filtered)
        assertFalse(filtered.contains(text = AUTHOR))
        assertEquals("1", metadata.getPropertyString(CAMERA_NAMESPACE, "MotionPhoto"))
        assertEquals("1.0", metadata.getPropertyString("http://ns.adobe.com/hdr-gain-map/1.0/", "Version"))
        assertEquals(
            "4321",
            metadata.getPropertyString(
                "http://ns.google.com/photos/1.0/container/",
                "Container:Directory[1]/Container:Item/Item:Length",
            ),
        )
        assertTrue(filtered.contains(text = "GCamera:MotionPhoto"))
    }

    @Test
    fun filterAll_functionalPropertiesUnderOtherPrefix_writesPrefixDecodersExpect() {
        val packet = String(xmp(properties = XMP_AUTHOR + FUNCTIONAL_PROPERTIES))
            .replace(oldValue = "GCamera:", newValue = "other:")
            .replace(oldValue = "xmlns:GCamera", newValue = "xmlns:other")
            .toByteArray()

        val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.ALL))

        assertTrue(filtered.contains(text = "GCamera:MotionPhoto"))
    }

    @Test
    fun filterAll_onlyFunctionalProperties_returnsSamePacket() {
        val packet = xmp(properties = FUNCTIONAL_PROPERTIES)

        val filtered = filterXmp(packet = packet, mode = MetadataRemovalMode.ALL)

        assertSame(packet, filtered)
    }

    @Test
    fun filterLocation_placeInsideStructure_removesWholeProperty() {
        val packet = xmp(
            properties = "$XMP_AUTHOR<Iptc4xmpExt:LocationCreated><rdf:Bag><rdf:li rdf:parseType=\"Resource\">" +
                    "<Iptc4xmpExt:City>$PLACE</Iptc4xmpExt:City></rdf:li></rdf:Bag></Iptc4xmpExt:LocationCreated>",
        )

        val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))

        assertFalse(filtered.contains(text = PLACE))
        assertTrue(filtered.contains(text = AUTHOR))
    }

    @Test
    fun filterLocation_twoByteEncoding_removesPlace() {
        val packet = String(xmp(properties = XMP_AUTHOR + XMP_PLACE)).toByteArray(Charsets.UTF_16)

        val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))

        val text = String(filtered).replace(oldValue = "\u0000", newValue = "")
        assertFalse(PLACE in text)
        assertTrue(AUTHOR in text)
    }

    @Test
    fun filterLocation_embeddedImage_isKeptOnlyWithoutPlace() {
        val plainImage = embeddedImage(image = jpeg(jpegSegment(marker = 0xFE, payload = ByteArray(300))))
        val imageWithPlace = embeddedImage(image = jpeg(exifSegment(tiff = privateExif())))
        val unknownData = embeddedImage(image = ByteArray(300) { index -> index.toByte() })

        val kept = filterXmp(packet = plainImage, mode = MetadataRemovalMode.LOCATION)

        assertSame(plainImage, kept)
        for (packet in listOf(imageWithPlace, unknownData)) {
            val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))

            assertFalse(filtered.contains(text = "GImage:Data"))
            assertTrue(filtered.contains(text = AUTHOR))
        }
    }

    @Test
    fun filter_entityDeclarationOrBrokenMarkup_isDropped() {
        val entity = "<!DOCTYPE x [<!ENTITY a \"b\">]>".toByteArray() + xmp(properties = XMP_AUTHOR)
        val broken = "<x:xmpmeta $PLACE".toByteArray()

        for (packet in listOf(entity, broken)) {
            assertNull(filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))
        }
    }

    private fun embeddedImage(image: ByteArray): ByteArray {
        val data = Base64.getEncoder().encodeToString(image)
        return xmp(properties = "$XMP_AUTHOR<GImage:Data>$data</GImage:Data>")
    }

    companion object {
        private const val CAMERA_NAMESPACE = "http://ns.google.com/photos/1.0/camera/"
        private const val FUNCTIONAL_PROPERTIES = "<GCamera:MotionPhoto>1</GCamera:MotionPhoto>" +
                "<hdrgm:Version>1.0</hdrgm:Version>" +
                "<Container:Directory><rdf:Seq><rdf:li rdf:parseType=\"Resource\">" +
                "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"4321\"/>" +
                "</rdf:li></rdf:Seq></Container:Directory>"
    }
}
