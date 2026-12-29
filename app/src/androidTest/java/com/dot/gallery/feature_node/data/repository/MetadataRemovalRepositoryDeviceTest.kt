package com.dot.gallery.feature_node.data.repository

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Gainmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The isolated process, picture decoding and MediaStore only work together on a device. */
@RunWith(AndroidJUnit4::class)
internal class MetadataRemovalRepositoryDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val contentResolver = context.contentResolver
    private val isolatedParser = IsolatedMetadataParser(context = context)
    private val repository = MetadataRemovalRepositoryImpl(
        context = context,
        contentResolver = contentResolver,
        isolatedParser = isolatedParser,
        ioDispatcher = Dispatchers.IO,
    )
    private val insertedImages = mutableListOf<Uri>()

    @After
    fun tearDown() {
        isolatedParser.unbind()
        for (uri in insertedImages) {
            contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun removeAll_ultraHdrJpeg_keepsPictureGainMapOrientationAndDate() {
        val uri = insertImage(mimeType = "image/jpeg", bytes = ultraHdrJpeg())
        val original = decode(uri = uri)

        removeMetadata(uri = uri, mode = MetadataRemovalMode.ALL)

        val exif = readExif(uri = uri)
        val cleaned = decode(uri = uri)
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNull(exif.latLong)
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertTrue(original.sameAs(cleaned))
        assertTrue(
            requireNotNull(original.gainmap).gainmapContents.sameAs(requireNotNull(cleaned.gainmap).gainmapContents),
        )
        assertEquals(MODIFIED_TIME_SECONDS, readModifiedTime(uri = uri))
    }

    @Test
    fun remove_hdrPng_keepsGainMap() {
        for (mode in MetadataRemovalMode.entries) {
            val uri = insertImage(
                mimeType = "image/png",
                bytes = privateImage(format = Bitmap.CompressFormat.PNG, gainmap = grayGainmap()),
            )
            val original = decode(uri = uri)
            assertNotNull(original.gainmap)

            removeMetadata(uri = uri, mode = mode)

            assertNull(readExif(uri = uri).latLong)
            assertTrue(
                requireNotNull(original.gainmap).gainmapContents
                    .sameAs(requireNotNull(decode(uri = uri).gainmap).gainmapContents),
            )
        }
    }

    @Test
    fun removeLocation_everyFormat_removesOnlyPosition() {
        val formats = mapOf(
            "image/jpeg" to Bitmap.CompressFormat.JPEG,
            "image/png" to Bitmap.CompressFormat.PNG,
            "image/webp" to Bitmap.CompressFormat.WEBP_LOSSLESS,
        )
        for ((mimeType, format) in formats) {
            val uri = insertImage(mimeType = mimeType, bytes = privateImage(format = format, gainmap = null))
            assertNotNull(mimeType, readExif(uri = uri).latLong)

            removeMetadata(uri = uri, mode = MetadataRemovalMode.LOCATION)

            val exif = readExif(uri = uri)
            assertNull(mimeType, exif.latLong)
            assertNull(mimeType, exif.getAttribute(ExifInterface.TAG_GPS_AREA_INFORMATION))
            assertEquals(mimeType, CAMERA, exif.getAttribute(ExifInterface.TAG_MAKE))
            assertEquals(mimeType, CAPTURE_DATE, exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        }
    }

    @Test
    fun removeAll_unsupportedOrDamagedImage_leavesItUntouched() {
        val avif = InstrumentationRegistry.getInstrumentation().context.assets
            .open("GalleryDecoderTest.avif")
            .use { input -> input.readBytes() }
        val undecodable = byteArrayOf(-1, 0xD8.toByte(), -1, 0xDA.toByte(), 0, 2, 1, 2, 3)
        val avifUri = insertImage(mimeType = "image/avif", bytes = avif)
        val undecodableUri = insertImage(mimeType = "image/jpeg", bytes = undecodable)

        assertThrows(UnsupportedMediaFormatException::class.java) {
            removeMetadata(uri = avifUri, mode = MetadataRemovalMode.ALL)
        }
        assertThrows(IOException::class.java) {
            removeMetadata(uri = undecodableUri, mode = MetadataRemovalMode.ALL)
        }

        assertArrayEquals(avif, readBytes(uri = avifUri))
        assertArrayEquals(undecodable, readBytes(uri = undecodableUri))
    }

    private fun removeMetadata(uri: Uri, mode: MetadataRemovalMode) {
        runBlocking {
            repository.removeMetadata(uri = uri, mediaId = 908L, mode = mode)
        }
    }

    private fun ultraHdrJpeg(): ByteArray {
        return privateImage(format = Bitmap.CompressFormat.JPEG, gainmap = grayGainmap())
    }

    private fun grayGainmap(): Gainmap {
        val gainmapContents = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        gainmapContents.eraseColor(Color.GRAY)
        return Gainmap(gainmapContents)
    }

    private fun privateImage(format: Bitmap.CompressFormat, gainmap: Gainmap?): ByteArray {
        val file = File.createTempFile("private-image-", null, context.cacheDir)
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.CYAN)
        bitmap.gainmap = gainmap
        try {
            file.outputStream().use { output -> check(bitmap.compress(format, 90, output)) }
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_MAKE, CAMERA)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, CAPTURE_DATE)
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_GPS_AREA_INFORMATION, "Zurich")
                setLatLong(47.37, 8.54)
                saveAttributes()
            }
            return file.readBytes()
        } finally {
            check(file.delete())
        }
    }

    private fun insertImage(mimeType: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "metadata-removal-${System.nanoTime()}")
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GalleryMetadataTest")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = requireNotNull(contentResolver.insert(images, values))
        insertedImages += uri
        requireNotNull(contentResolver.openOutputStream(uri)).use { output -> output.write(bytes) }

        val path = queryColumn(uri = uri, column = MediaStore.MediaColumns.DATA)
        check(File(path).setLastModified(MODIFIED_TIME_SECONDS * 1000))
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(contentResolver.update(uri, published, null, null) == 1)
        return uri
    }

    private fun readModifiedTime(uri: Uri): Long {
        return queryColumn(uri = uri, column = MediaStore.MediaColumns.DATE_MODIFIED).toLong()
    }

    private fun queryColumn(uri: Uri, column: String): String {
        return requireNotNull(contentResolver.query(uri, arrayOf(column), null, null, null)).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }
    }

    private fun readExif(uri: Uri): ExifInterface {
        return ExifInterface(readBytes(uri = uri).inputStream())
    }

    private fun decode(uri: Uri): Bitmap {
        val bytes = readBytes(uri = uri)
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    private fun readBytes(uri: Uri): ByteArray {
        return requireNotNull(contentResolver.openInputStream(uri)).use { input -> input.readBytes() }
    }

    companion object {
        private const val CAMERA = "Gallery Fixture"
        private const val CAPTURE_DATE = "2024:05:06 07:08:09"
        private const val MODIFIED_TIME_SECONDS = 946_684_800L
    }
}
