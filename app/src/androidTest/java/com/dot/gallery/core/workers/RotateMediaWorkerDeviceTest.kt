package com.dot.gallery.core.workers

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.luminance
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.dot.gallery.core.util.ext.saveRawStream
import com.dot.gallery.feature_node.data.data_source.mediastore.queries.AlbumsFlow
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.presentation.util.GlideInvalidation
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Only a real MediaStore shows what is left of an image after its file was changed in place. */
@RunWith(AndroidJUnit4::class)
internal class RotateMediaWorkerDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val contentResolver = context.contentResolver
    private val insertedImages = mutableListOf<Uri>()

    @After
    fun tearDown() {
        for (uri in insertedImages) {
            contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun doWork_sidewaysCameraPhoto_turnsWhatViewersShow() {
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        assertEquals(Corner.TOP_RIGHT, findBrightCorner(uri = photo))

        val result = rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(WorkInfo.State.SUCCEEDED, result.state)
        assertEquals(Corner.BOTTOM_RIGHT, findBrightCorner(uri = photo))
    }

    @Test
    fun doWork_cameraPhoto_keepsMetadata() {
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")

        val result = rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(WorkInfo.State.SUCCEEDED, result.state)
        val exif = ExifInterface(readBytes(uri = photo).inputStream())
        assertEquals(CAPTURE_DATE, exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(CAMERA, exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(LATITUDE, requireNotNull(exif.latLong)[0], 0.0001)
    }

    @Test
    fun doWork_cameraPhoto_keepsFileDate() {
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        findFile(uri = photo).setLastModified(FILE_DATE.inWholeMilliseconds)

        rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(FILE_DATE + 2.seconds, awaitScannedDate(uri = photo))
    }

    @Test
    fun doWork_photoWithoutExif_keepsFileDate() {
        val photo = insertImage(bytes = createJpeg(), mimeType = "image/jpeg")
        findFile(uri = photo).setLastModified(FILE_DATE.inWholeMilliseconds)

        rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(FILE_DATE + 2.seconds, awaitScannedDate(uri = photo))
    }

    @Test
    fun doWork_pngWithoutCaptureDate_keepsFileDate() {
        val image = insertImage(
            bytes = createImage(format = Bitmap.CompressFormat.PNG),
            mimeType = "image/png",
        )
        findFile(uri = image).setLastModified(FILE_DATE.inWholeMilliseconds)

        rotate(uri = image, mimeType = "image/png")

        assertEquals(FILE_DATE + 2.seconds, awaitScannedDate(uri = image))
    }

    @Test
    fun doWork_photoFromBefore1970_keepsFileDate() {
        val fileDate = (-300_000_000).seconds
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        Files.setLastModifiedTime(
            findFile(uri = photo).toPath(),
            FileTime.fromMillis(fileDate.inWholeMilliseconds),
        )

        val result = rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(WorkInfo.State.SUCCEEDED, result.state)
        assertEquals(fileDate + 2.seconds, awaitScannedDate(uri = photo))
    }

    @Test
    fun doWork_photoBehindTheNewestOne_reloadsAlbumCover() {
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        val file = findFile(uri = photo)
        file.setLastModified(FILE_DATE.inWholeMilliseconds)
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
        awaitScannedDate(uri = photo)
        val newestPhoto = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        val oldCover = GlideInvalidation.signature(obj = findAlbum(cover = newestPhoto))

        rotate(uri = photo, mimeType = "image/jpeg")
        awaitScannedDate(uri = photo)

        assertNotEquals(oldCover, GlideInvalidation.signature(obj = findAlbum(cover = newestPhoto)))
    }

    @Test
    fun doWork_cameraPhoto_reloadsAlbumCover() {
        val photo = insertImage(bytes = createCameraPhoto(), mimeType = "image/jpeg")
        val oldCover = GlideInvalidation.signature(obj = findAlbum(cover = photo))

        rotate(uri = photo, mimeType = "image/jpeg")
        awaitScannedDate(uri = photo)

        assertNotEquals(oldCover, GlideInvalidation.signature(obj = findAlbum(cover = photo)))
    }

    @Test
    fun doWork_photoWithoutExif_turnsWhatViewersShow() {
        val photo = insertImage(bytes = createJpeg(), mimeType = "image/jpeg")
        assertEquals(Corner.TOP_LEFT, findBrightCorner(uri = photo))

        val result = rotate(uri = photo, mimeType = "image/jpeg")

        assertEquals(WorkInfo.State.SUCCEEDED, result.state)
        assertEquals(Corner.TOP_RIGHT, findBrightCorner(uri = photo))
    }

    @Test
    fun doWork_png_turnsWhatViewersShow() {
        val image = insertImage(
            bytes = createImage(format = Bitmap.CompressFormat.PNG),
            mimeType = "image/png",
        )
        assertEquals(Corner.TOP_LEFT, findBrightCorner(uri = image))

        val result = rotate(uri = image, mimeType = "image/png")

        assertEquals(WorkInfo.State.SUCCEEDED, result.state)
        assertEquals(Corner.TOP_RIGHT, findBrightCorner(uri = image))
    }

    @Test
    fun doWork_animatedWebp_leavesItUnchanged() {
        val animation = Base64.getDecoder().decode(ANIMATED_WEBP)
        val image = insertImage(bytes = animation, mimeType = "image/webp")

        val result = rotate(uri = image, mimeType = "image/webp")

        assertEquals(
            RotateMediaWorker.FAILURE_REASON_UNSUPPORTED_FORMAT,
            result.outputData.getInt(RotateMediaWorker.KEY_FAILURE_REASON, -1),
        )
        assertArrayEquals(animation, readBytes(uri = image))
    }

    private fun rotate(uri: Uri, mimeType: String): WorkInfo {
        val request = OneTimeWorkRequestBuilder<RotateMediaWorker>()
            .setInputData(
                workDataOf(
                    RotateMediaWorker.KEY_MEDIA_URI to uri.toString(),
                    RotateMediaWorker.KEY_ROTATION_DEGREES to 90,
                    RotateMediaWorker.KEY_MIME_TYPE to mimeType,
                ),
            )
            .build()
        val workManager = WorkManager.getInstance(context)
        workManager.enqueue(request)
        return runBlocking {
            withTimeout(30.seconds) {
                workManager.getWorkInfoByIdFlow(request.id).filterNotNull().first { workInfo ->
                    workInfo.state.isFinished
                }
            }
        }
    }

    private fun insertImage(bytes: ByteArray, mimeType: String): Uri {
        val uri = runBlocking {
            contentResolver.saveRawStream(
                writeBlock = { output -> output.write(bytes) },
                mimeType = mimeType,
                displayName = "gallery-rotation-${UUID.randomUUID()}",
            )
        }
        return requireNotNull(uri).also(insertedImages::add)
    }

    private fun findAlbum(cover: Uri): Album {
        return runBlocking {
            AlbumsFlow(context = context).flowData().first().single { album ->
                ContentUris.parseId(album.uri) == ContentUris.parseId(cover)
            }
        }
    }

    private fun findFile(uri: Uri): File {
        return File(readColumn(uri = uri, column = MediaStore.MediaColumns.DATA))
    }

    /** MediaStore scans a changed file shortly after it was closed. */
    private fun awaitScannedDate(uri: Uri): Duration {
        val file = findFile(uri = uri)
        return runBlocking {
            withTimeout(5.seconds) {
                while (readDate(uri = uri) != file.lastModified().milliseconds) {
                    delay(50.milliseconds)
                }
                readDate(uri = uri)
            }
        }
    }

    private fun readDate(uri: Uri): Duration {
        return readColumn(uri = uri, column = MediaStore.MediaColumns.DATE_MODIFIED).toLong().seconds
    }

    private fun readColumn(uri: Uri, column: String): String {
        return requireNotNull(contentResolver.query(uri, arrayOf(column), null, null, null)).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }
    }

    /** Stored sideways, like portrait photos from most cameras. */
    private fun createCameraPhoto(): ByteArray {
        val file = File.createTempFile("photo-", ".jpg", context.cacheDir)
        return try {
            file.writeBytes(createJpeg())
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
                setAttribute(ExifInterface.TAG_MAKE, CAMERA)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, CAPTURE_DATE)
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+00:00")
                setLatLong(LATITUDE, 8.54)
                saveAttributes()
            }
            file.readBytes()
        } finally {
            check(file.delete())
        }
    }

    private fun createJpeg(): ByteArray {
        return createImage(format = Bitmap.CompressFormat.JPEG)
    }

    /** A black image with a white top left corner. */
    private fun createImage(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = createBitmap(width = 64, height = 32).applyCanvas {
            drawColor(Color.BLACK)
            clipRect(0, 0, 16, 16)
            drawColor(Color.WHITE)
        }
        return ByteArrayOutputStream().use { output ->
            check(bitmap.compress(format, 95, output))
            output.toByteArray()
        }
    }

    /** Decodes the image the way viewers do, with its EXIF orientation. */
    private fun findBrightCorner(uri: Uri): Corner {
        val source = ImageDecoder.createSource(contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val left = 4
        val top = 4
        val right = bitmap.width - 5
        val bottom = bitmap.height - 5
        val luminanceByCorner = mapOf(
            Corner.TOP_LEFT to bitmap[left, top].luminance,
            Corner.TOP_RIGHT to bitmap[right, top].luminance,
            Corner.BOTTOM_LEFT to bitmap[left, bottom].luminance,
            Corner.BOTTOM_RIGHT to bitmap[right, bottom].luminance,
        )
        return luminanceByCorner.maxBy { (_, luminance) -> luminance }.key
    }

    private fun readBytes(uri: Uri): ByteArray {
        val original = MediaStore.setRequireOriginal(uri)
        return requireNotNull(contentResolver.openInputStream(original)).use { input -> input.readBytes() }
    }

    private enum class Corner {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
    }

    private companion object {
        private const val CAMERA = "Gallery Fixture"
        private const val CAPTURE_DATE = "2024:05:06 07:08:09"
        private const val LATITUDE = 47.37
        private val FILE_DATE = 1_700_000_000.seconds

        /** Two frames of 4 by 2 pixels. */
        private const val ANIMATED_WEBP =
            "UklGRoQAAABXRUJQVlA4WAoAAAACAAAAAwAAAQAAQU5JTQYAAAAAAAAAAABBTk1GKAAAAAAAAAAAAAMAAAEA" +
                "AGQAAAJWUDhMDwAAAC8DQAAABxD9j/4HIqL/AQBBTk1GKAAAAAAAAAAAAAMAAAEAAGQAAABWUDhMDwAAAC8D" +
                "QAAABxDR//4HIqL/AQA="
    }
}
