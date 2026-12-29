package com.dot.gallery.core.metadata

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class WebpMetadataTest {

    private val profile = webpChunk(type = "ICCP", data = "profile".toByteArray())
    private val picture = webpChunk(type = "VP8 ", data = "odd".toByteArray())

    @Test
    fun removeAll_everyKindOfMetadata_leavesOrientationAndColourProfile() {
        val source = webp(
            features(flags = PROFILE_FLAG or EXIF_FLAG or XMP_FLAG),
            profile,
            picture,
            webpChunk(type = "EXIF", data = privateExif()),
            webpChunk(type = "XMP ", data = xmp(properties = XMP_AUTHOR)),
            webpChunk(type = "ABCD", data = AUTHOR.toByteArray()),
        ) + AUTHOR.toByteArray()

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(
            webp(
                features(flags = PROFILE_FLAG or EXIF_FLAG),
                profile,
                picture,
                webpChunk(type = "EXIF", data = orientationExif),
            ),
            cleaned,
        )
    }

    @Test
    fun removeLocation_placeInExifAndXmp_keepsOnlyOtherMetadata() {
        val source = webp(
            features(flags = EXIF_FLAG or XMP_FLAG),
            picture,
            webpChunk(type = "EXIF", data = "Exif\u0000\u0000".toByteArray() + privateExif()),
            webpChunk(type = "XMP ", data = xmp(properties = XMP_AUTHOR + XMP_PLACE)),
        )

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertFalse(cleaned.contains(text = PLACE))
        assertTrue(cleaned.contains(text = "2024:05:06 07:08:09"))
        assertTrue(readDirectories(image = cleaned).any { directory -> directory.name == "XMP" })
        assertEquals((EXIF_FLAG or XMP_FLAG).toByte(), cleaned[FLAGS_POSITION])
    }

    @Test
    fun remove_simpleFormat_returnsSameBytes() {
        val source = webp(picture)

        for (mode in MetadataRemovalMode.entries) {
            assertArrayEquals(source, removeMetadata(source = source, mode = mode))
        }
    }

    @Test
    fun remove_featuresOfWrongLength_isRefused() {
        for (length in listOf(0, 1, 9, 11)) {
            val features = webpChunk(type = "VP8X", data = ByteArray(length))

            for (source in listOf(webp(features), webp(features, picture))) {
                assertThrows(MalformedMediaException::class.java) {
                    removeMetadata(source = source, mode = MetadataRemovalMode.ALL)
                }
            }
        }
    }

    @Test
    fun remove_fileCutOffAnywhere_isRefused() {
        val source = webp(features(flags = EXIF_FLAG), picture, webpChunk(type = "EXIF", data = privateExif()))

        for (length in 0 until source.size) {
            assertThrows(IOException::class.java) {
                removeMetadata(source = source.copyOf(newSize = length), mode = MetadataRemovalMode.ALL)
            }
        }
    }

    private fun features(flags: Int): ByteArray {
        return webpChunk(type = "VP8X", data = byteArrayOf(flags.toByte()) + ByteArray(9))
    }

    companion object {
        private const val PROFILE_FLAG = 0x20
        private const val EXIF_FLAG = 0x08
        private const val XMP_FLAG = 0x04
        private const val FLAGS_POSITION = 20
    }
}
