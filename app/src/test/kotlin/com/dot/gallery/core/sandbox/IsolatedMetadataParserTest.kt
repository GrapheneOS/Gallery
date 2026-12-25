package com.dot.gallery.core.sandbox

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class IsolatedMetadataParserTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(testDispatcher = UnconfinedTestDispatcher())

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun readCaptureDetails_serviceDies_failsWithoutWaitingForReply() {
        val image = temporaryFolder.newFile()
        val context = mockContext(service = DyingService(), image = image)
        val parser = IsolatedMetadataParser(context = context)

        assertThrows(IOException::class.java) {
            runBlocking {
                withTimeout(3.seconds) {
                    parser.readCaptureDetails(uri = Uri.fromFile(image), mediaId = 7L)
                }
            }
        }

        verify(exactly = 1) { context.unbindService(any()) }
    }

    @Test
    fun bindPerFile_sharedServiceBound_usesDifferentIntents() {
        val sharedIntent = slot<Intent>()
        val perFileIntents = mutableListOf<Intent>()
        val context = mockk<Context> {
            every { packageName } returns "com.dot.gallery"
            every { bindService(capture(sharedIntent), any<ServiceConnection>(), any<Int>()) } answers {
                secondArg<ServiceConnection>().onServiceConnected(null, Binder())
                true
            }
            every { bindIsolatedService(capture(perFileIntents), any<Int>(), any(), any(), any()) } answers {
                arg<ServiceConnection>(4).onServiceConnected(null, Binder())
                true
            }
        }
        val parser = IsolatedMetadataParser(context = context)

        runBlocking {
            parser.bindPerFile(mediaId = 7L)
            parser.bindPerFile(mediaId = 8L)
            parser.ensureBound()
        }

        val (first, second) = perFileIntents
        assertFalse(first.filterEquals(sharedIntent.captured))
        assertFalse(second.filterEquals(sharedIntent.captured))
        assertFalse(first.filterEquals(second))
    }

    private fun mockContext(service: IBinder, image: File): Context {
        val resolver = mockk<ContentResolver> {
            every { openFileDescriptor(any(), "r") } returns
                    ParcelFileDescriptor.open(image, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        return mockk {
            every { packageName } returns "com.dot.gallery"
            every { contentResolver } returns resolver
            every { bindIsolatedService(any(), any<Int>(), any(), any(), any()) } answers {
                arg<ServiceConnection>(4).onServiceConnected(null, service)
                true
            }
            every { unbindService(any()) } just Runs
        }
    }

    /** Dies on the first request instead of replying to it. */
    private class DyingService : Binder() {
        private var deathRecipient: IBinder.DeathRecipient? = null

        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
            deathRecipient = recipient
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            deathRecipient?.binderDied()
            return true
        }
    }
}
