package com.dot.gallery.core.sandbox

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import com.dot.gallery.testutil.MainDispatcherRule
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class IsolatedMetadataParserTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(testDispatcher = UnconfinedTestDispatcher())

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
}
