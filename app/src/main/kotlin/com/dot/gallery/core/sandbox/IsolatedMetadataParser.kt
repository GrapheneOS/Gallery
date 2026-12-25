/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.sandbox

import android.Manifest
import android.content.pm.PackageManager
import android.os.OperationCanceledException
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import com.dot.gallery.core.metadata.MetadataRemovalMode
import com.dot.gallery.core.metadata.UnsupportedMediaFormatException
import com.dot.gallery.core.metadata.captureDetailTags
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_ERROR
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_IS_UNSUPPORTED
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_IS_VIDEO
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_LABEL
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_OUTPUT_PFD
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_PFD
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_RAW_DIR_NAMES
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.KEY_REMOVAL_MODE
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_IMAGE
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_RAW_METADATA
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_PARSE_VIDEO
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_READ_CAPTURE_DETAILS
import com.dot.gallery.core.sandbox.IsolatedMetadataService.Companion.MSG_REMOVE_METADATA
import com.dot.gallery.feature_node.presentation.exif.MetadataDirectory
import com.dot.gallery.feature_node.presentation.exif.MetadataTag
import com.dot.gallery.feature_node.presentation.util.printDebug
import com.dot.gallery.feature_node.presentation.util.printWarning
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Client for [IsolatedMetadataService].
 *
 * Binds to the isolated-process service on first use, keeps the connection alive
 * for reuse. Per-file binding can fall back to the shared isolated service;
 * parsing never falls back to the app process.
 *
 */
class IsolatedMetadataParser(private val context: Context) {

    @Volatile
    private var serviceMessenger: Messenger? = null

    @Volatile
    private var bound = false

    private val bindMutex = Mutex()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            serviceMessenger = Messenger(binder)
            bound = true
            printDebug("IsolatedMetadataParser: service connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            bound = false
            printWarning("IsolatedMetadataParser: service disconnected")
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────

    suspend fun ensureBound() {
        if (bound && serviceMessenger != null) return
        bindMutex.withLock {
            if (bound && serviceMessenger != null) return
            withContext(Dispatchers.Main) {
                val intent = Intent(context, IsolatedMetadataService::class.java)
                context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }
            // Wait for connection (up to 5s)
            var attempts = 0
            while (serviceMessenger == null && attempts < 50) {
                kotlinx.coroutines.delay(100)
                attempts++
            }
            if (serviceMessenger == null) {
                printWarning("IsolatedMetadataParser: bind timed out after 5s")
            }
        }
    }

    fun unbind() {
        if (bound) {
            runCatching { context.unbindService(connection) }
            bound = false
            serviceMessenger = null
        }
    }

    // ── Per-file isolation (API 29+) ──────────────────────────────────────

    private val perFileExecutor = Executors.newSingleThreadExecutor()

    /**
     * Bind a fresh isolated instance for a single media item.
     * Call [unbindPerFile] after the parse operation completes.
     */
    suspend fun bindPerFile(mediaId: Long): PerFileConnection? {
        val instanceName = "metadata_$mediaId"
        // With equal intents Android can connect the shared binding to this process.
        val intent = Intent(context, IsolatedMetadataService::class.java).setIdentifier(instanceName)
        var perFileMessenger: Messenger? = null

        val perFileConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                perFileMessenger = Messenger(binder)
                printDebug("IsolatedMetadataParser: per-file service connected ($instanceName)")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                perFileMessenger = null
                printWarning("IsolatedMetadataParser: per-file service disconnected ($instanceName)")
            }
        }

        val bindResult = withContext(Dispatchers.Main) {
            runCatching {
                context.bindIsolatedService(
                    intent,
                    Context.BIND_AUTO_CREATE,
                    instanceName,
                    perFileExecutor,
                    perFileConnection,
                )
            }.getOrElse { exception ->
                printWarning("IsolatedMetadataParser: bindIsolatedService failed: ${exception.message}")
                false
            }
        }

        if (!bindResult) {
            return null
        }

        var attempts = 0
        while (perFileMessenger == null && attempts < 50) {
            kotlinx.coroutines.delay(100)
            attempts++
        }

        val messenger = perFileMessenger
        if (messenger == null) {
            printWarning("IsolatedMetadataParser: per-file bind timed out ($instanceName)")
            runCatching {
                context.unbindService(perFileConnection)
            }
            return null
        }

        return PerFileConnection(
            serviceConnection = perFileConnection,
            messenger = messenger,
            instanceName = instanceName,
        )
    }

    fun unbindPerFile(connection: PerFileConnection) {
        runCatching {
            context.unbindService(connection.serviceConnection)
        }
        printDebug("IsolatedMetadataParser: per-file service unbound (${connection.instanceName})")
    }

    // ── Per-file public API ───────────────────────────────────────────────

    /**
     * Parse image metadata using a per-file isolated instance.
     * Falls back to the shared isolated instance if the per-file bind fails.
     */
    suspend fun parseImageMetadataPerFile(
        uri: Uri,
        label: String,
        mediaId: Long,
    ): Bundle? {
        return withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val connection = bindPerFile(mediaId)
            if (connection == null) {
                printWarning("IsolatedMetadataParser: per-file bind failed, falling back to shared")
                return@withContext parseImageMetadata(uri, label)
            }
            try {
                val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext null

                val result = sendAndReceive(
                    messenger = connection.messenger,
                    what = MSG_PARSE_IMAGE,
                    data = Bundle().apply {
                        putParcelable(KEY_PFD, pfd)
                        putString(KEY_LABEL, label)
                    },
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                printDebug(
                    "IsolatedMetadataParser: image parse took ${elapsedMs}ms " +
                            "(per-file: ${connection.instanceName})"
                )
                result
            } finally {
                unbindPerFile(connection)
            }
        }
    }

    /**
     * Parse video metadata using a per-file isolated instance.
     * Falls back to the shared isolated instance if the per-file bind fails.
     */
    suspend fun parseVideoMetadataPerFile(uri: Uri, mediaId: Long): Bundle? {
        return withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val connection = bindPerFile(mediaId)
            if (connection == null) {
                printWarning("IsolatedMetadataParser: per-file bind failed, falling back to shared")
                return@withContext parseVideoMetadata(uri)
            }
            try {
                val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext null

                val result = sendAndReceive(
                    messenger = connection.messenger,
                    what = MSG_PARSE_VIDEO,
                    data = Bundle().apply {
                        putParcelable(KEY_PFD, pfd)
                    },
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                printDebug(
                    "IsolatedMetadataParser: video parse took ${elapsedMs}ms " +
                            "(per-file: ${connection.instanceName})"
                )
                result
            } finally {
                unbindPerFile(connection)
            }
        }
    }

    /**
     * Parse raw metadata using a per-file isolated instance.
     * Falls back to the shared isolated instance if the per-file bind fails.
     */
    suspend fun parseRawMetadataPerFile(
        uri: Uri,
        isVideo: Boolean,
        mediaId: Long,
    ): List<MetadataDirectory> {
        return withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val connection = bindPerFile(mediaId)
            if (connection == null) {
                printWarning("IsolatedMetadataParser: per-file bind failed, falling back to shared")
                return@withContext parseRawMetadata(uri, isVideo)
            }
            try {
                val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext emptyList()

                val bundle = sendAndReceive(
                    messenger = connection.messenger,
                    what = MSG_PARSE_RAW_METADATA,
                    data = Bundle().apply {
                        putParcelable(KEY_PFD, pfd)
                        putBoolean(KEY_IS_VIDEO, isVideo)
                    },
                ) ?: return@withContext emptyList()

                val result = unbundleRawMetadata(bundle)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                printDebug(
                    "IsolatedMetadataParser: raw metadata parse took ${elapsedMs}ms " +
                            "(per-file: ${connection.instanceName})"
                )
                result
            } finally {
                unbindPerFile(connection)
            }
        }
    }

    // ── Public API ────────────────────────────────────────────────────────

    /**
     * Parse image metadata via the isolated service.
     * Returns a [Bundle] with EXIF/XMP/GPS fields, or null on failure.
     */
    suspend fun parseImageMetadata(
        uri: Uri,
        label: String
    ): Bundle? = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        ensureBound()
        val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext null

        val result = sendAndReceive(MSG_PARSE_IMAGE, Bundle().apply {
            putParcelable(KEY_PFD, pfd)
            putString(KEY_LABEL, label)
        })

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        printDebug("IsolatedMetadataParser: image parse took ${elapsedMs}ms (isolated)")
        result
    }

    /**
     * Parse video metadata via the isolated service.
     * Returns a [Bundle] with video fields, or null on failure.
     */
    suspend fun parseVideoMetadata(uri: Uri): Bundle? = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        ensureBound()
        val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext null

        val result = sendAndReceive(MSG_PARSE_VIDEO, Bundle().apply {
            putParcelable(KEY_PFD, pfd)
        })

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        printDebug("IsolatedMetadataParser: video parse took ${elapsedMs}ms (isolated)")
        result
    }

    /**
     * Parse raw metadata for the "View all metadata" screen.
     * Returns a list of [MetadataDirectory] or empty list on failure.
     */
    suspend fun parseRawMetadata(uri: Uri, isVideo: Boolean): List<MetadataDirectory> =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            ensureBound()
            val pfd = context.openMetadataFileDescriptor(uri = uri) ?: return@withContext emptyList()

            val bundle = sendAndReceive(MSG_PARSE_RAW_METADATA, Bundle().apply {
                putParcelable(KEY_PFD, pfd)
                putBoolean(KEY_IS_VIDEO, isVideo)
            }) ?: return@withContext emptyList()

            val result = unbundleRawMetadata(bundle)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
            printDebug("IsolatedMetadataParser: raw metadata parse took ${elapsedMs}ms (isolated)")
            result
        }

    /**
     * Writes [source] without metadata to [destination].
     *
     * @throws UnsupportedMediaFormatException when metadata of this format cannot be removed
     * @throws IOException when the service failed or could not be reached
     */
    internal suspend fun removeMetadata(
        source: File,
        destination: File,
        mediaId: Long,
        mode: MetadataRemovalMode,
    ) {
        withContext(Dispatchers.IO) {
            withPerFileMessenger(mediaId = mediaId) { messenger ->
                val request = Bundle().apply {
                    putParcelable(
                        KEY_PFD,
                        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY),
                    )
                    putParcelable(
                        KEY_OUTPUT_PFD,
                        ParcelFileDescriptor.open(
                            destination,
                            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
                        ),
                    )
                    putString(KEY_REMOVAL_MODE, mode.name)
                }
                val reply = sendAndReceive(
                    messenger = messenger,
                    what = MSG_REMOVE_METADATA,
                    data = request,
                    timeout = removalTimeout,
                ) ?: throw IOException("The metadata service could not clean the file")
                if (reply.getBoolean(KEY_IS_UNSUPPORTED)) {
                    throw UnsupportedMediaFormatException("Metadata of this file cannot be removed")
                }
            }
        }
    }

    /**
     * Returns the values of [captureDetailTags] that the image has.
     *
     * @throws IOException when the image could not be read
     * @throws OperationCanceledException when the provider of the image cancelled opening it
     */
    internal suspend fun readCaptureDetails(uri: Uri, mediaId: Long): Map<String, String> {
        return withContext(Dispatchers.IO) {
            withPerFileMessenger(mediaId = mediaId) { messenger ->
                val image = context.openMetadataFileDescriptor(uri = uri)
                    ?: throw FileNotFoundException("Could not open $uri")
                val reply = sendAndReceive(
                    messenger = messenger,
                    what = MSG_READ_CAPTURE_DETAILS,
                    data = Bundle().apply { putParcelable(KEY_PFD, image) },
                    timeout = captureDetailsTimeout,
                ) ?: throw IOException("The metadata service could not read the file")

                // The file may have taken the service over, so only the expected tags are used.
                captureDetailTags
                    .mapNotNull { tag -> reply.getString(tag)?.let { value -> tag to value } }
                    .toMap()
            }
        }
    }

    /** Falls back to the shared isolated process when a separate one cannot be started. */
    private suspend fun <Result> withPerFileMessenger(
        mediaId: Long,
        block: suspend (Messenger) -> Result,
    ): Result {
        val connection = bindPerFile(mediaId = mediaId)
        if (connection == null) {
            ensureBound()
        }

        try {
            val messenger = connection?.messenger
                ?: serviceMessenger
                ?: throw IOException("The metadata service is not available")
            return block(messenger)
        } finally {
            connection?.let(::unbindPerFile)
        }
    }

    // ── IPC internals ─────────────────────────────────────────────────────

    private suspend fun sendAndReceive(what: Int, data: Bundle): Bundle? {
        val messenger = serviceMessenger
        if (messenger == null) {
            closeRequestFileDescriptor(data = data)
            return null
        }

        return sendAndReceive(messenger, what, data)
    }

    private suspend fun sendAndReceive(
        messenger: Messenger,
        what: Int,
        data: Bundle,
        timeout: Duration = serviceTimeout,
    ): Bundle? {
        val reply = CompletableDeferred<Bundle?>()
        val replyHandler = Handler(Looper.getMainLooper()) { msg ->
            val result = msg.data
            if (result.getBoolean(KEY_ERROR, false)) {
                val errorMsg = result.getString(
                    IsolatedMetadataService.Companion.KEY_ERROR_MESSAGE,
                    "Unknown error"
                )
                printWarning("IsolatedMetadataParser: service error: $errorMsg")
                reply.complete(null)
            } else {
                reply.complete(result)
            }
            true
        }
        // A damaged file can crash the service, which then never replies.
        val deathRecipient = IBinder.DeathRecipient {
            printWarning("IsolatedMetadataParser: service died")
            reply.complete(null)
        }
        val msg = Message.obtain().apply {
            this.what = what
            this.data = data
            this.replyTo = Messenger(replyHandler)
        }

        try {
            messenger.binder.linkToDeath(deathRecipient, 0)
            messenger.send(msg)
        } catch (exception: Exception) {
            printWarning("IsolatedMetadataParser: send failed: ${exception.message}")
            return null
        } finally {
            closeRequestFileDescriptor(data = data)
        }

        try {
            return withTimeoutOrNull(timeout) { reply.await() }
        } finally {
            messenger.binder.unlinkToDeath(deathRecipient, 0)
        }
    }

    private fun closeRequestFileDescriptor(data: Bundle) {
        data.classLoader = ParcelFileDescriptor::class.java.classLoader
        data.getParcelable(KEY_PFD, ParcelFileDescriptor::class.java)?.close()
        data.getParcelable(KEY_OUTPUT_PFD, ParcelFileDescriptor::class.java)?.close()
    }

    private fun unbundleRawMetadata(bundle: Bundle): List<MetadataDirectory> {
        val dirNames = bundle.getStringArrayList(KEY_RAW_DIR_NAMES) ?: return emptyList()
        return dirNames.mapIndexedNotNull { index, name ->
            val dirKey = "dir_$index"
            val tagNames = bundle.getStringArrayList("${dirKey}_names") ?: return@mapIndexedNotNull null
            val tagDescs = bundle.getStringArrayList("${dirKey}_descs") ?: return@mapIndexedNotNull null
            MetadataDirectory(
                name = name,
                tags = tagNames.zip(tagDescs).map { (n, d) -> MetadataTag(n, d) }
            )
        }
    }

    companion object {
        private val serviceTimeout = 30_000.milliseconds

        /** Reading a file of the largest accepted size and decoding it twice takes a while. */
        private val removalTimeout = 60_000.milliseconds

        /** The editor can't be closed while it waits for the details. */
        private val captureDetailsTimeout = 10_000.milliseconds
    }
}

internal fun Context.openMetadataFileDescriptor(uri: Uri): ParcelFileDescriptor? {
    fun open(descriptorUri: Uri): ParcelFileDescriptor? {
        return try {
            contentResolver.openFileDescriptor(descriptorUri, "r")
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: OperationCanceledException) {
            throw exception
        } catch (_: Exception) {
            null
        }
    }
    val requestOriginal = uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY &&
        checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (requestOriginal) {
        open(descriptorUri = MediaStore.setRequireOriginal(uri))?.let { return it }
    }
    return open(descriptorUri = uri)
}
