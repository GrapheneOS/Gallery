package com.dot.gallery.feature_node.data.repository

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.dot.gallery.feature_node.data.model.Media
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaRepositoryMoveTest {

    private val contentResolver = mockk<ContentResolver>()
    private val repository = createRepository()

    @Test
    fun moveMedia_sourceOnAnotherVolumeDeleted_keepsCopy() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(sourceUri, null, null) } returns 1

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertTrue(moved)
            verify(exactly = 0) { contentResolver.delete(destinationUri, null, null) }
        }
    }

    @Test
    fun moveMedia_sourceOnAnotherVolumeNotDeleted_removesCopy() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(sourceUri, null, null) } returns 0
            every { contentResolver.openFileDescriptor(sourceUri, "r") } returns
                    mockk(relaxed = true)

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertFalse(moved)
            verify(exactly = 1) { contentResolver.delete(destinationUri, null, null) }
        }
    }

    @Test
    fun moveMedia_sourceDeletionDenied_removesCopy() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(sourceUri, null, null) } throws SecurityException()
            every { contentResolver.openFileDescriptor(sourceUri, "r") } returns
                    mockk(relaxed = true)

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertFalse(moved)
            verify(exactly = 1) { contentResolver.delete(destinationUri, null, null) }
        }
    }

    @Test
    fun moveMedia_sourceAlreadyGone_keepsCopy() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(sourceUri, null, null) } returns 0
            every { contentResolver.openFileDescriptor(sourceUri, "r") } throws
                    FileNotFoundException()

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertTrue(moved)
            verify(exactly = 0) { contentResolver.delete(destinationUri, null, null) }
        }
    }

    @Test
    fun moveMedia_sourceStateUnknown_keepsBothFiles() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(sourceUri, null, null) } returns 0
            every { contentResolver.openFileDescriptor(sourceUri, "r") } returns null

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertFalse(moved)
            verify(exactly = 0) { contentResolver.delete(destinationUri, null, null) }
        }
    }

    @Test
    fun moveMedia_cancelledWhileCopying_removesCopyAndKeepsSource() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.delete(destinationUri, null, null) } returns 1
            val move = launch(start = CoroutineStart.LAZY) {
                repository.moveMedia(media = media, newPath = SD_CARD_PATH)
            }
            every { contentResolver.openInputStream(sourceUri) } answers {
                move.cancel()
                ByteArrayInputStream(byteArrayOf(1, 2, 3))
            }

            move.join()

            verify(exactly = 1) { contentResolver.delete(destinationUri, null, null) }
            verify(exactly = 0) { contentResolver.delete(sourceUri, null, null) }
        }
    }

    @Test
    fun moveMedia_unfinishedCopyNotDeleted_returnsFalse() {
        runTest {
            stubPublishedCopy()
            every { contentResolver.openOutputStream(destinationUri) } throws IOException()
            every { contentResolver.delete(destinationUri, null, null) } throws
                    IllegalArgumentException("Volume not found")

            val moved = repository.moveMedia(media = media, newPath = SD_CARD_PATH)

            assertFalse(moved)
        }
    }

    private fun stubPublishedCopy() {
        every { contentResolver.getType(sourceUri) } returns "image/jpeg"
        every { contentResolver.insert(any(), any()) } returns destinationUri
        every { contentResolver.openInputStream(sourceUri) } returns
                ByteArrayInputStream(byteArrayOf(1, 2, 3))
        every { contentResolver.openOutputStream(destinationUri) } returns ByteArrayOutputStream()
        every { contentResolver.query(any(), any(), any(), any(), any()) } returns null
        every { contentResolver.query(any(), any(), any(), any()) } returns null
        every { contentResolver.update(destinationUri, any(), null, null) } returns 1
    }

    private fun createRepository(): MediaRepository {
        val context = mockk<Context>()
        every { context.contentResolver } returns contentResolver

        return MediaRepositoryImpl(
            context = context,
            workManager = mockk(),
            mediaCopyScheduler = mockk(),
            database = mockk(),
            isolatedParser = mockk(),
        )
    }

    private companion object {
        const val SD_CARD_PATH = "/storage/71F8-2C0A/Pictures/Trip/"

        val sourceUri: Uri = Uri.parse("content://media/external_primary/images/media/1")
        val destinationUri: Uri = Uri.parse("content://media/71f8-2c0a/images/media/2")

        val media = Media.UriMedia(
            id = 1L,
            label = "photo.jpg",
            uri = sourceUri,
            path = "/storage/emulated/0/DCIM/Camera/photo.jpg",
            relativePath = "DCIM/Camera/",
            albumID = 1L,
            albumLabel = "Camera",
            timestamp = 0L,
            fullDate = "",
            mimeType = "image/jpeg",
            favorite = 0,
            trashed = 0,
            size = 3L,
        )
    }
}
