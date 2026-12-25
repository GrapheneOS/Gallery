package com.dot.gallery.core.metadata

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Bitmap.CompressFormat
import androidx.exifinterface.media.ExifInterface
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.TimeZone
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CAPTURE_DATE = "2024:05:06 07:08:09"

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class CaptureDetailsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** [CAPTURE_DATE] in a time zone two hours ahead of UTC. */
    private val takenTimestamp = Instant.parse("2024-05-06T05:08:09Z").toEpochMilli()

    @Test
    fun readCaptureDetails_photo_returnsOnlyWhatStaysTrueAfterEditing() {
        val details = readCaptureDetails(
            image = photo(
                main = listOf(
                    textField(tag = 0x010F, text = "Canon"),
                    shortField(tag = 0x0112, value = ORIENTATION_ROTATED, order = ByteOrder.BIG_ENDIAN),
                    textField(tag = 0x013B, text = "$AUTHOR\nLondon"),
                ),
                exif = listOf(
                    rationalField(tag = 0x829A, 1, 125),
                    textField(tag = 0x9003, text = CAPTURE_DATE),
                    opaqueField(tag = 0x927C, text = "maker note $PLACE"),
                    textField(tag = 0xA431, text = "serial of $AUTHOR"),
                ),
                gps = listOf(
                    textField(tag = 0x0001, text = "N"),
                    rationalField(tag = 0x0002, 47, 1, 22, 1, 12, 1),
                    textField(tag = 0x0003, text = "E"),
                    rationalField(tag = 0x0004, 8, 1, 32, 1, 24, 1),
                ),
            ).inputStream(),
        )

        val expected = mapOf(
            ExifInterface.TAG_MAKE to "Canon",
            ExifInterface.TAG_ARTIST to "$AUTHOR\nLondon",
            ExifInterface.TAG_EXPOSURE_TIME to "1/125",
            ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE,
            ExifInterface.TAG_GPS_LATITUDE to "47/1,22/1,12/1",
            ExifInterface.TAG_GPS_LATITUDE_REF to "N",
            ExifInterface.TAG_GPS_LONGITUDE to "8/1,32/1,24/1",
            ExifInterface.TAG_GPS_LONGITUDE_REF to "E",
        )
        assertEquals(expected, details)
    }

    @Test
    fun readCaptureDetails_locationHiddenByMediaStore_leavesItOut() {
        val details = readCaptureDetails(
            image = photo(
                main = listOf(textField(tag = 0x010F, text = "Canon")),
                gps = listOf(
                    textField(tag = 0x0001, text = "\u0000"),
                    rationalField(tag = 0x0002, 0, 0, 0, 0, 0, 0),
                    textField(tag = 0x0003, text = "\u0000"),
                    rationalField(tag = 0x0004, 0, 0, 0, 0, 0, 0),
                ),
            ).inputStream(),
        )

        assertEquals(mapOf(ExifInterface.TAG_MAKE to "Canon"), details)
    }

    @Test
    fun readCaptureDetails_heic_returnsThem() {
        val details = readCaptureDetails(
            image = heic(
                tiff = tiff(
                    order = ByteOrder.LITTLE_ENDIAN,
                    main = listOf(textField(tag = 0x010F, text = "Apple")),
                    exif = listOf(textField(tag = 0x9003, text = CAPTURE_DATE)),
                    gps = emptyList(),
                ),
            ).inputStream(),
        )

        val expected = mapOf(
            ExifInterface.TAG_MAKE to "Apple",
            ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE,
        )
        assertEquals(expected, details)
    }

    @Test
    fun readCaptureDetails_numberOfUnexpectedType_returnsIt() {
        val signedExposure = TiffField(
            tag = 0x829A,
            type = 10,
            count = 1,
            value = intBytes(value = 1) + intBytes(value = 2635),
        )

        val details = readCaptureDetails(
            image = photo(main = emptyList(), exif = listOf(signedExposure)).inputStream(),
        )

        assertEquals(mapOf(ExifInterface.TAG_EXPOSURE_TIME to "1/2635"), details)
    }

    @Test
    fun readCaptureDetails_longText_leavesItOut() {
        val description = textField(tag = 0x010E, text = "x".repeat(n = 5_000))
        val make = textField(tag = 0x010F, text = "Canon")

        val details = readCaptureDetails(image = photo(main = listOf(description, make)).inputStream())

        assertEquals(mapOf(ExifInterface.TAG_MAKE to "Canon"), details)
    }

    @Test
    fun readCaptureDetails_nonAsciiText_leavesItOut() {
        val make = textField(tag = 0x010F, text = "Canon")
        val artist = textField(tag = 0x013B, text = "Ада Лавлейс")

        val details = readCaptureDetails(image = photo(main = listOf(make, artist)).inputStream())

        assertEquals(mapOf(ExifInterface.TAG_MAKE to "Canon"), details)
    }

    @Test
    fun readCaptureDetails_undefinedNumber_leavesItOut() {
        val undefinedDistance = rationalField(tag = 0x9206, 0, 0)
        val exposure = rationalField(tag = 0x829A, 1, 125)

        val details = readCaptureDetails(
            image = photo(main = emptyList(), exif = listOf(exposure, undefinedDistance)).inputStream(),
        )

        assertEquals(mapOf(ExifInterface.TAG_EXPOSURE_TIME to "1/125"), details)
    }

    @Test
    fun readCaptureDetails_imageWithoutMetadata_returnsNothing() {
        assertTrue(readCaptureDetails(image = jpeg().inputStream()).isEmpty())
    }

    @Test
    fun writeCaptureDetails_everyFormat_addsThemWithUprightOrientationAndNewSize() {
        val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        val formats = listOf(
            CompressFormat.JPEG,
            CompressFormat.PNG,
            CompressFormat.WEBP_LOSSY,
            CompressFormat.WEBP_LOSSLESS,
        )
        for (format in formats) {
            val image = temporaryFolder.newFile()
            image.outputStream().use { output -> check(bitmap.compress(format, 90, output)) }

            writeCaptureDetails(
                image = image,
                details = mapOf(
                    ExifInterface.TAG_MAKE to "Canon",
                    ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE,
                    ExifInterface.TAG_EXPOSURE_TIME to "1/125",
                    ExifInterface.TAG_GPS_LATITUDE to "47/1,22/1,12/1",
                    ExifInterface.TAG_GPS_LATITUDE_REF to "N",
                    ExifInterface.TAG_GPS_LONGITUDE to "8/1,32/1,24/1",
                    ExifInterface.TAG_GPS_LONGITUDE_REF to "E",
                ),
                width = 8,
                height = 4,
            )

            val directories = readDirectories(image = image.readBytes())
            val main = directories.filterIsInstance<ExifIFD0Directory>().single()
            val exif = directories.filterIsInstance<ExifSubIFDDirectory>().single()
            val location = directories.filterIsInstance<GpsDirectory>().single().geoLocation
            assertEquals("$format", "Canon", main.getString(ExifIFD0Directory.TAG_MAKE))
            assertEquals("$format", 1, main.getInt(ExifIFD0Directory.TAG_ORIENTATION))
            assertEquals("$format", 8, main.getInt(ExifIFD0Directory.TAG_IMAGE_WIDTH))
            assertEquals("$format", 4, main.getInt(ExifIFD0Directory.TAG_IMAGE_HEIGHT))
            assertEquals("$format", CAPTURE_DATE, exif.getString(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL))
            assertEquals("$format", "1/125", exif.getString(ExifSubIFDDirectory.TAG_EXPOSURE_TIME))
            assertEquals("$format", 8, exif.getInt(ExifSubIFDDirectory.TAG_EXIF_IMAGE_WIDTH))
            assertEquals("$format", 4, exif.getInt(ExifSubIFDDirectory.TAG_EXIF_IMAGE_HEIGHT))
            assertEquals("$format", 47.37, location.latitude, 0.0001)
            assertEquals("$format", 8.54, location.longitude, 0.0001)
        }
    }

    /** ExifInterface converts these tags itself, and loops forever for some of the values. */
    @Test
    fun writeCaptureDetails_numbersNearZero_leavesThemOut() {
        val tags = listOf(
            ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_SUBJECT_DISTANCE,
        )
        for (number in listOf("1.0E-7", "1.0E-30", "-1.0E-30", " 1e-30f ", "0x1p-100", "NaN")) {
            val image = temporaryFolder.newFile()
            image.writeBytes(jpeg())
            val writing = thread(isDaemon = true) {
                writeCaptureDetails(
                    image = image,
                    details = tags.associateWith { number } + (ExifInterface.TAG_MAKE to "Canon"),
                    width = 8,
                    height = 4,
                )
            }

            writing.join(10_000)

            assertFalse("$number never ends", writing.isAlive)
            val saved = readCaptureDetails(image = image.inputStream())
            assertEquals(number, "Canon", saved[ExifInterface.TAG_MAKE])
            assertTrue(number, tags.none { tag -> tag in saved })
        }
    }

    @Test
    fun writeCaptureDetails_dateInUnusualFormat_leavesOutTimeZone() {
        val image = temporaryFolder.newFile()
        image.writeBytes(jpeg())

        writeCaptureDetails(
            image = image,
            details = mapOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to "2024:05:06 7:08:09",
                ExifInterface.TAG_OFFSET_TIME_ORIGINAL to "+02:00",
            ),
            width = 8,
            height = 4,
        )

        val saved = readCaptureDetails(image = image.inputStream())
        assertFalse(ExifInterface.TAG_OFFSET_TIME_ORIGINAL in saved)
    }

    @Test
    fun writeCaptureDetails_ordinaryDecimals_keepsThem() {
        val image = temporaryFolder.newFile()
        image.writeBytes(jpeg())

        writeCaptureDetails(
            image = image,
            details = mapOf(ExifInterface.TAG_EXPOSURE_TIME to "0.008", ExifInterface.TAG_F_NUMBER to "1.8"),
            width = 8,
            height = 4,
        )

        val saved = readCaptureDetails(image = image.inputStream())
        assertEquals("1/125", saved[ExifInterface.TAG_EXPOSURE_TIME])
        assertEquals("9/5", saved[ExifInterface.TAG_F_NUMBER])
    }

    @Test
    fun addMissingTimeZone_dateFromFileName_addsExistingTimeZone() {
        val details = addMissingTimeZone(
            details = mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE),
            takenTimestamp = Instant.parse("2024-05-06T05:08:49Z").toEpochMilli(),
        )

        assertEquals("+02:00", details[ExifInterface.TAG_OFFSET_TIME_ORIGINAL])
    }

    @Test
    fun addMissingTimeZone_yearOutOfRange_addsNothing() {
        for (year in listOf("+999999999", "-999999999", "+12024", "-0001")) {
            val details = mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to "$year:01:01 00:00:00")

            val result = addMissingTimeZone(details = details, takenTimestamp = takenTimestamp)

            assertEquals(year, details, result)
        }
    }

    @Test
    fun addMissingTimeZone_dateKnownToMediaStore_addsDifferenceToUtc() {
        val expectedOffsets = mapOf(
            "2024-05-06T07:08:09.500Z" to "+00:00",
            "2024-05-06T05:08:09.500Z" to "+02:00",
            "2024-05-06T10:38:09.500Z" to "-03:30",
        )
        for ((takenTime, expectedOffset) in expectedOffsets) {
            val details = addMissingTimeZone(
                details = mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE),
                takenTimestamp = Instant.parse(takenTime).toEpochMilli(),
            )

            assertEquals(takenTime, expectedOffset, details[ExifInterface.TAG_OFFSET_TIME_ORIGINAL])
        }
    }

    @Test
    fun addMissingTimeZone_noPossibleDateInMediaStore_usesTimeZoneOfDevice() {
        val dayLater = Instant.parse("2024-05-07T03:08:09Z").toEpochMilli()
        val defaultTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        try {
            for (takenTimestamp in listOf(null, 0L, dayLater)) {
                val details = addMissingTimeZone(
                    details = mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE),
                    takenTimestamp = takenTimestamp,
                )

                assertEquals("$takenTimestamp", "+01:00", details[ExifInterface.TAG_OFFSET_TIME_ORIGINAL])
            }
        } finally {
            TimeZone.setDefault(defaultTimeZone)
        }
    }

    @Test
    fun addMissingTimeZone_timeZoneFromCamera_keepsIt() {
        val details = mapOf(
            ExifInterface.TAG_DATETIME_ORIGINAL to CAPTURE_DATE,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL to "+09:00",
        )

        assertEquals(details, addMissingTimeZone(details = details, takenTimestamp = takenTimestamp))
    }

    @Test
    fun addMissingTimeZone_unknownDate_addsNothing() {
        val details = mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to "    :  :     :  :  ")

        assertEquals(details, addMissingTimeZone(details = details, takenTimestamp = takenTimestamp))
    }

    @Test
    fun addMissingTimeZone_noDate_addsNothing() {
        val details = mapOf(ExifInterface.TAG_MAKE to "Canon")

        assertEquals(details, addMissingTimeZone(details = details, takenTimestamp = takenTimestamp))
    }

    private fun photo(
        main: List<TiffField>,
        exif: List<TiffField> = emptyList(),
        gps: List<TiffField> = emptyList(),
    ): ByteArray {
        return jpeg(exifSegment(tiff = tiff(order = ByteOrder.BIG_ENDIAN, main = main, exif = exif, gps = gps)))
    }

    private fun rationalField(tag: Int, vararg numbers: Int): TiffField {
        val value = ByteBuffer.allocate(numbers.size * Int.SIZE_BYTES)
        numbers.forEach { number -> value.putInt(number) }
        return TiffField(tag = tag, type = 5, count = numbers.size / 2, value = value.array())
    }
}
