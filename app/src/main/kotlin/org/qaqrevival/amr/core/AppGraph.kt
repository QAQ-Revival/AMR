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
import org.qaqrevival.amr.library.ModImporter
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.privileged.AccessManager
import org.qaqrevival.amr.work.OperationRunner
import java.io.File

/** Process-wide objects, created once by the application. */
class AppGraph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(app, scope)
    val log = OperationLog(File(app.filesDir, "logs/operations.log"))
    val access = AccessManager(app)
    val catalog = CharacterCatalog(app)
    val library = ModLibrary(app)
    val parts = org.qaqrevival.amr.library.PartCatalog(library, File(app.cacheDir, "parts"))
    val backups = BackupStore(app)
    val applied = AppliedStore(app)
    val engine = ApplyEngine(library, backups, applied, log, ContextTexts(app))
    val media = org.qaqrevival.amr.library.AndroidViewerMedia(app)
    val importer = ModImporter(app, library, catalog, engine, log, media)
    val partThumbnails = org.qaqrevival.amr.library.PartThumbnails(File(app.cacheDir, "part-thumbnails"), media, scope)
    val games = GameRepository(app, settings, access)
    val deviceCatalog = DeviceCatalog(File(app.filesDir, "catalog"), games, catalog, library, log)
    val operations = OperationRunner(app, this, scope)
    val appUpdates = AppUpdates()
}
