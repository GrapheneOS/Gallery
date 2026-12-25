package com.dot.gallery.core.metadata

import androidx.exifinterface.media.ExifInterface
import com.drew.imaging.ImageMetadataReader
import com.drew.imaging.ImageProcessingException
import com.drew.lang.Rational
import com.drew.metadata.Directory
import com.drew.metadata.StringValue
import com.drew.metadata.exif.ExifDirectoryBase
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoField
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Keeps the reply of the isolated process within the size that Binder can carry. */
private const val MAX_VALUE_LENGTH = 4_000

/** Far below any real camera setting. */
private const val MIN_NUMBER = 0.000_001

/** The largest offset that readers of [ExifInterface.TAG_OFFSET_TIME_ORIGINAL] accept. */
private val maxOffset = 14.hours

/** Time zones in use today differ from UTC by a multiple of this. */
private val offsetStep = 15.minutes

/** "uuuu" would also accept a longer year with a sign, which [ExifInterface] does not write. */
private val captureDateFormat = DateTimeFormatterBuilder()
    .appendValue(ChronoField.YEAR, 4)
    .appendPattern(":MM:dd HH:mm:ss")
    .toFormatter()
private val offsetFormat = DateTimeFormatter.ofPattern("xxx")

/** What [ExifInterface] calls a tag, and the number of the same tag for metadata-extractor. */
private val captureTags = mapOf(
    ExifInterface.TAG_ARTIST to ExifDirectoryBase.TAG_ARTIST,
    ExifInterface.TAG_CAMERA_OWNER_NAME to ExifDirectoryBase.TAG_CAMERA_OWNER_NAME,
    ExifInterface.TAG_COPYRIGHT to ExifDirectoryBase.TAG_COPYRIGHT,
    ExifInterface.TAG_IMAGE_DESCRIPTION to ExifDirectoryBase.TAG_IMAGE_DESCRIPTION,

    ExifInterface.TAG_DATETIME to ExifDirectoryBase.TAG_DATETIME,
    ExifInterface.TAG_DATETIME_DIGITIZED to ExifDirectoryBase.TAG_DATETIME_DIGITIZED,
    ExifInterface.TAG_DATETIME_ORIGINAL to ExifDirectoryBase.TAG_DATETIME_ORIGINAL,
    ExifInterface.TAG_OFFSET_TIME to ExifDirectoryBase.TAG_TIME_ZONE,
    ExifInterface.TAG_OFFSET_TIME_DIGITIZED to ExifDirectoryBase.TAG_TIME_ZONE_DIGITIZED,
    ExifInterface.TAG_OFFSET_TIME_ORIGINAL to ExifDirectoryBase.TAG_TIME_ZONE_ORIGINAL,
    ExifInterface.TAG_SUBSEC_TIME to ExifDirectoryBase.TAG_SUBSECOND_TIME,
    ExifInterface.TAG_SUBSEC_TIME_DIGITIZED to ExifDirectoryBase.TAG_SUBSECOND_TIME_DIGITIZED,
    ExifInterface.TAG_SUBSEC_TIME_ORIGINAL to ExifDirectoryBase.TAG_SUBSECOND_TIME_ORIGINAL,

    ExifInterface.TAG_APERTURE_VALUE to ExifDirectoryBase.TAG_APERTURE,
    ExifInterface.TAG_BRIGHTNESS_VALUE to ExifDirectoryBase.TAG_BRIGHTNESS_VALUE,
    ExifInterface.TAG_DIGITAL_ZOOM_RATIO to ExifDirectoryBase.TAG_DIGITAL_ZOOM_RATIO,
    ExifInterface.TAG_EXPOSURE_BIAS_VALUE to ExifDirectoryBase.TAG_EXPOSURE_BIAS,
    ExifInterface.TAG_EXPOSURE_MODE to ExifDirectoryBase.TAG_EXPOSURE_MODE,
    ExifInterface.TAG_EXPOSURE_PROGRAM to ExifDirectoryBase.TAG_EXPOSURE_PROGRAM,
    ExifInterface.TAG_EXPOSURE_TIME to ExifDirectoryBase.TAG_EXPOSURE_TIME,
    ExifInterface.TAG_FLASH to ExifDirectoryBase.TAG_FLASH,
    ExifInterface.TAG_FOCAL_LENGTH to ExifDirectoryBase.TAG_FOCAL_LENGTH,
    ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM to ExifDirectoryBase.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH,
    ExifInterface.TAG_F_NUMBER to ExifDirectoryBase.TAG_FNUMBER,
    ExifInterface.TAG_LENS_MAKE to ExifDirectoryBase.TAG_LENS_MAKE,
    ExifInterface.TAG_LENS_MODEL to ExifDirectoryBase.TAG_LENS_MODEL,
    ExifInterface.TAG_LENS_SPECIFICATION to ExifDirectoryBase.TAG_LENS_SPECIFICATION,
    ExifInterface.TAG_LIGHT_SOURCE to ExifDirectoryBase.TAG_WHITE_BALANCE,
    ExifInterface.TAG_MAKE to ExifDirectoryBase.TAG_MAKE,
    ExifInterface.TAG_MAX_APERTURE_VALUE to ExifDirectoryBase.TAG_MAX_APERTURE,
    ExifInterface.TAG_METERING_MODE to ExifDirectoryBase.TAG_METERING_MODE,
    ExifInterface.TAG_MODEL to ExifDirectoryBase.TAG_MODEL,
    ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY to ExifDirectoryBase.TAG_ISO_EQUIVALENT,
    ExifInterface.TAG_SCENE_CAPTURE_TYPE to ExifDirectoryBase.TAG_SCENE_CAPTURE_TYPE,
    ExifInterface.TAG_SHUTTER_SPEED_VALUE to ExifDirectoryBase.TAG_SHUTTER_SPEED,
    ExifInterface.TAG_SUBJECT_DISTANCE to ExifDirectoryBase.TAG_SUBJECT_DISTANCE,
    ExifInterface.TAG_WHITE_BALANCE to ExifDirectoryBase.TAG_WHITE_BALANCE_MODE,
)

private val locationTags = mapOf(
    ExifInterface.TAG_GPS_ALTITUDE to GpsDirectory.TAG_ALTITUDE,
    ExifInterface.TAG_GPS_ALTITUDE_REF to GpsDirectory.TAG_ALTITUDE_REF,
    ExifInterface.TAG_GPS_H_POSITIONING_ERROR to GpsDirectory.TAG_H_POSITIONING_ERROR,
    ExifInterface.TAG_GPS_IMG_DIRECTION to GpsDirectory.TAG_IMG_DIRECTION,
    ExifInterface.TAG_GPS_IMG_DIRECTION_REF to GpsDirectory.TAG_IMG_DIRECTION_REF,
    ExifInterface.TAG_GPS_LATITUDE to GpsDirectory.TAG_LATITUDE,
    ExifInterface.TAG_GPS_LATITUDE_REF to GpsDirectory.TAG_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE to GpsDirectory.TAG_LONGITUDE,
    ExifInterface.TAG_GPS_LONGITUDE_REF to GpsDirectory.TAG_LONGITUDE_REF,
)

/**
 * EXIF tags that stay true after a photo is edited: when, where and how it was taken, who made it
 * and what it shows.
 *
 * Thumbnails, maker notes and XMP are left out on purpose: they can hold the picture as it was
 * before someone cropped or painted over a part of it.
 */
internal val captureDetailTags = captureTags.keys + locationTags.keys

/**
 * Returns the values of [captureDetailTags] that [image] has, as [ExifInterface] writes them.
 *
 * [ExifInterface] itself can't read them: it drops numbers of an unexpected type, which some phones
 * write, and reads HEIC images with a system service that isolated processes can't reach.
 *
 * @throws ImageProcessingException when the format is unknown or the image is damaged
 */
internal fun readCaptureDetails(image: InputStream): Map<String, String> {
    val directories = ImageMetadataReader.readMetadata(image).directories
    val captureDirectories = directories.filter { directory ->
        directory is ExifIFD0Directory || directory is ExifSubIFDDirectory
    }
    // Without the permission to read it, MediaStore replaces the location with zeros.
    val locationDirectories = directories
        .filterIsInstance<GpsDirectory>()
        .filter { directory -> directory.geoLocation?.isZero == false }

    return readValues(directories = captureDirectories, tags = captureTags) +
            readValues(directories = locationDirectories, tags = locationTags)
}

private fun readValues(directories: List<Directory>, tags: Map<String, Int>): Map<String, String> {
    return tags
        .mapNotNull { (name, number) ->
            directories
                .firstNotNullOfOrNull { directory -> directory.getObject(number) }
                // ExifInterface would write the undefined "0/0" as zero.
                ?.takeUnless { value -> value is Rational && value.denominator == 0L }
                ?.let { value -> formatValue(value = value) }
                ?.takeIf { text -> text.length <= MAX_VALUE_LENGTH }
                ?.let { text -> name to text }
        }
        .toMap()
}

private fun formatValue(value: Any): String? {
    return when (value) {
        is StringValue -> {
            // ExifInterface can only write ASCII, and replaces the rest with question marks.
            val isAscii = value.bytes.all { byte -> byte > 0 }
            String(value.bytes, Charsets.US_ASCII).takeIf { text -> isAscii && text.isNotEmpty() }
        }

        is Rational -> "${value.numerator}/${value.denominator}"

        is Array<*> -> {
            value.filterNotNull().joinToString(separator = ",") { item -> formatValue(value = item).orEmpty() }
        }

        is IntArray -> value.joinToString(separator = ",")
        is Number -> value.toString()
        else -> null
    }
}

/**
 * Adds [details] to [image], a JPEG, PNG or WebP file of [width] by [height] upright pixels.
 *
 * @throws IOException when the details could not be added; the file can then be damaged
 */
internal fun writeCaptureDetails(
    image: File,
    details: Map<String, String>,
    width: Int,
    height: Int,
) {
    val exif = ExifInterface(image)
    for ((tag, value) in details) {
        if (isConvertible(value = value)) {
            exif.setAttribute(tag, value)
        }
    }
    if (!exif.hasAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)) {
        // ExifInterface skips dates in an unusual format, and MediaStore shows a time zone without a date as 1969.
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, null)
    }
    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
    for (tag in listOf(ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_PIXEL_X_DIMENSION)) {
        exif.setAttribute(tag, width.toString())
    }
    for (tag in listOf(ExifInterface.TAG_IMAGE_LENGTH, ExifInterface.TAG_PIXEL_Y_DIMENSION)) {
        exif.setAttribute(tag, height.toString())
    }
    exif.saveAttributes()
}

/** [ExifInterface] never finishes converting a number as close to zero as 1.0E-30, and writes NaN as zero. */
private fun isConvertible(value: String): Boolean {
    val number = value.toDoubleOrNull() ?: return true
    return number == 0.0 || abs(number) >= MIN_NUMBER
}

/**
 * Adds the time zone of the capture date when the camera did not write it.
 *
 * MediaStore then guesses it from the modification time, which only works for untouched files: a
 * photo saved again would lose its date. [takenTimestamp] is what MediaStore found for the original,
 * or else the date in its file name, which can be a few seconds off.
 *
 * The copy keeps the date that the original has in MediaStore, even when that guess is wrong because
 * the original was changed a few hours after the capture: nothing in the file tells them apart.
 * Without a possible guess, the photo is assumed to be taken in the time zone of the device.
 */
internal fun addMissingTimeZone(
    details: Map<String, String>,
    takenTimestamp: Long?,
): Map<String, String> {
    val captureDate = details[ExifInterface.TAG_DATETIME_ORIGINAL]
    if (captureDate == null || ExifInterface.TAG_OFFSET_TIME_ORIGINAL in details) {
        return details
    }

    val localTime = try {
        LocalDateTime.parse(captureDate, captureDateFormat)
    } catch (_: DateTimeParseException) {
        return details
    }
    val offset = takenTimestamp?.let { timestamp -> findOffset(localTime = localTime, timestamp = timestamp) }
        ?: localTime.atZone(ZoneId.systemDefault()).offset
    return details + (ExifInterface.TAG_OFFSET_TIME_ORIGINAL to offsetFormat.format(offset))
}

/** Returns null when the two are further apart than a time zone can be from UTC. */
private fun findOffset(localTime: LocalDateTime, timestamp: Long): ZoneOffset? {
    val difference = localTime.toEpochSecond(ZoneOffset.UTC).seconds - timestamp.milliseconds
    val offset = offsetStep * (difference / offsetStep).roundToInt()
    return when {
        offset.absoluteValue > maxOffset -> null
        else -> ZoneOffset.ofTotalSeconds(offset.inWholeSeconds.toInt())
    }
}
