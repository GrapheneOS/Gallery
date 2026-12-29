package com.dot.gallery.core.metadata

import android.app.Application
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class JpegRotationTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun findJpegRotation_everyOrientation_matchesExifInterface() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            for (orientation in 1..8) {
                for (degrees in listOf(90, 180, 270)) {
                    val jpeg = jpeg(exif(order = order, entries = listOf(orientationEntry(orientation))))
                    val expected = readExif(jpeg = jpeg).apply { rotate(degrees) }

                    val rotated = rotate(jpeg = jpeg, degrees = degrees)

                    assertEquals(
                        "$order, orientation $orientation turned by $degrees",
                        expected.getAttribute(ExifInterface.TAG_ORIENTATION),
                        readExif(jpeg = rotated).getAttribute(ExifInterface.TAG_ORIENTATION),
                    )
                }
            }
        }
    }

    @Test
    fun findJpegRotation_orientationPresent_changesNothingElse() {
        val exif = exif(entries = listOf(makeEntry, orientationEntry(6), unknownEntry))
        val jpeg = jpeg(jfif, exif)

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertArrayEquals(
            jpeg(jfif, exif(entries = listOf(makeEntry, orientationEntry(3), unknownEntry))),
            rotated,
        )
    }

    @Test
    fun findJpegRotation_orientationOutOfRange_startsFromNormal() {
        val jpeg = jpeg(exif(entries = listOf(orientationEntry(0))))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_orientationStoredAsLong_turnsIt() {
        val longOrientation = Entry(tag = 0x0112, type = 4, count = 1) { putInt(6) }
        val jpeg = jpeg(exif(entries = listOf(longOrientation)))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_noExif_addsItAfterJfif() {
        val jpeg = jpeg(jfif, comment)

        val rotated = rotate(jpeg = jpeg, degrees = 270)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, readOrientation(jpeg = rotated))
        val beforeExif = START_OF_IMAGE + jfif
        val afterExif = comment + PICTURE
        assertArrayEquals(beforeExif, rotated.copyOf(newSize = beforeExif.size))
        assertArrayEquals(afterExif, rotated.takeLast(afterExif.size).toByteArray())
    }

    @Test
    fun findJpegRotation_exifWithoutOrientation_addsIt() {
        val jpeg = jpeg(exif(entries = listOf(makeEntry, unknownEntry)))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_exifWithoutOrientation_keepsOtherTags() {
        val jpeg = jpeg(exif(entries = listOf(makeEntry, unknownEntry)))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals("GOS", readExif(jpeg = rotated).getAttribute(ExifInterface.TAG_MAKE))
        assertArrayEquals(
            listOf(0x010F, 0x0112, 0x9C9B).toIntArray(),
            readMainDirectoryTags(jpeg = rotated),
        )
    }

    @Test
    fun findJpegRotation_exifWithoutOrientation_keepsDataAtItsOffset() {
        val makerNote = "maker note".toByteArray()
        val jpeg = jpeg(exif(entries = listOf(makeEntry), data = makerNote))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(
            indexOf(part = makerNote, whole = jpeg),
            indexOf(part = makerNote, whole = rotated),
        )
    }

    @Test
    fun findJpegRotation_exifWithoutOrientation_keepsThumbnailDirectory() {
        val jpeg = jpeg(exif(entries = listOf(makeEntry), nextDirectoryOffset = 1234))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(1234, readNextDirectoryOffset(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_exifOfOddLength_startsDirectoryAtEvenOffset() {
        val jpeg = jpeg(exif(entries = listOf(makeEntry), data = ByteArray(1)))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(0, readMainDirectoryOffset(jpeg = rotated) % 2)
    }

    @Test
    fun findJpegRotation_damagedExif_addsReadableExifBeforeIt() {
        val damagedExif = segment(marker = 0xE1, payload = EXIF_SIGNATURE + ByteArray(40) { 0x55 })
        val jpeg = jpeg(damagedExif)

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_orientationInCutOffDirectory_turnsIt() {
        val entries = listOf(makeEntry, orientationEntry(6))
        val jpeg = jpeg(exif(entries = entries, declaredEntryCount = 100))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_cutOffDirectoryWithoutOrientation_keepsReadableTags() {
        val jpeg = jpeg(exif(entries = listOf(makeEntry), declaredEntryCount = 100))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, readOrientation(jpeg = rotated))
        assertArrayEquals(intArrayOf(0x010F, 0x0112), readMainDirectoryTags(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_exifWithoutDirectory_addsIt() {
        val header = byteArrayOf(0x49, 0x49, 42, 0, 8, 0, 0, 0)
        val jpeg = jpeg(segment(marker = 0xE1, payload = EXIF_SIGNATURE + header))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_strayByteBetweenSegments_fails() {
        val strayByte = byteArrayOf(0x12)

        assertThrows(IOException::class.java) {
            rotate(jpeg = jpeg(jfif, strayByte, exif(entries = listOf(orientationEntry(1)))), degrees = 90)
        }
    }

    @Test
    fun findJpegRotation_fillBytesBeforeMarker_skipsThem() {
        val fillBytes = ByteArray(3) { 0xFF.toByte() }
        val jpeg = jpeg(fillBytes, exif(entries = listOf(orientationEntry(6))))

        val rotated = rotate(jpeg = jpeg, degrees = 90)

        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, readOrientation(jpeg = rotated))
    }

    @Test
    fun findJpegRotation_exifWithoutRoom_fails() {
        val fullExif = exif(entries = listOf(makeEntry), data = ByteArray(65_480))

        assertThrows(IOException::class.java) {
            rotate(jpeg = jpeg(fullExif), degrees = 90)
        }
    }

    @Test
    fun findJpegRotation_notJpeg_fails() {
        assertThrows(IOException::class.java) {
            rotate(jpeg = "not a picture".toByteArray(), degrees = 90)
        }
    }

    @Test
    fun findJpegRotation_cutOffBeforePicture_fails() {
        assertThrows(IOException::class.java) {
            rotate(jpeg = START_OF_IMAGE + jfif, degrees = 90)
        }
    }

    @Test
    fun keepsFileSize_orientationPresent_isTrue() {
        val jpeg = jpeg(exif(entries = listOf(orientationEntry(1))))

        val edit = writeFile(jpeg = jpeg).inputStream().use { input ->
            findJpegRotation(jpeg = input.channel, degrees = 90)
        }

        assertTrue(edit.keepsFileSize)
    }

    private fun rotate(jpeg: ByteArray, degrees: Int): ByteArray {
        return writeFile(jpeg = jpeg).inputStream().use { input ->
            val edit = findJpegRotation(jpeg = input.channel, degrees = degrees)
            ByteArrayOutputStream()
                .also { output -> edit.copyEdited(jpeg = input, destination = output) }
                .toByteArray()
        }
    }

    private fun readOrientation(jpeg: ByteArray): Int {
        return readExif(jpeg = jpeg).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1)
    }

    private fun readExif(jpeg: ByteArray): ExifInterface {
        return ExifInterface(writeFile(jpeg = jpeg))
    }

    private fun writeFile(jpeg: ByteArray): File {
        return temporaryFolder.newFile().apply { writeBytes(jpeg) }
    }

    private fun readMainDirectoryTags(jpeg: ByteArray): IntArray {
        val directory = mainDirectory(jpeg = jpeg)
        return IntArray(directory.getShort(0).toInt()) { index ->
            directory.getShort(2 + index * 12).toInt() and 0xFFFF
        }
    }

    private fun readNextDirectoryOffset(jpeg: ByteArray): Int {
        val directory = mainDirectory(jpeg = jpeg)
        return directory.getInt(2 + directory.getShort(0) * 12)
    }

    private fun mainDirectory(jpeg: ByteArray): ByteBuffer {
        val directoryOffset = findTiffOffset(jpeg = jpeg) + readMainDirectoryOffset(jpeg = jpeg)
        val directory = jpeg.copyOfRange(fromIndex = directoryOffset, toIndex = jpeg.size)
        return ByteBuffer.wrap(directory).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun readMainDirectoryOffset(jpeg: ByteArray): Int {
        return ByteBuffer.wrap(jpeg)
            .order(ByteOrder.LITTLE_ENDIAN)
            .getInt(findTiffOffset(jpeg = jpeg) + 4)
    }

    private fun findTiffOffset(jpeg: ByteArray): Int {
        return indexOf(part = EXIF_SIGNATURE, whole = jpeg) + EXIF_SIGNATURE.size
    }

    private fun indexOf(part: ByteArray, whole: ByteArray): Int {
        return whole.toString(Charsets.ISO_8859_1).indexOf(part.toString(Charsets.ISO_8859_1))
    }

    private fun jpeg(vararg segments: ByteArray): ByteArray {
        return START_OF_IMAGE + segments.fold(ByteArray(0), ByteArray::plus) + PICTURE
    }

    private fun exif(
        order: ByteOrder = ByteOrder.LITTLE_ENDIAN,
        entries: List<Entry>,
        declaredEntryCount: Int = entries.size,
        nextDirectoryOffset: Int = 0,
        data: ByteArray = ByteArray(0),
    ): ByteArray {
        val tiff = ByteBuffer.allocate(8 + 2 + entries.size * 12 + 4 + data.size).order(order)
        val byteOrderMark: Short = when (order) {
            ByteOrder.LITTLE_ENDIAN -> 0x4949
            else -> 0x4D4D
        }
        tiff.putShort(byteOrderMark).putShort(42).putInt(8).putShort(declaredEntryCount.toShort())
        for (entry in entries) {
            tiff.putShort(entry.tag.toShort()).putShort(entry.type).putInt(entry.count)
            val nextEntryOffset = tiff.position() + 4
            entry.putValue(tiff)
            tiff.position(nextEntryOffset)
        }
        tiff.putInt(nextDirectoryOffset).put(data)
        return segment(marker = 0xE1, payload = EXIF_SIGNATURE + tiff.array())
    }

    private fun orientationEntry(orientation: Int): Entry {
        return Entry(tag = 0x0112, type = 3, count = 1) { putShort(orientation.toShort()) }
    }

    private class Entry(
        val tag: Int,
        val type: Short,
        val count: Int,
        val putValue: ByteBuffer.() -> Unit,
    )

    private companion object {
        private val EXIF_SIGNATURE = "Exif\u0000\u0000".toByteArray()
        private val START_OF_IMAGE = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        private val PICTURE = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2, 1, 2, 3, 4, 5) +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        private val jfif = segment(marker = 0xE0, payload = "JFIF\u0000".toByteArray() + ByteArray(9))
        private val comment = segment(marker = 0xFE, payload = "comment".toByteArray())
        private val makeEntry = Entry(tag = 0x010F, type = 2, count = 4) { put("GOS\u0000".toByteArray()) }

        /** XPTitle, a tag that ExifInterface does not know. */
        private val unknownEntry = Entry(tag = 0x9C9B, type = 1, count = 4) { put(byteArrayOf(72, 0, 0, 0)) }

        private fun segment(marker: Int, payload: ByteArray): ByteArray {
            return ByteBuffer.allocate(4 + payload.size)
                .put(0xFF.toByte())
                .put(marker.toByte())
                .putShort((2 + payload.size).toShort())
                .put(payload)
                .array()
        }
    }
}
