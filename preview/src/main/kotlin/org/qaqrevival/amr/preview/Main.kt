package org.qaqrevival.amr.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.qaqrevival.amr.core.AppLanguage
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrRoot
import java.io.File

/**
 * `run` opens the app in a phone-sized window on sample data.
 * F1 cycles the language, F2 the theme, F3 the scenario; Esc goes back.
 *
 * `run --args="shots <dir> [dark] [en] [noglass] [size=1280x800] [only=a,b]"` writes screenshots instead.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "shots") {
        Shots.run(args.drop(1))
        return
    }
    val data = File(System.getProperty("java.io.tmpdir"), "amr-preview")
    application {
        var scenario by remember { mutableStateOf(Scenario.NORMAL) }
        val scope = rememberCoroutineScope()
        val controller = remember(scenario) { FakeController(scope, scenario, data) }
        Window(
            onCloseRequest = ::exitApplication,
            title = "AMR preview · ${scenario.name.lowercase()}",
            state = rememberWindowState(size = DpSize(428.dp, 930.dp)),
            onKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown) return@Window false
                when (event.key) {
                    Key.F1 -> controller.setLanguage(AppLanguage.entries[(controller.language.value.ordinal + 1) % AppLanguage.entries.size])
                    Key.F2 -> controller.setTheme(if (controller.settings.value.themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK)
                    Key.F3 -> scenario = Scenario.entries[(scenario.ordinal + 1) % Scenario.entries.size]
                    else -> return@Window false
                }
                true
            },
        ) {
            androidx.compose.runtime.key(scenario) { AmrRoot(controller) }
        }
    }
}
