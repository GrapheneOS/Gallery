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
        assertEquals("4321", metadata.getPropertyString(CAMERA_NAMESPACE, "MotionPhotoVideoOffset"))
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
    fun filterLocation_embeddedImageInAnySpelling_isKeptOnlyWithoutPlace() {
        val plainImage = jpeg(jpegSegment(marker = 0xFE, payload = ByteArray(300) { -1 }))
        val imageWithPlace = jpeg(
            jpegSegment(marker = 0xFE, payload = ByteArray(300) { -1 }),
            exifSegment(tiff = privateExif()),
        )

        val plainPackets = embeddedImageSpellings(image = plainImage)
        val dataUri = "data:image/jpeg;base64,${encode(image = imageWithPlace)}"
        val packetsWithPlace = embeddedImageSpellings(image = imageWithPlace) +
                xmp(properties = "$XMP_AUTHOR<GImage:Data>$dataUri</GImage:Data>")

        for (packet in plainPackets) {
            assertSame(packet, filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))
        }
        for (packet in packetsWithPlace) {
            val filtered = requireNotNull(filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION))

            assertFalse(filtered.contains(text = "GImage:Data"))
            assertTrue(filtered.contains(text = AUTHOR))
        }
    }

    @Test
    fun filterLocation_embeddedImageInShortLines_isKeptOnlyWithoutPlace() {
        val plainImage = jpeg(jpegSegment(marker = 0xFE, payload = ByteArray(300)))
        val imageWithPlace = jpeg(exifSegment(tiff = privateExif()))

        for (lineLength in listOf(16, 24)) {
            for (separator in listOf("\n", "\n    ")) {
                val (plainPacket, packetWithPlace) = listOf(plainImage, imageWithPlace).map { image ->
                    val data = encode(image = image).chunked(size = lineLength).joinToString(separator = separator)
                    xmp(properties = "$XMP_AUTHOR<GImage:Data>$separator$data$separator</GImage:Data>")
                }

                val kept = filterXmp(packet = plainPacket, mode = MetadataRemovalMode.LOCATION)
                val filtered = filterXmp(packet = packetWithPlace, mode = MetadataRemovalMode.LOCATION)

                assertSame(plainPacket, kept)
                assertFalse(requireNotNull(filtered).contains(text = "GImage:Data"))
                assertTrue(filtered.contains(text = AUTHOR))
            }
        }
    }

    @Test
    fun filterLocation_longDescription_isKept() {
        val words = "A walk along the river with friends ".repeat(20)
        val link = "https://example.org/albums/2024/summer-holiday-with-friends"

        for (description in listOf(words, words + link)) {
            val packet = xmp(properties = "<dc:source>$description</dc:source>")

            val filtered = filterXmp(packet = packet, mode = MetadataRemovalMode.LOCATION)

            assertSame(packet, filtered)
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
        return xmp(properties = "$XMP_AUTHOR<GImage:Data>${encode(image = image)}</GImage:Data>")
    }

    /** Indented, with the URL-safe alphabet, and in an attribute, where line breaks are read as spaces. */
    private fun embeddedImageSpellings(image: ByteArray): List<ByteArray> {
        val lines = encode(image = image).chunked(size = 76)
        val urlSafe = Base64.getUrlEncoder().encodeToString(image)
        return listOf(
            "<GImage:Data>${lines.joinToString(separator = "\n\t  ")}</GImage:Data>",
            "<GImage:Data>$urlSafe</GImage:Data>",
            "<GImage:Item GImage:Data=\"${lines.joinToString(separator = "\n")}\"/>",
        ).map { property -> xmp(properties = XMP_AUTHOR + property) }
    }

    private fun encode(image: ByteArray): String {
        return Base64.getEncoder().encodeToString(image)
    }

    companion object {
        private const val CAMERA_NAMESPACE = "http://ns.google.com/photos/1.0/camera/"
        private const val FUNCTIONAL_PROPERTIES = "<GCamera:MotionPhoto>1</GCamera:MotionPhoto>" +
                "<GCamera:MotionPhotoVideoOffset>4321</GCamera:MotionPhotoVideoOffset>" +
                "<hdrgm:Version>1.0</hdrgm:Version>" +
                "<Container:Directory><rdf:Seq><rdf:li rdf:parseType=\"Resource\">" +
                "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"4321\"/>" +
                "</rdf:li></rdf:Seq></Container:Directory>"
    }
}
