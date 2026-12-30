package com.dot.gallery.core.sandbox

import android.app.Application
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
    fun removeMetadata_serviceDies_failsWithoutWaitingForReply() {
        val context = mockContext(service = DyingService())
        val parser = IsolatedMetadataParser(context = context)

        assertThrows(IOException::class.java) {
            removeMetadata(parser = parser, destination = temporaryFolder.newFile())
        }

        verify(exactly = 1) { context.unbindService(any()) }
    }

    @Test
    fun removeMetadata_destinationCannotBeOpened_closesSource() {
        val source = temporaryFolder.newFile()
        val destination = File(temporaryFolder.root, "missing/cleaned")
        val sourceDescriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val parser = IsolatedMetadataParser(context = mockContext(service = Binder()))
        mockkStatic(ParcelFileDescriptor::class)
        try {
            every { ParcelFileDescriptor.open(source, any()) } returns sourceDescriptor
            every { ParcelFileDescriptor.open(destination, any()) } throws FileNotFoundException()

            assertThrows(FileNotFoundException::class.java) {
                removeMetadata(parser = parser, source = source, destination = destination)
            }
        } finally {
            unmockkStatic(ParcelFileDescriptor::class)
        }

        assertFalse(sourceDescriptor.fileDescriptor.valid())
    }

    @Test
    fun ensureBound_serviceDiedBeforeMainThreadKnows_waitsForNewService() {
        val service = mockk<IBinder> {
            every { isBinderAlive } returns true
            every { queryLocalInterface(any()) } returns null
        }
        val hasNewService = AtomicBoolean()
        val context = mockk<Context> {
            every { packageName } returns "com.dot.gallery"
            every { bindService(any(), any<ServiceConnection>(), any<Int>()) } answers {
                arg<ServiceConnection>(1).onServiceConnected(null, service)
                true
            } andThenAnswer {
                val connection = arg<ServiceConnection>(1)
                thread {
                    Thread.sleep(CONNECTION_DELAY_MS)
                    hasNewService.set(true)
                    connection.onServiceConnected(null, Binder())
                }
                true
            }
        }
        val parser = IsolatedMetadataParser(context = context)
        runBlocking { parser.ensureBound() }
        every { service.isBinderAlive } returns false

        runBlocking { parser.ensureBound() }

        assertTrue(hasNewService.get())
    }

    private fun removeMetadata(
        parser: IsolatedMetadataParser,
        source: File = temporaryFolder.newFile(),
        destination: File,
    ) {
        runBlocking {
            withTimeout(3.seconds) {
                parser.removeMetadata(
                    source = source,
                    destination = destination,
                    mediaId = 7L,
                    mode = MetadataRemovalMode.ALL,
                )
            }
        }
    }

    private fun mockContext(service: IBinder): Context {
        return mockk {
            every { packageName } returns "com.dot.gallery"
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

    companion object {
        private const val CONNECTION_DELAY_MS = 150L
    }
}
