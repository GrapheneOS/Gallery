package com.dot.gallery.core.metadata

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class PngMetadataTest {

    private val header = pngChunk(type = "IHDR", data = ByteArray(13) { 1 })
    private val profile = pngChunk(type = "iCCP", data = "profile".toByteArray())
    private val pixels = pngChunk(type = "IDAT", data = "pixels".toByteArray())
    private val end = pngChunk(type = "IEND", data = ByteArray(0))
    private val time = pngChunk(type = "tIME", data = ByteArray(7) { 2 })
    private val gainMapParameters = pngChunk(type = "gmAP", data = ByteArray(4))
    private val author = pngChunk(type = "tEXt", data = "Author\u0000$AUTHOR".toByteArray())

    @Test
    fun removeAll_everyKindOfMetadata_leavesOrientationAndColourProfile() {
        val source = png(
            header,
            profile,
            pngChunk(type = "eXIf", data = privateExif()),
            time,
            author,
            xmpChunk(properties = XMP_AUTHOR),
            pngChunk(type = "prVt", data = AUTHOR.toByteArray()),
            pixels,
            end,
        ) + "rest of the picture before it was cropped".toByteArray()

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(
            png(header, profile, pngChunk(type = "eXIf", data = orientationExif), pixels, end),
            cleaned,
        )
    }

    @Test
    fun removeLocation_placeInEveryChunk_keepsOnlyOtherMetadata() {
        val source = png(
            header,
            pngChunk(type = "eXIf", data = privateExif()),
            time,
            author,
            pngChunk(type = "tEXt", data = "exif:GPSLatitude\u0000$PLACE".toByteArray()),
            pngChunk(type = "zTXt", data = "Raw profile type exif\u0000\u0000$PLACE".toByteArray()),
            xmpChunk(properties = XMP_AUTHOR + XMP_PLACE),
            pixels,
            end,
        )

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertFalse(cleaned.contains(text = PLACE))
        assertFalse(cleaned.contains(text = "Raw profile"))
        assertTrue(cleaned.contains(text = "2024:05:06 07:08:09"))
        assertTrue(cleaned.contains(text = String(time, Charsets.ISO_8859_1)))
        assertTrue(cleaned.contains(text = String(author, Charsets.ISO_8859_1)))
        assertTrue(cleaned.contains(text = "XML:com.adobe.xmp"))
        assertTrue(readDirectories(image = cleaned).none { directory -> directory.hasErrors() })
    }

    @Test
    fun removeLocation_compressedXmp_isDropped() {
        val compressed = "XML:com.adobe.xmp\u0000\u0001\u0000\u0000\u0000deflated".toByteArray()
        val source = png(header, pngChunk(type = "iTXt", data = compressed), pixels, end)

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(png(header, pixels, end), cleaned)
    }

    @Test
    fun remove_unknownChunkMarkedAsCritical_isDropped() {
        for (type in listOf("PrVt", "\u00C0rVt")) {
            val source = png(header, pngChunk(type = type, data = PLACE.toByteArray()), pixels, end)

            for (mode in MetadataRemovalMode.entries) {
                assertArrayEquals(png(header, pixels, end), removeMetadata(source = source, mode = mode))
            }
        }
    }

    @Test
    fun removeAll_hdrGainMap_keepsItWithoutMetadata() {
        val source = hdrPng(gainMap = png(header, author, gainMapParameters, pixels, end))

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(hdrPng(gainMap = png(header, gainMapParameters, pixels, end)), cleaned)
    }

    @Test
    fun removeLocation_hdrGainMap_keepsItWithoutPlace() {
        val place = pngChunk(type = "tEXt", data = "exif:GPSLatitude\u0000$PLACE".toByteArray())
        val source = hdrPng(gainMap = png(header, author, place, gainMapParameters, pixels, end))

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(hdrPng(gainMap = png(header, author, gainMapParameters, pixels, end)), cleaned)
    }

    @Test
    fun remove_gainMapInsideGainMap_isDropped() {
        val nested = pngChunk(type = "gdAT", data = png(header, author, pixels, end))
        val source = hdrPng(gainMap = png(header, nested, pixels, end))

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(hdrPng(gainMap = png(header, pixels, end)), cleaned)
    }

    @Test
    fun remove_gainMapInUnknownFormat_isRefused() {
        val source = hdrPng(gainMap = AUTHOR.toByteArray())

        for (mode in MetadataRemovalMode.entries) {
            assertThrows(MalformedMediaException::class.java) {
                removeMetadata(source = source, mode = mode)
            }
        }
    }

    @Test
    fun remove_fileCutOffAnywhere_isRefused() {
        val source = png(header, pngChunk(type = "eXIf", data = privateExif()), pixels, end)

        for (length in 0 until source.size) {
            assertThrows(IOException::class.java) {
                removeMetadata(source = source.copyOf(newSize = length), mode = MetadataRemovalMode.ALL)
            }
        }
    }

    private fun hdrPng(gainMap: ByteArray): ByteArray {
        return png(header, gainMapParameters, pngChunk(type = "gdAT", data = gainMap), pixels, end)
    }

    private fun xmpChunk(properties: String): ByteArray {
        val keyword = "XML:com.adobe.xmp\u0000\u0000\u0000\u0000\u0000".toByteArray()
        return pngChunk(type = "iTXt", data = keyword + xmp(properties = properties))
    }
}
