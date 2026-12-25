package com.dot.gallery.feature_node.data.repository

import android.app.Application
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.OperationCanceledException
import androidx.exifinterface.media.ExifInterface
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import com.dot.gallery.feature_node.data.model.Media.UriMedia
import com.dot.gallery.feature_node.data.model.editor.SaveFormat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class EditedImageRepositoryTest {

    private val context = RuntimeEnvironment.getApplication()
    private val contentResolver = mockk<ContentResolver>()
    private val isolatedParser = mockk<IsolatedMetadataParser>()
    private val repository = EditedImageRepositoryImpl(
        context = context,
        contentResolver = contentResolver,
        isolatedParser = isolatedParser,
        ioDispatcher = Dispatchers.Unconfined,
    )
    private val savedImage = ByteArrayOutputStream()

    @Test
    fun saveCopy_photoWithDate_keepsItWithTimeZone() {
        stubMediaStore(insertedUri = copyUri)
        coEvery { isolatedParser.readCaptureDetails(uri = sourceUri, mediaId = 7L) } returns
                mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to "2024:05:06 07:08:09")

        val uri = saveCopy()

        val exif = ExifInterface(savedImage.toByteArray().inputStream())
        assertEquals(copyUri, uri)
        assertEquals("2024:05:06 07:08:09", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("+02:00", exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        assertEquals("8", exif.getAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION))
        assertEquals("4", exif.getAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION))
    }

    @Test
    fun saveCopy_unreadableOriginal_savesPictureOnly() {
        stubMediaStore(insertedUri = copyUri)
        coEvery { isolatedParser.readCaptureDetails(uri = any(), mediaId = any()) } throws IOException()

        val uri = saveCopy()

        assertEquals(copyUri, uri)
        assertEquals(encodedPicture(), savedImage.toByteArray().toList())
    }

    @Test
    fun saveCopy_providerCancelsReading_savesPictureOnly() {
        stubMediaStore(insertedUri = copyUri)
        coEvery { isolatedParser.readCaptureDetails(uri = any(), mediaId = any()) } throws
                OperationCanceledException()

        saveCopy()

        assertEquals(encodedPicture(), savedImage.toByteArray().toList())
    }

    /** ExifInterface refuses more than 64 KB and leaves a changed file behind. */
    @Test
    fun saveCopy_detailsTooLargeToWrite_savesUndamagedPicture() {
        stubMediaStore(insertedUri = copyUri)
        coEvery { isolatedParser.readCaptureDetails(uri = any(), mediaId = any()) } returns
                mapOf(ExifInterface.TAG_ARTIST to "x".repeat(n = 70_000))

        saveCopy()

        assertEquals(encodedPicture(), savedImage.toByteArray().toList())
    }

    @Test
    fun saveCopy_mediaStoreFailure_throwsAndLeavesNoFiles() {
        stubMediaStore(insertedUri = null)
        coEvery { isolatedParser.readCaptureDetails(uri = any(), mediaId = any()) } returns emptyMap()

        assertThrows(IOException::class.java) { saveCopy() }

        assertTrue(context.cacheDir.listFiles().orEmpty().isEmpty())
    }

    private fun saveCopy(): Uri {
        lateinit var uri: Uri
        runTest {
            uri = repository.saveCopy(bitmap = bitmap, source = source, format = SaveFormat.Jpeg)
        }
        return uri
    }

    private fun encodedPicture(): List<Byte> {
        val picture = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, picture))
        return picture.toByteArray().toList()
    }

    private fun stubMediaStore(insertedUri: Uri?) {
        every { contentResolver.insert(any(), any()) } returns insertedUri
        every { contentResolver.openOutputStream(copyUri) } returns savedImage
        every { contentResolver.update(copyUri, any(), null, null) } returns 1
    }

    companion object {
        private val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        private val copyUri = Uri.parse("content://media/external/images/media/8")
        private val sourceUri = Uri.parse("content://media/external/images/media/7")
        private val source = UriMedia(
            id = 7L,
            label = "photo.jpg",
            uri = sourceUri,
            path = "/storage/emulated/0/DCIM/photo.jpg",
            relativePath = "DCIM/",
            albumID = 1L,
            albumLabel = "DCIM",
            timestamp = 0L,
            takenTimestamp = Instant.parse("2024-05-06T05:08:09Z").toEpochMilli(),
            fullDate = "",
            mimeType = "image/jpeg",
            favorite = 0,
            trashed = 0,
            size = 0L,
        )
    }
}
