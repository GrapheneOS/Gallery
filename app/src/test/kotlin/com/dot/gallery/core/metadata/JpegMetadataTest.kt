package com.dot.gallery.core.metadata

import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import java.io.IOException
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class JpegMetadataTest {

    @Test
    fun removeAll_everyKindOfMetadata_leavesOrientationAndColourProfile() {
        val profile = jpegSegment(marker = 0xE2, payload = "ICC_PROFILE\u0000\u0001\u0001colours".toByteArray())
        val adobe = jpegSegment(marker = 0xEE, payload = "Adobe".toByteArray() + ByteArray(7))
        val source = jpeg(
            exifSegment(tiff = privateExif()),
            xmpSegment(packet = xmp(properties = XMP_AUTHOR + XMP_PLACE)),
            photoshopSegment(iptcDataset(number = 120, text = AUTHOR)),
            profile,
            jpegSegment(marker = 0xE5, payload = "vendor $AUTHOR".toByteArray()),
            adobe,
            jpegSegment(marker = 0xFE, payload = "comment by $AUTHOR".toByteArray()),
        ) + "vendor trailer $AUTHOR".toByteArray()

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(jpeg(exifSegment(tiff = orientationExif), profile, adobe), cleaned)
    }

    @Test
    fun removeAll_jfifThumbnail_keepsHeaderWithoutThumbnail() {
        val header = "JFIF\u0000".toByteArray() + byteArrayOf(1, 2, 1, 0, 72, 0, 72)
        val source = jpeg(
            jpegSegment(marker = 0xE0, payload = header + byteArrayOf(1, 1, 9, 9, 9)),
            jpegSegment(marker = 0xE0, payload = "JFXX\u0000thumbnail".toByteArray()),
        )

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(
            jpeg(jpegSegment(marker = 0xE0, payload = header + byteArrayOf(0, 0))),
            cleaned,
        )
    }

    @Test
    fun removeLocation_placeInEveryBlock_keepsOnlyOtherMetadata() {
        val source = jpeg(
            exifSegment(tiff = privateExif()),
            xmpSegment(packet = xmp(properties = XMP_AUTHOR + XMP_PLACE)),
            photoshopSegment(
                iptcDataset(number = 90, text = PLACE) + iptcDataset(number = 80, text = AUTHOR),
            ),
        )

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        val directories = readDirectories(image = cleaned)
        assertFalse(cleaned.contains(text = PLACE))
        assertTrue(directories.none { it is GpsDirectory })
        assertEquals(
            listOf("Canon", AUTHOR, "2024:05:06 07:08:09", "serial of $AUTHOR"),
            listOf(
                directories.filterIsInstance<ExifIFD0Directory>().single().getString(0x010F),
                directories.filterIsInstance<ExifIFD0Directory>().single().getString(0x013B),
                directories.filterIsInstance<ExifSubIFDDirectory>().single().getString(0x9003),
                directories.filterIsInstance<ExifSubIFDDirectory>().single().getString(0xA431),
            ),
        )
        assertTrue(cleaned.contains(text = "<dc:source>$AUTHOR") || cleaned.contains(text = "dc:source=\"$AUTHOR"))
        assertTrue(cleaned.contains(text = String(iptcDataset(number = 80, text = AUTHOR))))
    }

    @Test
    fun removeLocation_nothingAboutPlace_returnsSameBytes() {
        val source = jpeg(
            xmpSegment(packet = xmp(properties = XMP_AUTHOR)),
            photoshopSegment(iptcDataset(number = 80, text = AUTHOR)),
            jpegSegment(marker = 0xFE, payload = "comment".toByteArray()),
        )

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(source, cleaned)
    }

    @Test
    fun removeLocation_placeSplitBetweenExtendedXmpSegments_dropsAllOfThem() {
        val packet = xmp(properties = XMP_AUTHOR + XMP_PLACE)
        val source = jpeg(*extendedXmpSegments(packet = packet, splitAt = packet.positionOf(text = PLACE) + 3))

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(jpeg(), cleaned)
    }

    @Test
    fun removeLocation_extendedXmpWithoutPlace_keepsIt() {
        val source = jpeg(*extendedXmpSegments(packet = xmp(properties = XMP_AUTHOR), splitAt = 100))

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.LOCATION)

        assertArrayEquals(source, cleaned)
    }

    @Test
    fun removeAll_secondImage_isCleanedAndStillFoundByDirectory() {
        val secondImage = jpeg(exifSegment(tiff = privateExif()), xmpSegment(packet = xmp(properties = XMP_AUTHOR)))
        val source = jpegWithSecondImage(secondImage = secondImage)

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        val directoryStart = cleaned.positionOf(text = "MPF\u0000") + 4
        val directory = ByteBuffer.wrap(cleaned)
        val firstImageBytes = directory.getInt(directoryStart + ENTRIES_OFFSET + 4)
        val secondImageStart = directoryStart + directory.getInt(directoryStart + ENTRIES_OFFSET + 24)
        assertFalse(cleaned.contains(text = AUTHOR))
        assertEquals(cleaned.size - secondImage.size, secondImageStart)
        assertEquals(secondImageStart, firstImageBytes)
        assertArrayEquals(
            byteArrayOf(-1, 0xD8.toByte()),
            cleaned.copyOfRange(fromIndex = secondImageStart, toIndex = secondImageStart + 2),
        )
        assertArrayEquals(jpegPicture, cleaned.takeLast(jpegPicture.size).toByteArray())
    }

    @Test
    fun remove_damagedImageDirectory_isRefused() {
        val header = "MM".toByteArray() + shortBytes(42) + intBytes(8)
        // Two entries of 16 bytes are announced, and the segment ends before the first one.
        val entriesOutsideSegment = header + shortBytes(1) + shortBytes(0xB002) + shortBytes(7) +
                intBytes(32) + intBytes(ENTRIES_OFFSET) + intBytes(0)
        val unknownByteOrder = "XX".toByteArray() + header.drop(2) + shortBytes(0)
        val wrongMagicNumber = "MM".toByteArray() + shortBytes(43) + intBytes(8) + shortBytes(0)
        val directories = listOf(entriesOutsideSegment, unknownByteOrder, wrongMagicNumber, ByteArray(0))

        for (directory in directories) {
            val source = jpeg(
                jpegSegment(marker = 0xE2, payload = "MPF\u0000".toByteArray() + directory),
                jpegSegment(marker = 0xFE, payload = AUTHOR.toByteArray()),
            ) + jpeg()

            assertThrows(MalformedMediaException::class.java) {
                removeMetadata(source = source, mode = MetadataRemovalMode.ALL)
            }
        }
    }

    @Test
    fun remove_fileTypeTextInVendorTrailer_erasesTrailerAndKeepsSecondImage() {
        val boxSizes = listOf(0, 4, 0x12345678)
        for (boxSize in boxSizes) {
            val vendorData = intBytes(boxSize) + "ftyp $AUTHOR".toByteArray()

            val cleaned = removeMetadata(source = jpeg() + jpeg() + vendorData, mode = MetadataRemovalMode.ALL)

            assertArrayEquals(jpeg() + jpeg() + ByteArray(vendorData.size), cleaned)
        }
    }

    @Test
    fun removeAll_motionPhoto_keepsVideoSamplesAtSameDistanceFromEnd() {
        val video = motionVideo(dataTracks = emptyList(), samples = "picture and sound")
        val source = jpeg(exifSegment(tiff = privateExif())) + "padding".toByteArray() + video

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        val cleanedVideo = cleaned.takeLast(video.size).toByteArray()
        assertFalse(cleaned.contains(text = PLACE))
        assertFalse(cleaned.contains(text = "padding"))
        assertEquals(4, cleanedVideo.positionOf(text = "ftyp"))
        assertEquals(video.positionOf(text = "avc1"), cleanedVideo.positionOf(text = "avc1"))
        assertEquals(video.positionOf(text = "picture and sound"), cleanedVideo.positionOf(text = "picture and sound"))
        assertArrayEquals(
            ByteArray(8),
            cleanedVideo.copyOfRange(
                fromIndex = video.positionOf(text = "mvhd") + 8,
                toIndex = video.positionOf(text = "mvhd") + 16,
            ),
        )
    }

    @Test
    fun removeLocation_motionPhoto_keepsVideoCreationTime() {
        val video = motionVideo(dataTracks = emptyList(), samples = "picture")

        val cleaned = removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.LOCATION)

        val creationTime = cleaned.positionOf(text = "mvhd") + 8

        assertFalse(cleaned.contains(text = PLACE))
        assertEquals(CREATION_TIME, ByteBuffer.wrap(cleaned).getInt(creationTime))
    }

    @Test
    fun remove_motionPhotoWithDataTrack_erasesTrackAndItsSamples() {
        val dataTracks = listOf("camm", "mett", "none").map { format ->
            videoTrack(format = format, handler = "meta", samples = listOf(PLACE.length, PLACE.length))
        }
        val video = motionVideo(dataTracks = dataTracks, samples = "picture$PLACE${PLACE}sound")

        for (mode in MetadataRemovalMode.entries) {
            val cleaned = removeMetadata(source = jpeg() + video, mode = mode)

            assertEquals(jpeg().size + video.size, cleaned.size)
            assertFalse(cleaned.contains(text = PLACE))
            assertFalse(cleaned.contains(text = "camm"))
            assertTrue(cleaned.contains(text = "avc1"))
            assertTrue(cleaned.contains(text = "picture" + "\u0000".repeat(PLACE.length * 2) + "sound"))
        }
    }

    @Test
    fun remove_dataTrackWithCompactSampleSizes_erasesItsSamples() {
        for (sizeBits in listOf(4, 8, 16)) {
            val track = videoTrack(
                format = "camm",
                handler = "meta",
                samples = listOf(PLACE.length, PLACE.length + 1, PLACE.length),
                sizeBits = sizeBits,
            )
            val video = motionVideo(dataTracks = listOf(track), samples = "picture$PLACE$PLACE-${PLACE}sound")

            val cleaned = removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)

            assertTrue(cleaned.contains(text = "picture" + "\u0000".repeat(PLACE.length * 3 + 1) + "sound"))
        }
    }

    @Test
    fun remove_dataTrackBetweenSound_erasesOnlyItsChunks() {
        val firstChunk = SAMPLES_START + PICTURE_BYTES
        val secondChunk = firstChunk + PLACE.length + "sound".length
        val thirdChunk = secondChunk + PLACE.length + "sound".length
        val track = videoTrack(
            format = "camm",
            handler = "meta",
            samples = List(size = 4) { PLACE.length },
            chunkRuns = listOf(1 to 1, 3 to 2),
            chunkOffsets = listOf(firstChunk, secondChunk, thirdChunk),
        )
        val video = motionVideo(
            dataTracks = listOf(track),
            samples = "picture${PLACE}sound${PLACE}sound$PLACE${PLACE}sound",
        )

        val cleaned = removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)

        val erased = "\u0000".repeat(PLACE.length)
        assertTrue(cleaned.contains(text = "picture${erased}sound${erased}sound$erased${erased}sound"))
    }

    @Test
    fun remove_dataTrackWithoutSamples_isAccepted() {
        val track = videoTrack(
            format = "camm",
            handler = "meta",
            samples = emptyList(),
            chunkRuns = emptyList(),
            chunkOffsets = emptyList(),
        )
        val video = motionVideo(dataTracks = listOf(track), samples = "picture")

        val cleaned = removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)

        assertTrue(cleaned.contains(text = "picture"))
        assertFalse(cleaned.contains(text = "camm"))
    }

    @Test
    fun remove_dataTrackWithChunksOutOfOrder_isRefused() {
        val firstChunk = SAMPLES_START + PICTURE_BYTES
        val invalidRuns = listOf(
            listOf(2 to 2),
            listOf(0 to 1),
            listOf(1 to 1, 1 to 1),
            listOf(1 to 1, 3 to 1, 2 to 1),
            emptyList(),
        )
        for (chunkRuns in invalidRuns) {
            val track = videoTrack(
                format = "camm",
                handler = "meta",
                samples = listOf(PLACE.length, PLACE.length),
                chunkRuns = chunkRuns,
                chunkOffsets = listOf(firstChunk, firstChunk + PLACE.length),
            )
            val video = motionVideo(dataTracks = listOf(track), samples = "picture$PLACE$PLACE")

            assertThrows(MalformedMediaException::class.java) {
                removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)
            }
        }
    }

    @Test
    fun remove_motionPhotoWithUnknownBoxes_erasesThem() {
        val unknown = mp4Box(type = "vndr", payload = PLACE.toByteArray())
        val video = motionVideo(dataTracks = listOf(unknown), samples = "picture") + unknown

        for (mode in MetadataRemovalMode.entries) {
            val cleaned = removeMetadata(source = jpeg() + video, mode = mode)

            assertEquals(jpeg().size + video.size, cleaned.size)
            assertFalse(cleaned.contains(text = PLACE))
        }
    }

    @Test
    fun remove_motionPhotoWithEndlessNesting_erasesIt() {
        val depth = 100_000
        val nested = ByteBuffer.allocate(depth * 8 + PLACE.length)
        for (level in 0 until depth) {
            nested.putInt(nested.remaining()).put("moov".toByteArray())
        }
        nested.put(PLACE.toByteArray())
        val video = motionVideo(dataTracks = listOf(nested.array()), samples = "picture")

        val cleaned = removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)

        assertFalse(cleaned.contains(text = PLACE))
    }

    @Test
    fun remove_motionPhotoWithUnreadableDataTrack_isRefused() {
        val outsideVideo = videoTrack(format = "camm", handler = "meta", samples = listOf(1000))
        val withoutSampleTable = mp4Box(type = "trak", payload = ByteArray(0))

        for (track in listOf(outsideVideo, withoutSampleTable)) {
            assertThrows(MalformedMediaException::class.java) {
                removeMetadata(
                    source = jpeg() + motionVideo(dataTracks = listOf(track), samples = "picture"),
                    mode = MetadataRemovalMode.ALL,
                )
            }
        }
    }

    @Test
    fun remove_fragmentedMotionPhoto_isRefused() {
        val video = motionVideo(dataTracks = emptyList(), samples = "picture") +
                mp4Box(type = "moof", payload = ByteArray(0))

        assertThrows(UnsupportedMediaFormatException::class.java) {
            removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)
        }
    }

    @Test
    fun remove_motionPhotoWithoutVideoTrack_isRefused() {
        val video = motionVideo(dataTracks = emptyList(), samples = "picture", pictureHandler = "meta")

        assertThrows(UnsupportedMediaFormatException::class.java) {
            removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)
        }
    }

    @Test
    fun remove_motionPhotoWithoutVideoDescription_isRefused() {
        val video = mp4Box(type = "ftyp", payload = "isom".toByteArray() + ByteArray(4)) +
                mp4Box(type = "mdat", payload = "picture".toByteArray())

        assertThrows(MalformedMediaException::class.java) {
            removeMetadata(source = jpeg() + video, mode = MetadataRemovalMode.ALL)
        }
    }

    @Test
    fun remove_missingEndMarker_addsIt() {
        val source = jpeg().dropLast(2).toByteArray()

        val cleaned = removeMetadata(source = source, mode = MetadataRemovalMode.ALL)

        assertArrayEquals(jpeg(), cleaned)
    }

    @Test
    fun remove_noPictureData_isRefused() {
        val source = byteArrayOf(-1, 0xD8.toByte()) + exifSegment(tiff = privateExif())

        assertThrows(MalformedMediaException::class.java) {
            removeMetadata(source = source, mode = MetadataRemovalMode.ALL)
        }
    }

    @Test
    fun remove_heicOrGif_isRefusedAsUnsupported() {
        val heic = mp4Box(type = "ftyp", payload = "heic".toByteArray() + ByteArray(4))

        for (source in listOf(heic, "GIF89a".toByteArray(), ByteArray(0))) {
            assertThrows(UnsupportedMediaFormatException::class.java) {
                removeMetadata(source = source, mode = MetadataRemovalMode.ALL)
            }
        }
    }

    @Test
    fun remove_cleanedFile_changesNothing() {
        val video = motionVideo(dataTracks = emptyList(), samples = "picture")
        val source = jpegWithSecondImage(
            secondImage = jpeg(
                exifSegment(tiff = privateExif()),
                xmpSegment(packet = xmp(properties = XMP_AUTHOR + XMP_PLACE + "<hdrgm:Version>1.0</hdrgm:Version>")),
            ),
        ) + video

        for (mode in MetadataRemovalMode.entries) {
            val cleaned = removeMetadata(source = source, mode = mode)

            assertArrayEquals(cleaned, removeMetadata(source = cleaned, mode = mode))
        }
    }

    @Test
    fun remove_fileCutOffAnywhere_isCleanedOrRefused() {
        val source = jpegWithSecondImage(
            secondImage = jpeg(exifSegment(tiff = privateExif()), xmpSegment(packet = xmp(properties = XMP_PLACE))),
        ) + motionVideo(dataTracks = emptyList(), samples = "picture")

        for (length in 0..source.size) {
            for (mode in MetadataRemovalMode.entries) {
                try {
                    removeMetadata(source = source.copyOf(newSize = length), mode = mode)
                } catch (_: IOException) {
                    // Refusing is fine, any other exception fails the test.
                }
            }
        }
    }

    private fun photoshopSegment(datasets: ByteArray): ByteArray {
        return jpegSegment(
            marker = 0xED,
            payload = "Photoshop 3.0\u0000".toByteArray() + photoshopResource(identifier = 0x0404, data = datasets),
        )
    }

    private fun extendedXmpSegments(packet: ByteArray, splitAt: Int): Array<ByteArray> {
        val header = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray() + "A".repeat(32).toByteArray()
        val first = packet.copyOfRange(fromIndex = 0, toIndex = splitAt)
        val second = packet.copyOfRange(fromIndex = splitAt, toIndex = packet.size)
        return arrayOf(
            jpegSegment(marker = 0xE1, payload = header + intBytes(packet.size) + intBytes(splitAt) + second),
            jpegSegment(marker = 0xE1, payload = header + intBytes(packet.size) + intBytes(0) + first),
        )
    }

    /** A CIPA DC-007 directory between private data, and [secondImage] right after the main image. */
    private fun jpegWithSecondImage(secondImage: ByteArray): ByteArray {
        val exif = exifSegment(tiff = privateExif())
        val comment = jpegSegment(marker = 0xFE, payload = AUTHOR.toByteArray())
        val directoryStart = 2 + exif.size + 4 + 4
        val firstImageBytes = jpeg(
            exif,
            multiPictureSegment(firstImageBytes = 0, second = secondImage, offset = 0),
            comment,
        ).size
        return jpeg(
            exif,
            multiPictureSegment(
                firstImageBytes = firstImageBytes,
                second = secondImage,
                offset = firstImageBytes - directoryStart,
            ),
            comment,
        ) + secondImage
    }

    private fun multiPictureSegment(firstImageBytes: Int, second: ByteArray, offset: Int): ByteArray {
        val directory = "MM".toByteArray() + shortBytes(42) + intBytes(8) +
                shortBytes(1) + shortBytes(0xB002) + shortBytes(7) + intBytes(32) + intBytes(ENTRIES_OFFSET) +
                intBytes(0)
        val firstEntry = intBytes(0x030000) + intBytes(firstImageBytes) + intBytes(0) + intBytes(0)
        val secondEntry = intBytes(0) + intBytes(second.size) + intBytes(offset) + intBytes(0)
        return jpegSegment(
            marker = 0xE2,
            payload = "MPF\u0000".toByteArray() + directory + firstEntry + secondEntry,
        )
    }

    /** The first track shows [PICTURE_BYTES] of [samples], and data tracks read what follows them. */
    private fun motionVideo(
        dataTracks: List<ByteArray>,
        samples: String,
        pictureHandler: String = "vide",
    ): ByteArray {
        val fileType = mp4Box(type = "ftyp", payload = "isom".toByteArray() + ByteArray(4))
        val movieHeader = mp4Box(
            type = "mvhd",
            payload = intBytes(0) + intBytes(CREATION_TIME) + intBytes(CREATION_TIME) + ByteArray(88),
        )
        val pictureTrack = videoTrack(
            format = "avc1",
            handler = pictureHandler,
            samples = listOf(PICTURE_BYTES),
            samplesStart = SAMPLES_START,
        )
        val userData = mp4Box(type = "udta", payload = mp4Box(type = "\u00A9xyz", payload = PLACE.toByteArray()))
        val tracks = dataTracks.fold(initial = pictureTrack) { all, track -> all + track }
        return fileType +
                mp4Box(type = "mdat", payload = samples.toByteArray()) +
                mp4Box(type = "moov", payload = movieHeader + tracks + userData)
    }

    /**
     * A track with [samples] given by their sizes, all in one chunk unless stated otherwise.
     *
     * @param chunkRuns the first chunk of each run, and how many samples its chunks have
     */
    private fun videoTrack(
        format: String,
        handler: String,
        samples: List<Int>,
        samplesStart: Int = SAMPLES_START + PICTURE_BYTES,
        sizeBits: Int = 32,
        chunkRuns: List<Pair<Int, Int>> = listOf(1 to samples.size),
        chunkOffsets: List<Int> = listOf(samplesStart),
    ): ByteArray {
        val description = intBytes(0) + intBytes(1) + mp4Box(type = format, payload = ByteArray(8))
        val runs = chunkRuns.fold(initial = intBytes(0) + intBytes(chunkRuns.size)) { all, (chunk, count) ->
            all + intBytes(chunk) + intBytes(count) + intBytes(1)
        }
        val offsets = chunkOffsets.fold(initial = intBytes(0) + intBytes(chunkOffsets.size)) { all, offset ->
            all + intBytes(offset)
        }
        val sampleTable = mp4Box(type = "stsd", payload = description) +
                sampleSizes(samples = samples, sizeBits = sizeBits) +
                mp4Box(type = "stsc", payload = runs) +
                mp4Box(type = "stco", payload = offsets)
        val media = mp4Box(type = "hdlr", payload = intBytes(0) + intBytes(0) + handler.toByteArray() + ByteArray(13)) +
                mp4Box(type = "minf", payload = mp4Box(type = "stbl", payload = sampleTable))
        return mp4Box(type = "trak", payload = mp4Box(type = "mdia", payload = media))
    }

    private fun sampleSizes(samples: List<Int>, sizeBits: Int): ByteArray {
        val packedSizes = when (sizeBits) {
            4 -> samples.chunked(size = 2) { pair -> (pair.first() * 16 + pair.getOrElse(1) { 0 }).toByte() }
                .toByteArray()

            8 -> samples.map { size -> size.toByte() }.toByteArray()
            16 -> samples.fold(initial = ByteArray(0)) { all, size -> all + shortBytes(size) }
            else -> samples.fold(initial = ByteArray(0)) { all, size -> all + intBytes(size) }
        }
        return when (sizeBits) {
            32 -> mp4Box(type = "stsz", payload = intBytes(0) + intBytes(0) + intBytes(samples.size) + packedSizes)

            else -> {
                mp4Box(type = "stz2", payload = intBytes(0) + intBytes(sizeBits) + intBytes(samples.size) + packedSizes)
            }
        }
    }

    companion object {
        private const val ENTRIES_OFFSET = 26
        private const val CREATION_TIME = 0x61626364
        private const val PICTURE_BYTES = 7
        private const val SAMPLES_START = 24
    }
}
