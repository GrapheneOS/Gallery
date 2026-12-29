package com.dot.gallery.feature_node.data.repository

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class MetadataRemovalRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()
    private val contentResolver = mockk<ContentResolver>()
    private val isolatedParser = mockk<IsolatedMetadataParser>()
    private val repository = MetadataRemovalRepositoryImpl(
        context = context,
        contentResolver = contentResolver,
        isolatedParser = isolatedParser,
        ioDispatcher = Dispatchers.Unconfined,
    )
    private lateinit var image: File

    @Before
    fun setUp() {
        image = temporaryFolder.newFile("photo.jpg")
        image.writeBytes(originalBytes)
        check(image.setLastModified(MODIFIED_TIME))
        stubImage(writeMode = ParcelFileDescriptor.MODE_READ_WRITE)
        stubCleaning { destination -> destination.writeBytes(cleanedBytes) }
        // Mocked before it is initialized, MediaStore would keep null in its constants.
        checkNotNull(MediaStore.AUTHORITY_URI)
        mockkStatic(MediaStore::class)
        every { MediaStore.getExternalVolumeNames(context) } returns setOf(VOLUME_NAME)
    }

    @After
    fun tearDown() {
        unmockkStatic(MediaStore::class)
    }

    @Test
    fun removeMetadata_success_replacesContentAndKeepsModificationTime() {
        runTest {
            removeMetadata()

            assertArrayEquals(cleanedBytes, image.readBytes())
            assertEquals(MODIFIED_TIME, image.lastModified())
            assertEquals(emptyList<File>(), workspaces())
        }
    }

    @Test
    fun removeMetadata_cleaningFails_leavesImageUntouched() {
        runTest {
            for (failure in listOf(IOException(), UnsupportedMediaFormatException(message = ""))) {
                stubCleaning { throw failure }

                val thrown = runCatching { removeMetadata() }.exceptionOrNull()

                assertSame(failure, thrown)
                assertArrayEquals(originalBytes, image.readBytes())
                assertEquals(emptyList<File>(), workspaces())
            }
        }
    }

    @Test
    fun removeMetadata_cleanedCopyIsEmpty_leavesImageUntouched() {
        runTest {
            stubCleaning { destination -> destination.writeBytes(ByteArray(0)) }

            val thrown = runCatching { removeMetadata() }.exceptionOrNull()

            assertTrue(thrown is IOException)
            assertArrayEquals(originalBytes, image.readBytes())
        }
    }

    @Test
    fun removeMetadata_imageEditedMeanwhile_keepsTheEdit() {
        runTest {
            val editedBytes = originalBytes.reversedArray()
            stubCleaning { destination ->
                destination.writeBytes(cleanedBytes)
                image.writeBytes(editedBytes)
            }

            val thrown = runCatching { removeMetadata() }.exceptionOrNull()

            assertTrue(thrown is IOException)
            assertArrayEquals(editedBytes, image.readBytes())
        }
    }

    @Test
    fun removeMetadata_storageRemovedMeanwhile_failsWithIOException() {
        runTest {
            every { contentResolver.query(any(), any(), any(), any(), any()) } throws IllegalArgumentException()

            val thrown = runCatching { removeMetadata() }.exceptionOrNull()

            assertTrue(thrown is IOException)
            assertEquals(emptyList<File>(), workspaces())
        }
    }

    @Test
    fun removeMetadata_originalCannotBePutBack_reportsDamageAndKeepsOriginal() {
        runTest {
            stubImage(writeMode = ParcelFileDescriptor.MODE_READ_ONLY)

            val thrown = runCatching { removeMetadata() }.exceptionOrNull()

            assertTrue(thrown is DamagedImageException)
            assertArrayEquals(originalBytes, File(workspaces().single(), "original").readBytes())
        }
    }

    @Test
    fun recover_imageLeftDamaged_savesOriginalAsNewImage() {
        runTest {
            val recoveredImage = temporaryFolder.newFile()
            val values = slot<ContentValues>()
            every { contentResolver.insert(any(), capture(values)) } returns recoveredUri
            stubRecoveredImage(file = recoveredImage)
            every { contentResolver.update(recoveredUri, any(), null, null) } returns 1
            interruptReplacement()
            image.writeBytes(cleanedBytes.copyOf(newSize = 2))

            repository.recoverInterruptedRemovals()

            assertArrayEquals(originalBytes, recoveredImage.readBytes())
            assertEquals("photo.jpg", values.captured.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
            assertEquals("image/jpeg", values.captured.getAsString(MediaStore.MediaColumns.MIME_TYPE))
            assertEquals(emptyList<File>(), workspaces())
        }
    }

    @Test
    fun recover_imageOnSecondaryVolume_savesOriginalThere() {
        runTest {
            val collection = slot<Uri>()
            every { contentResolver.insert(capture(collection), any()) } returns recoveredUri
            stubRecoveredImage(file = temporaryFolder.newFile())
            every { contentResolver.update(recoveredUri, any(), null, null) } returns 1
            interruptReplacement()
            image.writeBytes(cleanedBytes.copyOf(newSize = 2))

            repository.recoverInterruptedRemovals()

            assertEquals(Uri.parse("content://media/$VOLUME_NAME/images/media"), collection.captured)
        }
    }

    @Test
    fun recover_storageRemovedMeanwhile_keepsOriginalForNextStart() {
        runTest {
            every { contentResolver.insert(any(), any()) } throws IllegalArgumentException()
            interruptReplacement()
            image.writeBytes(cleanedBytes.copyOf(newSize = 2))

            repository.recoverInterruptedRemovals()

            assertArrayEquals(originalBytes, File(workspaces().single(), "original").readBytes())
        }
    }

    @Test
    fun recover_originalMissing_addsNothingAndDeletesRecord() {
        runTest {
            interruptReplacement()
            image.writeBytes(cleanedBytes.copyOf(newSize = 2))
            check(File(workspaces().single(), "original").delete())

            repository.recoverInterruptedRemovals()

            assertEquals(emptyList<File>(), workspaces())
            verify(exactly = 0) { contentResolver.insert(any(), any()) }
        }
    }

    @Test
    fun recover_imageIsOriginalOrCleaned_addsNothing() {
        runTest {
            for (content in listOf(originalBytes, cleanedBytes)) {
                interruptReplacement()
                image.writeBytes(content)

                repository.recoverInterruptedRemovals()

                assertEquals(emptyList<File>(), workspaces())
            }
            verify(exactly = 0) { contentResolver.insert(any(), any()) }
        }
    }

    @Test
    fun recover_imageUnreachable_addsNothingAndKeepsOriginalForNextStart() {
        runTest {
            interruptReplacement()
            every { contentResolver.openFileDescriptor(imageUri, "r") } throws SecurityException()
            repository.recoverInterruptedRemovals()
            every { contentResolver.openFileDescriptor(imageUri, "r") } throws FileNotFoundException()
            every { MediaStore.getExternalVolumeNames(context) } returns emptySet()

            repository.recoverInterruptedRemovals()

            assertArrayEquals(originalBytes, File(workspaces().single(), "original").readBytes())
            verify(exactly = 0) { contentResolver.insert(any(), any()) }
        }
    }

    @Test
    fun recover_savingFails_leavesNoPendingImageAndKeepsOriginalForNextStart() {
        runTest {
            every { contentResolver.insert(any(), any()) } returns recoveredUri
            every { contentResolver.openFileDescriptor(recoveredUri, "w") } throws FileNotFoundException()
            every { contentResolver.delete(recoveredUri, null, null) } returns 1
            interruptReplacement()
            image.writeBytes(cleanedBytes.copyOf(newSize = 2))

            repository.recoverInterruptedRemovals()

            assertArrayEquals(originalBytes, File(workspaces().single(), "original").readBytes())
            verify(exactly = 1) { contentResolver.delete(recoveredUri, null, null) }
        }
    }

    @Test
    fun recover_stoppedBeforeReplacement_deletesCopies() {
        runTest {
            val workspace = File(context.noBackupFilesDir, "metadata-removal/unfinished")
            check(workspace.mkdirs())
            File(workspace, "original").writeBytes(originalBytes)
            File(workspace, "replacement.json").writeText("{\"uri\":")

            repository.recoverInterruptedRemovals()

            assertEquals(emptyList<File>(), workspaces())
        }
    }

    private suspend fun removeMetadata() {
        repository.removeMetadata(uri = imageUri, mediaId = 1L, mode = MetadataRemovalMode.ALL)
    }

    /** With a read-only descriptor neither the cleaned content nor the original can be written. */
    private suspend fun interruptReplacement() {
        stubImage(writeMode = ParcelFileDescriptor.MODE_READ_ONLY)
        image.writeBytes(originalBytes)
        check(runCatching { removeMetadata() }.exceptionOrNull() is DamagedImageException)
        check(workspaces().size == 1)
    }

    private fun stubImage(writeMode: Int) {
        every { contentResolver.openFileDescriptor(imageUri, "rw") } answers {
            ParcelFileDescriptor.open(image, writeMode)
        }
        every { contentResolver.openFileDescriptor(imageUri, "r") } answers {
            ParcelFileDescriptor.open(image, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        every { contentResolver.query(imageUri, any(), null, null, null) } answers {
            MatrixCursor(secondArg<Array<String>>()).apply {
                addRow(arrayOf(image.name, "image/jpeg", image.absolutePath, VOLUME_NAME))
            }
        }
    }

    private fun stubRecoveredImage(file: File) {
        every { contentResolver.openFileDescriptor(recoveredUri, "w") } answers {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY)
        }
    }

    private fun stubCleaning(clean: (File) -> Unit) {
        coEvery { isolatedParser.removeMetadata(any(), any(), any(), any()) } answers {
            clean(secondArg())
        }
    }

    private fun workspaces(): List<File> {
        return File(context.noBackupFilesDir, "metadata-removal").listFiles().orEmpty().toList()
    }

    companion object {
        private const val MODIFIED_TIME = 946_684_800_000L
        private const val VOLUME_NAME = "abcd-1234"
        private val imageUri = Uri.parse("content://media/external/images/media/1")
        private val recoveredUri = Uri.parse("content://media/external/images/media/2")
        private val originalBytes = ByteArray(20_000) { index -> index.toByte() }
        private val cleanedBytes = ByteArray(10_000) { index -> (index * 3).toByte() }
    }
}
