package org.qaqrevival.amr.core

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.qaqrevival.amr.catalog.CharacterCatalog
import org.qaqrevival.amr.catalog.DeviceCatalog
import org.qaqrevival.amr.engine.AppliedStore
import org.qaqrevival.amr.engine.ApplyEngine
import org.qaqrevival.amr.engine.BackupStore
import org.qaqrevival.amr.game.GameRepository
import org.qaqrevival.amr.library.LibraryUpgrade
import org.qaqrevival.amr.library.ModImporter
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.privileged.AccessManager
import org.qaqrevival.amr.work.OperationRunner
import java.io.File

/** Process-wide objects, created once by the application. */
class AppGraph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val log = OperationLog(File(app.filesDir, "logs/operations.log"), label = { tag ->
        when (tag) {
            "Archive" -> app.getString(org.qaqrevival.amr.R.string.logs_unpack)
            "Password" -> app.getString(org.qaqrevival.amr.R.string.password_label)
            "Locked" -> app.getString(org.qaqrevival.amr.R.string.password_needed)
            "Wrong" -> app.getString(org.qaqrevival.amr.R.string.password_wrong)
            "Skipped" -> app.getString(org.qaqrevival.amr.R.string.logs_skipped)
            "Hint" -> app.getString(org.qaqrevival.amr.R.string.logs_hint_ok)
            "Manual" -> app.getString(org.qaqrevival.amr.R.string.logs_manual_ok)
            "Import" -> app.getString(org.qaqrevival.amr.R.string.logs_import)
            "Access" -> app.getString(org.qaqrevival.amr.R.string.logs_access)
            "Apply" -> app.getString(org.qaqrevival.amr.R.string.logs_apply)
            "Restore" -> app.getString(org.qaqrevival.amr.R.string.logs_restore)
            "Start" -> app.getString(org.qaqrevival.amr.R.string.logs_start)
            "Result" -> app.getString(org.qaqrevival.amr.R.string.logs_result)
            "Catalog" -> app.getString(org.qaqrevival.amr.R.string.logs_catalog)
            "Operation" -> app.getString(org.qaqrevival.amr.R.string.logs_operation)
            else -> tag
        }
    })
    val settings = SettingsRepository(app, scope, log)
    val access = AccessManager(app, settings, log)
    val catalog = CharacterCatalog(app)
    // Resolve external storage once on the library worker, not three times on the UI thread.
    private val storage by lazy { app.getExternalFilesDir(null) ?: app.filesDir }
    val library = ModLibrary(app, log) { storage }
    val parts by lazy { org.qaqrevival.amr.library.PartCatalog(File(app.cacheDir, "parts")) }
    val backups by lazy { BackupStore(File(storage, "backups")) }
    val applied = AppliedStore(app)
    val media by lazy { org.qaqrevival.amr.library.AndroidViewerMedia(app) }
    val engine by lazy {
        ApplyEngine(library, backups, applied, log, codecProvider = {
            val stock = app.assets.open("stock_pc.bin").use { org.qaqrevival.amr.unity.assets.StockTextures(it.readBytes()) }
            val png by lazy { app.assets.open("stock_png.bin").use { org.qaqrevival.amr.library.PngStock(it.readBytes()) } }
            org.qaqrevival.amr.unity.merge.TextureCodec(stock, { bundle, key, pixels -> png.matches(bundle, key, pixels) }) { texture ->
                media.decode(texture, maxOf(texture.width, texture.height))?.argb
            }
        }, qualityProvider = settings::readQuality, texts = ContextTexts(app))
    }
    val upgrade by lazy {
        LibraryUpgrade(library, File(app.filesDir, "state/mods.json"), File(storage, "library-backup"), log, engine::rewriteLayers)
    }
    val importer by lazy { ModImporter(app, library, catalog, engine, log, media) }
    val partThumbnails by lazy { org.qaqrevival.amr.library.PartThumbnails(File(app.cacheDir, "part-thumbnails"), media, scope) }
    val games = GameRepository(app, settings, access)
    val deviceCatalog = DeviceCatalog(File(app.filesDir, "catalog"), games, catalog, library, log)
    val operations = OperationRunner(app, this, scope)
    val appUpdates = AppUpdates()
}
