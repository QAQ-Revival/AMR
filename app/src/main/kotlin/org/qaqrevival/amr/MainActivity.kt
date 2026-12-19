package org.qaqrevival.amr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.ui.AmrRoot
import org.qaqrevival.amr.work.AppVisibility

/** Requests that reach the UI from launcher shortcuts, notifications and the share sheet. */
sealed interface ExternalRequest {
    data object PickImport : ExternalRequest
    data object Repair : ExternalRequest
    data object Launch : ExternalRequest
}

class MainActivity : ComponentActivity() {
    private val requests = MutableSharedFlow<ExternalRequest>(replay = 1, extraBufferCapacity = 4)
    val externalRequests: SharedFlow<ExternalRequest> = requests.asSharedFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        setContent { AmrRoot(externalRequests) }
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

    override fun onStop() {
        AppVisibility.visible = false
        super.onStop()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val runner = AmrApplication.graph.operations
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (uri != null) runner.import(listOf(ImportSource.Document(uri, uri.lastPathSegment ?: "mod")))
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                if (uris.isNotEmpty()) runner.import(uris.map { ImportSource.Document(it, it.lastPathSegment ?: "mod") })
            }
            Intent.ACTION_VIEW -> intent.data?.let { runner.import(listOf(ImportSource.Document(it, it.lastPathSegment ?: "mod"))) }
            ACTION_IMPORT -> requests.tryEmit(ExternalRequest.PickImport)
            ACTION_REPAIR -> requests.tryEmit(ExternalRequest.Repair)
            ACTION_LAUNCH -> requests.tryEmit(ExternalRequest.Launch)
        }
    }

    companion object {
        const val ACTION_IMPORT = "org.qaqrevival.amr.action.IMPORT"
        const val ACTION_REPAIR = "org.qaqrevival.amr.action.REPAIR"
        const val ACTION_LAUNCH = "org.qaqrevival.amr.action.LAUNCH"
    }
}
