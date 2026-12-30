package com.dot.gallery.core.sandbox

import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import com.dot.gallery.core.metadata.MetadataRemovalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class IsolatedMetadataServiceTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun removeMetadata_incompleteRequest_closesDescriptorAndRepliesWithError() {
        val replies = mutableListOf<Bundle>()
        val replyHandler = Handler(Looper.getMainLooper()) { message -> replies.add(message.data) }
        val service = Robolectric.buildService(IsolatedMetadataService::class.java).create().get()
        val keys = listOf(IsolatedMetadataService.KEY_PFD, IsolatedMetadataService.KEY_OUTPUT_PFD)

        for (key in keys) {
            val descriptor = ParcelFileDescriptor.open(
                temporaryFolder.newFile(),
                ParcelFileDescriptor.MODE_READ_WRITE,
            )
            val request = Message.obtain().apply {
                what = IsolatedMetadataService.MSG_REMOVE_METADATA
                data = Bundle().apply {
                    putParcelable(key, descriptor)
                    putString(IsolatedMetadataService.KEY_REMOVAL_MODE, MetadataRemovalMode.ALL.name)
                }
                replyTo = Messenger(replyHandler)
            }

            Messenger(service.onBind(null)).send(request)
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(descriptor.fileDescriptor.valid())
        }

        assertEquals(
            listOf(true, true),
            replies.map { reply -> reply.getBoolean(IsolatedMetadataService.KEY_ERROR) },
        )
    }
}
