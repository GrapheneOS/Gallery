package com.dot.gallery.feature_node.data.repository

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.room.Room
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.sandbox.IsolatedMetadataParser
import com.dot.gallery.core.sandbox.IsolatedMetadataService
import com.dot.gallery.feature_node.data.data_source.InternalDatabase
import com.dot.gallery.feature_node.data.model.Media
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class MediaRepositoryMetadataTest {

    private val context = RuntimeEnvironment.getApplication()
    private val database = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val isolatedParser = mockk<IsolatedMetadataParser>()
    private val repository = MediaRepositoryImpl(
        context = context,
        workManager = mockk(),
        mediaCopyScheduler = mockk(),
        database = database,
        isolatedParser = isolatedParser,
        metadataRemovalRepository = mockk(relaxUnitFun = true),
    )

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun removeMetadata_fileReadAgain_replacesStoredLocation() {
        runTest {
            storeLocation()
            stubParsing(result = imageMetadata())

            repository.removeMetadata(media = media, mode = MetadataRemovalMode.LOCATION)

            val stored = database.getMetadataDao().getCoreMetadata(id = media.id)
            assertNotNull(stored)
            assertNull(stored?.gpsLatitude)
        }
    }

    @Test
    fun removeMetadata_fileCannotBeReadAgain_forgetsStoredMetadata() {
        runTest {
            storeLocation()
            stubParsing(result = null)

            repository.removeMetadata(media = media, mode = MetadataRemovalMode.LOCATION)

            assertNull(database.getMetadataDao().getCoreMetadata(id = media.id))
            assertEquals(emptyList<Long>(), database.getMetadataDao().getProcessedMediaIds().first())
        }
    }

    private suspend fun storeLocation() {
        val metadata = imageMetadata().apply {
            putDouble(IsolatedMetadataService.KEY_GPS_LAT, 47.37)
            putDouble(IsolatedMetadataService.KEY_GPS_LON, 8.54)
        }
        stubParsing(result = metadata)
        repository.collectMetadataFor(media = media)
        checkNotNull(database.getMetadataDao().getCoreMetadata(id = media.id)?.gpsLatitude)
    }

    private fun imageMetadata(): Bundle {
        return Bundle().apply {
            putInt(IsolatedMetadataService.KEY_IMAGE_WIDTH, 8)
            putInt(IsolatedMetadataService.KEY_IMAGE_HEIGHT, 8)
        }
    }

    private fun stubParsing(result: Bundle?) {
        coEvery { isolatedParser.parseImageMetadata(any(), any()) } returns result
        coEvery { isolatedParser.parseImageMetadataPerFile(any(), any(), any()) } returns result
    }

    companion object {
        private val media = Media.UriMedia(
            id = 42L,
            label = "photo.jpg",
            uri = Uri.parse("content://media/external_primary/images/media/42"),
            path = "",
            relativePath = "Pictures/",
            albumID = 1L,
            albumLabel = "Pictures",
            timestamp = 1L,
            fullDate = "",
            mimeType = "image/jpeg",
            favorite = 0,
            trashed = 0,
            size = 1L,
        )
    }
}
