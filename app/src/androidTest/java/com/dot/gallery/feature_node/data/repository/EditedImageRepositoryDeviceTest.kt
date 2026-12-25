package com.dot.gallery.feature_node.data.repository

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import com.dot.gallery.feature_node.data.model.Media.UriMedia
import com.dot.gallery.feature_node.data.model.editor.SaveFormat
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Only a real MediaStore shows which capture date it finds in the saved file. */
@RunWith(AndroidJUnit4::class)
internal class EditedImageRepositoryDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val contentResolver = context.contentResolver
    private val isolatedParser = IsolatedMetadataParser(context = context)
    private val repository = EditedImageRepositoryImpl(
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
    fun saveCopy_photoWithoutTimeZone_keepsCaptureDateInEveryFormat() {
        val source = insertPhoto()
        assertEquals(takenTime.toEpochMilli(), source.takenTimestamp)

        val formats = listOf(SaveFormat.Jpeg, SaveFormat.Png, SaveFormat.WebpLossy, SaveFormat.WebpLossless)
        for (format in formats) {
            val copy = runBlocking {
                repository.saveCopy(bitmap = createBitmap(), source = source, format = format)
            }
            insertedImages += copy

            assertEquals("$format", takenTime.toEpochMilli(), readTakenTime(uri = copy))
            val exif = readExif(uri = copy)
            assertEquals("$format", CAMERA, exif.getAttribute(ExifInterface.TAG_MAKE))
            assertEquals("$format", LATITUDE, requireNotNull(exif.latLong)[0], 0.0001)
        }
    }

    private fun insertPhoto(): UriMedia {
        val file = File.createTempFile("photo-", ".jpg", context.cacheDir)
        val bytes = try {
            file.outputStream().use { output ->
                check(createBitmap().compress(Bitmap.CompressFormat.JPEG, 90, output))
            }
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_MAKE, CAMERA)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, CAPTURE_DATE)
                setLatLong(LATITUDE, 8.54)
                saveAttributes()
            }
            file.readBytes()
        } finally {
            check(file.delete())
        }

        val name = "edited-image-${System.nanoTime()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GalleryEditTest")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = requireNotNull(contentResolver.insert(images, values))
        insertedImages += uri
        requireNotNull(contentResolver.openOutputStream(uri)).use { output -> output.write(bytes) }

        val path = contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null).use { cursor ->
            check(requireNotNull(cursor).moveToFirst())
            cursor.getString(0)
        }
        check(File(path).setLastModified(takenTime.toEpochMilli()))
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(contentResolver.update(uri, published, null, null) == 1)
        return UriMedia(
            id = 909L,
            label = name,
            uri = uri,
            path = path,
            relativePath = "${Environment.DIRECTORY_PICTURES}/GalleryEditTest/",
            albumID = 0L,
            albumLabel = "GalleryEditTest",
            timestamp = 0L,
            takenTimestamp = readTakenTime(uri = uri),
            fullDate = "",
            mimeType = "image/jpeg",
            favorite = 0,
            trashed = 0,
            size = 0L,
        )
    }

    private fun createBitmap(): Bitmap {
        return Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
    }

    private fun readTakenTime(uri: Uri): Long? {
        val columns = arrayOf(MediaStore.MediaColumns.DATE_TAKEN)
        return requireNotNull(contentResolver.query(uri, columns, null, null, null)).use { cursor ->
            check(cursor.moveToFirst())
            when {
                cursor.isNull(0) -> null
                else -> cursor.getLong(0)
            }
        }
    }

    private fun readExif(uri: Uri): ExifInterface {
        val original = MediaStore.setRequireOriginal(uri)
        return requireNotNull(contentResolver.openInputStream(original)).use { input ->
            ExifInterface(input.readBytes().inputStream())
        }
    }

    companion object {
        private const val CAMERA = "Gallery Fixture"

        /** Two hours ahead of [takenTime], which the photo itself does not say. */
        private const val CAPTURE_DATE = "2024:05:06 07:08:09"
        private const val LATITUDE = 47.37
        private val takenTime = Instant.parse("2024-05-06T05:08:09Z")
    }
}
