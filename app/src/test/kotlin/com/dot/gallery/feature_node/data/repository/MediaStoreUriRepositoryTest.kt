package com.dot.gallery.feature_node.data.repository

import android.content.ContentResolver
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.feature_node.data.data_source.mediastore.MediaQuery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
internal class MediaStoreUriRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val contentResolver = mockk<ContentResolver>()

    @Test
    fun replaceFileUris_replacesKnownPhotosAndVideos() {
        runTest {
            val photo = temporaryFolder.newFile("photo with space.jpg").canonicalFile
            val video = temporaryFolder.newFile("video.mp4").canonicalFile
            mockMediaStore(photo, 10L, "image/jpeg", "external_primary")
            mockMediaStore(video, 11L, "video/mp4", "1234-5678")

            val uris = repository().replaceFileUris(
                uris = listOf(Uri.fromFile(photo), Uri.fromFile(video)),
            )

            assertEquals(
                listOf(
                    Uri.parse("content://media/external_primary/images/media/10"),
                    Uri.parse("content://media/1234-5678/video/media/11"),
                ),
                uris,
            )
        }
    }

    @Test
    fun replaceFileUris_findsFileSentThroughSymbolicLink() {
        runTest {
            val folder = temporaryFolder.newFolder("emulated").canonicalFile
            val photo = File(folder, "photo.jpg").apply { createNewFile() }
            val link = File(temporaryFolder.root, "sdcard")
            Files.createSymbolicLink(link.toPath(), folder.toPath())
            mockMediaStore(photo, 10L, "image/jpeg", "external_primary")

            val uris = repository().replaceFileUris(
                uris = listOf(Uri.fromFile(File(link, "photo.jpg"))),
            )

            assertEquals(
                listOf(Uri.parse("content://media/external_primary/images/media/10")),
                uris,
            )
        }
    }

    @Test
    fun replaceFileUris_keepsFileUnknownToMediaStore() {
        runTest {
            val fileUri = Uri.fromFile(temporaryFolder.newFile("hidden.jpg"))
            every {
                contentResolver.query(any(), any(), any(), any(), any())
            } returns MatrixCursor(PROJECTION)

            val uris = repository().replaceFileUris(uris = listOf(fileUri))

            assertEquals(listOf(fileUri), uris)
        }
    }

    @Test
    fun replaceFileUris_keepsContentUrisWithoutQueryingMediaStore() {
        runTest {
            val contentUris = listOf(
                Uri.parse("content://media/external/images/media/10"),
                Uri.parse("content://example/photo"),
            )

            val uris = repository().replaceFileUris(uris = contentUris)

            assertEquals(contentUris, uris)
            verify(exactly = 0) {
                contentResolver.query(any(), any(), any(), any(), any())
            }
        }
    }

    private fun mockMediaStore(
        file: File,
        id: Long,
        mimeType: String,
        volumeName: String,
    ) {
        every {
            contentResolver.query(
                MediaQuery.MediaStoreFileUri,
                PROJECTION,
                any(),
                arrayOf(file.path),
                null,
            )
        } answers {
            MatrixCursor(PROJECTION).apply {
                addRow(arrayOf<Any>(id, mimeType, volumeName))
            }
        }
    }

    private fun TestScope.repository(): MediaStoreUriRepository {
        return MediaStoreUriRepositoryImpl(
            contentResolver = contentResolver,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
    }

    companion object {
        private val PROJECTION = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.VOLUME_NAME,
        )
    }
}
