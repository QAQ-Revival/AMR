package org.qaqrevival.amr

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.qaqrevival.amr.core.GraphController
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.ui.AmrRoot
import org.qaqrevival.amr.work.AppVisibility

class MainActivity : ComponentActivity(), GraphController.Host {
    private val controller get() = AmrApplication.controller

    private val logDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        controller.onLogDestination(it)
    }

    override fun pickLogDestination() {
        logDestination.launch("AMR-${java.time.LocalDate.now()}.txt")
    }

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) import(uris)
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val name = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null } ?: "mod"
            controller.offerImport(listOf(ImportSource.Folder(uri, name)))
        }
    }
    private val viewerPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        controller.onViewerFilesPicked(uris)
    }
    private val imagesPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        controller.onPreviewImages(uris)
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        controller.onNotificationPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        controller.host = this
        setContent { AmrRoot(controller) }
        // The older library is back: this version would convert it again, so it does not stay open.
        lifecycleScope.launch {
            controller.closing.first { it }
            finishAndRemoveTask()
            Process.killProcess(Process.myPid())
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.visible = true
    }

    override fun onResume() {
        super.onResume()
        // Game discovery and both update checks can contend with the first composition.
        window.decorView.post {
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) controller.onResume()
        }
    }

    override fun onStop() {
        AppVisibility.visible = false
        super.onStop()
    }

    override fun onDestroy() {
        if (controller.host === this) controller.host = null
        super.onDestroy()
    }

    override fun pickImport(folder: Boolean) {
        runCatching { if (folder) folderPicker.launch(null) else importPicker.launch(arrayOf("*/*")) }
    }

    override fun pickViewerFiles() {
        runCatching { viewerPicker.launch(arrayOf("*/*")) }
    }

    override fun pickPreviewImages() {
        imagesPicker.launch(arrayOf("image/*"))
    }

    override fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun import(uris: List<Uri>) {
        controller.offerImport(uris.map { ImportSource.Document(it, it.lastPathSegment ?: "mod") })
    }

    /** Requests from the launcher shortcuts, notifications and the share sheet. */
    private fun handle(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { import(listOf(it)) }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                if (uris.isNotEmpty()) import(uris)
            }
            Intent.ACTION_VIEW -> intent.data?.let { import(listOf(it)) }
            ACTION_IMPORT -> window.decorView.post { pickImport(folder = false) }
            ACTION_REPAIR -> controller.repair()
            ACTION_LAUNCH -> controller.launchGame()
        }
    }

    companion object {
        const val ACTION_IMPORT = "org.qaqrevival.amr.action.IMPORT"
        const val ACTION_REPAIR = "org.qaqrevival.amr.action.REPAIR"
        const val ACTION_LAUNCH = "org.qaqrevival.amr.action.LAUNCH"
    }
}
