package org.qaqrevival.amr

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.qaqrevival.amr.core.AppGraph
import org.qaqrevival.amr.core.GraphController
import org.qaqrevival.amr.work.Notifications
import org.qaqrevival.amr.work.UpdateCheckWorker

class AmrApplication : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        controller = GraphController(graph)
        Notifications.createChannels(this)
        graph.scope.launch(Dispatchers.IO) {
            graph.settings.retentionDays.distinctUntilChanged().collect { graph.log.setRetention(it) }
        }
        graph.scope.launch {
            graph.catalog.load()
            graph.deviceCatalog.prepare()
            graph.library.load(ready = !graph.upgrade.needed)
            launch { graph.deviceCatalog.observe() }
            graph.importer.cleanupStale()
            launch(Dispatchers.IO) { graph.upgrade.cleanUp() }
            graph.operations.upgradeLibrary()
            graph.operations.redrawPreviews()
        }
        graph.scope.launch {
            graph.settings.settings
                .map { it.backgroundCheck to it.checkIntervalHours }
                .distinctUntilChanged()
                .collect { (enabled, hours) -> UpdateCheckWorker.schedule(this@AmrApplication, enabled, hours) }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(128L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    companion object {
        lateinit var graph: AppGraph
            private set
        lateinit var controller: GraphController
            private set
    }
}
