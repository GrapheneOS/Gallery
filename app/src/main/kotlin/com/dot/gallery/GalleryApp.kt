/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.dot.gallery.core.MediaDistributor
import com.dot.gallery.core.decoder.supportSandboxedHeifDecoder
import com.dot.gallery.core.decoder.supportSandboxedJxlDecoder
import com.dot.gallery.core.decoder.supportVideoFrame2
import com.dot.gallery.core.ml.ModelManager
import com.dot.gallery.core.sandbox.IsolatedImageDecoder
import com.dot.gallery.core.sandbox.MediaPreviewDecoder
import com.dot.gallery.core.sandbox.SandboxedDecoderHolder
import com.dot.gallery.core.workers.MetadataCollectionWorker
import com.dot.gallery.feature_node.data.repository.MediaRepository
import com.dot.gallery.feature_node.data.repository.MetadataRemovalRepository
import com.dot.gallery.feature_node.domain.use_case.AiMediaAnalysis
import com.github.panpf.sketch.PlatformContext
import com.github.panpf.sketch.SingletonSketch
import com.github.panpf.sketch.Sketch
import com.github.panpf.sketch.cache.DiskCache
import com.github.panpf.sketch.cache.MemoryCache
import com.github.panpf.sketch.decode.supportAnimatedHeif
import com.github.panpf.sketch.decode.supportAnimatedWebp
import com.github.panpf.sketch.decode.supportGif
import com.github.panpf.sketch.decode.supportSvg
import com.github.panpf.sketch.request.ImageOptions
import com.github.panpf.sketch.request.saveCellularTraffic
import com.github.panpf.sketch.request.supportPauseLoadWhenScrolling
import com.github.panpf.sketch.resize.Precision
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath

@HiltAndroidApp
class GalleryApp : Application(), SingletonSketch.Factory, Configuration.Provider {

    override fun createSketch(context: PlatformContext): Sketch = Sketch.Builder(this).apply {
        components {
            supportPauseLoadWhenScrolling()
            supportSvg()
            supportGif()
            supportVideoFrame2()
            supportAnimatedWebp()
            supportAnimatedHeif()
            supportSandboxedHeifDecoder()
            supportSandboxedJxlDecoder()
        }
        val diskCache = DiskCache.Builder(context, FileSystem.SYSTEM)
            .directory(File(context.cacheDir, "sketch").absolutePath.toPath())
            .maxSize(150 * 1024 * 1024).build()

        memoryCache {
            MemoryCache.Builder(context)
                .maxSizePercent(0.70)
                .build()
        }

        decodeParallelismLimited(maxOf(2, Runtime.getRuntime().availableProcessors().coerceAtMost(6)))

        resultCache(diskCache)
        downloadCache(diskCache)

        globalImageOptions(
            ImageOptions {
                crossfade(false)
                precision(Precision.LESS_PIXELS)
                saveCellularTraffic(false)
            }
        )
    }.build()

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    @Inject
    lateinit var workManager: WorkManager

    @Inject
    lateinit var repository: MediaRepository

    @Inject
    lateinit var mediaDistributor: MediaDistributor

    @Inject
    lateinit var modelManager: ModelManager

    @Inject
    internal lateinit var isolatedImageDecoder: IsolatedImageDecoder

    @Inject
    internal lateinit var mediaPreviewDecoder: MediaPreviewDecoder

    @Inject
    internal lateinit var aiMediaAnalysis: AiMediaAnalysis

    @Inject
    internal lateinit var metadataRemovalRepository: MetadataRemovalRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        // Isolated-process services inherit this Application class but must NOT
        // run Hilt injection (WorkManager/JobScheduler are unavailable there).
        if (getProcessName() != packageName) return

        super.onCreate()

        SandboxedDecoderHolder.init(isolatedImageDecoder)

        workManager.enqueueUniqueWork(
            uniqueWorkName = "MetadataCollection",
            existingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
            request = OneTimeWorkRequestBuilder<MetadataCollectionWorker>()
                .build()
        )

        // Initial bundled-model availability probe; UI and workers observe this result.
        appScope.launch {
            aiMediaAnalysis.initialize()
            modelManager.refreshStatus()
        }

        appScope.launch {
            metadataRemovalRepository.recoverInterruptedRemovals()
        }
    }

}
