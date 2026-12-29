package com.dot.gallery.core.workers

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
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
internal class RotateMediaWorkerTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val uri = Uri.parse("content://photos/1")
    private val original = Base64.getDecoder().decode(JPEG_WITHOUT_EXIF)
    private val contentResolver = mockk<ContentResolver>()
    private lateinit var photo: File

    @Before
    fun setUp() {
        photo = temporaryFolder.newFile().apply { writeBytes(original) }
        every { contentResolver.openInputStream(uri) } answers { photo.inputStream() }
        every { contentResolver.openAssetFileDescriptor(uri, "r") } answers {
            AssetFileDescriptor(openPhoto(mode = "r"), 0L, photo.length())
        }
        every { contentResolver.openFileDescriptor(uri, "rw") } answers { openPhoto(mode = "rw") }
    }

    @Test
    fun doWork_writingFails_restoresOriginal() {
        every { contentResolver.openFileDescriptor(uri, "wt") } answers {
            photo.writeBytes(ByteArray(0))
            openPhoto(mode = "r")
        } andThenAnswer {
            openPhoto(mode = "wt")
        }

        runTest {
            val result = createWorker().doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertArrayEquals(original, photo.readBytes())
        }
    }

    private fun openPhoto(mode: String): ParcelFileDescriptor {
        return ParcelFileDescriptor.open(photo, ParcelFileDescriptor.parseMode(mode))
    }

    private fun createWorker(): RotateMediaWorker {
        val application = RuntimeEnvironment.getApplication()
        val context = object : ContextWrapper(application) {
            override fun getContentResolver(): ContentResolver {
                return this@RotateMediaWorkerTest.contentResolver
            }
        }
        val workerFactory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker {
                return RotateMediaWorker(appContext = context, parameters = workerParameters)
            }
        }
        return TestListenableWorkerBuilder<RotateMediaWorker>(application)
            .setInputData(
                workDataOf(
                    RotateMediaWorker.KEY_MEDIA_URI to "$uri",
                    RotateMediaWorker.KEY_ROTATION_DEGREES to 90,
                    RotateMediaWorker.KEY_MIME_TYPE to "image/jpeg",
                ),
            )
            .setWorkerFactory(workerFactory)
            .build()
    }

    private companion object {
        /** Only the segments that rotation reads, without a picture. */
        private const val JPEG_WITHOUT_EXIF = "/9j/2gACAQL/2Q=="
    }
}
