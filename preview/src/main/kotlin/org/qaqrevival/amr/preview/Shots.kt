package org.qaqrevival.amr.preview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.qaqrevival.amr.core.AppLanguage
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrRoot
import org.qaqrevival.amr.ui.MainTab
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.work.HeldImport
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.PasswordRequest
import java.io.File

/** Renders the screens off screen and saves them as PNG files. */
object Shots {
    private const val WIDTH = 411
    private const val HEIGHT = 891
    private const val SCALE = 2f

    /** One page being driven: positions are in dp from the top left. */
    class Stage(
        private val scene: ImageComposeScene,
        val controller: FakeController,
        private val backInput: DirectNavigationEventInput,
        private val save: (String) -> Unit,
    ) {
        private var time = 0L

        /** Renders [count] frames a display refresh apart; for gestures, which need fine steps. */
        fun frames(count: Int) {
            repeat(count) {
                time += 16_000_000L
                scene.render(time)
            }
        }

        /** Lets [millis] of animation time pass, in coarse steps. */
        fun advance(millis: Int = 480) {
            repeat(millis / 48) {
                time += 48_000_000L
                scene.render(time)
            }
        }

        /** Lets animations finish and background work (pictures, fake operations) land. */
        suspend fun settle(wait: Long = 200) {
            advance()
            var waited = 0L
            while (waited < wait) {
                delay(40)
                waited += 40
                advance(48)
            }
            advance()
        }

        private fun mouse(type: PointerEventType, x: Int, y: Int, pressed: Boolean) {
            scene.sendPointerEvent(
                eventType = type,
                position = Offset(x * SCALE, y * SCALE),
                timeMillis = time / 1_000_000,
                buttons = PointerButtons(isPrimaryPressed = pressed),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
        }

        private fun touch(type: PointerEventType, x: Int, y: Int) {
            scene.sendPointerEvent(eventType = type, position = Offset(x * SCALE, y * SCALE), timeMillis = time / 1_000_000, type = PointerType.Touch)
        }

        suspend fun tap(x: Int, y: Int) {
            mouse(PointerEventType.Move, x, y, false)
            mouse(PointerEventType.Press, x, y, true)
            frames(3)
            mouse(PointerEventType.Release, x, y, false)
            settle()
        }

        suspend fun hold(x: Int, y: Int) {
            mouse(PointerEventType.Move, x, y, false)
            mouse(PointerEventType.Press, x, y, true)
            settle(800)
            mouse(PointerEventType.Release, x, y, false)
            settle()
        }

        /** Drags a finger from ([x], [y]) by [dy] dp upwards (downwards when negative). */
        suspend fun scroll(dy: Int, x: Int = WIDTH / 2, y: Int = HEIGHT * 2 / 3) {
            var left = dy
            var at = y
            touch(PointerEventType.Press, x, at)
            frames(2)
            while (left != 0) {
                val move = left.coerceIn(-24, 24)
                at -= move
                left -= move
                touch(PointerEventType.Move, x, at)
                frames(1)
                if (at < 60 || at > HEIGHT - 60) {
                    // Ran out of screen: lift and start another stroke.
                    frames(10)
                    touch(PointerEventType.Release, x, at)
                    frames(30)
                    at = y
                    touch(PointerEventType.Press, x, at)
                    frames(2)
                }
            }
            frames(12)
            touch(PointerEventType.Release, x, at)
            settle()
        }

        /** Two fingers on ([x], [y]), [from] dp either side, spreading to [to] dp, then lifted. */
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
        suspend fun pinch(x: Int, y: Int, from: Int, to: Int) {
            fun send(type: PointerEventType, d: Int, pressed: Boolean) {
                scene.sendPointerEvent(
                    eventType = type,
                    pointers = listOf(
                        androidx.compose.ui.scene.ComposeScenePointer(androidx.compose.ui.input.pointer.PointerId(1), Offset((x - d) * SCALE, y * SCALE), pressed, PointerType.Touch),
                        androidx.compose.ui.scene.ComposeScenePointer(androidx.compose.ui.input.pointer.PointerId(2), Offset((x + d) * SCALE, y * SCALE), pressed, PointerType.Touch),
                    ),
                    timeMillis = time / 1_000_000,
                )
            }
            send(PointerEventType.Press, from, true)
            frames(2)
            val steps = 12
            for (i in 1..steps) {
                send(PointerEventType.Move, from + (to - from) * i / steps, true)
                frames(1)
            }
            send(PointerEventType.Release, to, false)
            settle()
        }

        /** System back, as the gesture or key would deliver it. */
        suspend fun back() {
            backInput.backCompleted()
            settle()
        }

        suspend fun snap(name: String) {
            settle()
            save(name)
        }
    }

    private class Shot(
        val name: String,
        val scenario: Scenario = Scenario.NORMAL,
        val tab: Int = MainTab.HOME,
        val routes: List<Route> = emptyList(),
        /** Routes chosen from the sample library, e.g. the page of its first outfit mod. */
        val pick: ((FakeController) -> List<Route>)? = null,
        val prepare: (FakeController) -> Unit = {},
        val script: suspend Stage.() -> Unit = {},
    )

    private val shots = listOf(
        Shot("home"),
        Shot("home-scrolled") { scroll(420) },
        Shot("home-fresh", Scenario.FRESH),
        Shot("home-updated", Scenario.UPDATED),
        Shot("home-busy", prepare = { it.progress.value = OperationProgress("应用 MOD", "skinpack/char_103_angel.ab", 2, 5) }),
        Shot("operators", tab = MainTab.OPERATORS),
        Shot("operators-all", tab = MainTab.OPERATORS) { tap(128, 191) },
        Shot("operators-empty", Scenario.EMPTY, tab = MainTab.OPERATORS),
        Shot("operator", routes = listOf(Route.Operator("char_002_amiya"))),
        Shot("operator-scrolled", routes = listOf(Route.Operator("char_103_angel"))) { scroll(300) },
        Shot("mods", tab = MainTab.MODS),
        Shot("mods-scrolled", tab = MainTab.MODS) { scroll(900) },
        Shot("mods-empty", Scenario.EMPTY, tab = MainTab.MODS),
        Shot("mods-select", tab = MainTab.MODS) { hold(180, 400); tap(180, 500) },
        Shot("mods-updated", Scenario.UPDATED, tab = MainTab.MODS),
        Shot("mods-collapsed", tab = MainTab.MODS) { tap(200, 240) },
        Shot("mods-search", tab = MainTab.MODS) { tap(272, 26) },
        Shot("mods-menu", tab = MainTab.MODS) { tap(376, 26) },
        Shot("import-chooser", tab = MainTab.MODS) { tap(325, 26) },
        Shot("mod", routes = listOf(Route.Mod("mod000"))),
        Shot("mod-scrolled", routes = listOf(Route.Mod("mod000"))) { scroll(520) },
        Shot("mod-warning", routes = listOf(Route.Mod("mod037"))),
        Shot("mod-unresolved", routes = listOf(Route.Mod("mod038"))),
        Shot("mod-deleted", routes = listOf(Route.Mod("gone"))),
        Shot("mod-delete-dialog", routes = listOf(Route.Mod("mod000"))) { tap(386, 26) },
        Shot("mod-rename-dialog", routes = listOf(Route.Mod("mod000"))) { tap(334, 26) },
        Shot("tab-switch") { tap(258, 850) },
        Shot("open-mod", tab = MainTab.MODS) { tap(200, 321) },
        Shot("open-mod-back", tab = MainTab.MODS) { tap(200, 321); back() },
        Shot("open-operator-mod-operator", routes = listOf(Route.Operator("char_002_amiya"))) { tap(200, 514); tap(200, 754) },
        Shot("back-from-tab", tab = MainTab.MODS) { back() },
        Shot("back-from-home") { back() },
        Shot("back-twice-from-mod", tab = MainTab.OPERATORS, routes = listOf(Route.Operator("char_002_amiya"), Route.Mod("mod000"))) { back(); back() },
        Shot("select-back", tab = MainTab.MODS) { hold(180, 400); back() },
        Shot("settings", tab = MainTab.SETTINGS),
        Shot("settings-playback", tab = MainTab.SETTINGS) {
            scroll(600)
            snap("settings-playback-default")
            controller.setRepeatAnimations(true)
            settle(100)
        },
        Shot("settings-scrolled", tab = MainTab.SETTINGS) { scroll(700) },
        Shot("settings-end", tab = MainTab.SETTINGS) { scroll(1500) },
        Shot("settings-dropdown", tab = MainTab.SETTINGS) { tap(350, 272) },
        Shot("access", routes = listOf(Route.Access)),
        Shot("access-fresh", Scenario.FRESH, routes = listOf(Route.Access)),
        Shot("applied", routes = listOf(Route.Applied)),
        Shot("logs", routes = listOf(Route.Logs)),
        Shot("scan-folders", routes = listOf(Route.ScanFolders)),
        Shot("about", routes = listOf(Route.About)),
        Shot("found", prepare = { it.found.value = SampleData.found }),
        Shot("password", prepare = { it.password.value = PasswordRequest("session", "加密的压缩包.7z", wrong = false) }),
        Shot("import-name", prepare = { it.pickImport(folder = true) }),
        Shot("import-progress", prepare = { it.progress.value = OperationProgress("导入 MOD", "skinpack/char_002_amiya.ab", 128, 2140, detailed = true) }),
        Shot("import-progress-hidden", prepare = { it.progress.value = OperationProgress("导入 MOD", "skinpack/char_002_amiya.ab", 128, 2140, detailed = true) }) { tap(205, 840) },
        Shot("import-names", prepare = { it.importFound(SampleData.found.map { f -> f.path }) }),
        Shot("imports", routes = listOf(Route.Imports)),
        Shot("home-pending", prepare = { it.makeRedundant(6) }),
        Shot("question-redundant", prepare = { it.makeRedundant(6) }) { tap(325, 26) },
        Shot("question-absent", prepare = { it.makeAbsent(2) }) { tap(325, 26) },
        Shot("mods-absent", tab = MainTab.MODS, prepare = { it.makeAbsent(2) }) { tap(281, 142) },
        Shot("viewer-dynamic", routes = listOf(Route.Viewer("mod:sample:dynchars"))) { settle(3000) },
        Shot("viewer-skin", routes = listOf(Route.Viewer("mod:sample:skinpack"))) { settle(3000) },
        Shot("viewer-skin-scrolled", routes = listOf(Route.Viewer("mod:sample:skinpack"))) { settle(3000); scroll(600); settle(1500) },
        Shot("viewer-chararts", routes = listOf(Route.Viewer("mod:sample:chararts"))) { settle(3000) },
        Shot("viewer-voice", routes = listOf(Route.Viewer("mod:sample:voice"))) { settle(2000) },
        Shot("viewer-story", routes = listOf(Route.Viewer("mod:sample:avg"))) { settle(2500) },
        Shot("viewer-game", routes = listOf(Route.Viewer("game:char_002_amiya"))) { settle(2500) },
        Shot("viewer-picked", routes = listOf(Route.Viewer("picked"))),
        Shot("viewer-invalid", routes = listOf(Route.Viewer("picked")), prepare = {
            it.picked.value = listOf(org.qaqrevival.amr.viewer.ViewerFile("invalid", "invalid.ab", "other", 8) { "not an AB".toByteArray() })
        }) { settle(500) },
        Shot("viewer-story-lunacu", routes = listOf(Route.Viewer("mod:sample:lunacu"))) { settle(3000) },
        Shot("viewer-story-laplum", routes = listOf(Route.Viewer("mod:sample:laplum"))) { settle(3000) },
        Shot("viewer-story-skadisp", routes = listOf(Route.Viewer("mod:sample:skadisp"))) { settle(3000) },
        Shot("viewer-agoat", routes = listOf(Route.Viewer("mod:sample:agoat2.ab"))) { settle(3000) },
        Shot("viewer-agoat-dyn", routes = listOf(Route.Viewer("mod:sample:epoque#57"))) { settle(4000) },
        Shot("viewer-game-kalts", routes = listOf(Route.Viewer("game:char_003_kalts"))) { settle(3000) },
        Shot("mod-skin", pick = { c -> listOf(Route.Mod(c.mods.value.first { "skin" in it.info.tags }.id)) }) { settle(3000) },
        Shot("mod-dynamic", pick = { c -> listOf(Route.Mod(c.mods.value.first { "dynamic" in it.info.tags }.id)) }) { settle(3000) },
        Shot("question-held", prepare = { it.held.value = HeldImport("s", List(630) { n -> "avg_npc_${100 + n}_1.ab" }) }) { tap(325, 26) },
    )

    fun run(args: List<String>) {
        val out = File(args.firstOrNull { !it.contains('=') && it !in setOf("dark", "en", "noglass", "sheets") } ?: "shots").absoluteFile
        val dark = "dark" in args
        val english = "en" in args
        val glass = "noglass" !in args
        val only = args.firstOrNull { it.startsWith("only=") }?.removePrefix("only=")?.split(',')?.toSet()
        val steps = args.firstOrNull { it.startsWith("do=") }?.removePrefix("do=")
        val sheets = "sheets" in args
        val written = ArrayList<File>()
        out.mkdirs()
        val data = File(System.getProperty("java.io.tmpdir"), "amr-preview")
        runBlocking(Dispatchers.Swing) {
            for (shot in shots) {
                if (only != null && shot.name !in only) continue
                val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
                val controller = FakeController(scope, shot.scenario, data)
                controller.setLanguage(if (english) AppLanguage.ENGLISH else AppLanguage.SIMPLIFIED_CHINESE)
                controller.setTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                controller.setGlass(glass)
                shot.prepare(controller)
                // Stands in for the window: back reaches the app through it, and what no page
                // handles would leave the app.
                val backDispatcher = NavigationEventDispatcher(onBackCompletedFallback = { println("${shot.name}: back left the app") })
                val backInput = DirectNavigationEventInput().also { backDispatcher.addInput(it) }
                val backOwner = object : NavigationEventDispatcherOwner {
                    override val navigationEventDispatcher = backDispatcher
                }
                val scene = ImageComposeScene(
                    width = (WIDTH * SCALE).toInt(),
                    height = (HEIGHT * SCALE).toInt(),
                    density = Density(SCALE),
                    coroutineContext = Dispatchers.Swing,
                ) {
                    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides backOwner) {
                        AmrRoot(controller, startTab = shot.tab, startRoutes = shot.pick?.invoke(controller) ?: shot.routes)
                    }
                }
                val suffix = (if (dark) "-dark" else "") + (if (english) "-en" else "") + (if (glass) "" else "-noglass")
                val stage = Stage(scene, controller, backInput) { name ->
                    val file = File(out, "$name$suffix.png")
                    file.writeBytes(scene.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    written += file
                    println("wrote ${file.path}")
                }
                try {
                    stage.settle(500)
                    shot.script(stage)
                    steps?.let { runSteps(stage, it) }
                    stage.snap(shot.name)
                } catch (error: Throwable) {
                    println("FAILED ${shot.name}: $error")
                    error.printStackTrace()
                } finally {
                    scene.close()
                    scope.cancel()
                }
            }
        }
        if (sheets) Sheets.write(written, File(out, "sheets"))
    }

    /** Extra steps from the command line: `tap:x,y;hold:x,y;scroll:dy;wait:ms`. */
    private suspend fun runSteps(stage: Stage, steps: String) {
        for (step in steps.split(';').filter { it.isNotBlank() }) {
            val name = step.substringBefore(':')
            val numbers = step.substringAfter(':', "").split(',').mapNotNull { it.trim().toIntOrNull() }
            when (name) {
                "tap" -> stage.tap(numbers[0], numbers[1])
                "hold" -> stage.hold(numbers[0], numbers[1])
                "scroll" -> stage.scroll(numbers[0])
                "wait" -> stage.settle(numbers[0].toLong())
                "pinch" -> stage.pinch(numbers[0], numbers[1], numbers[2], numbers[3])
            }
        }
    }
}

/** Tiles screenshots into overview sheets, four to a sheet at half size. */
internal object Sheets {
    fun write(files: List<File>, out: File, perSheet: Int = 4) {
        out.mkdirs()
        files.chunked(perSheet).forEachIndexed { index, group ->
            val images = group.map { javax.imageio.ImageIO.read(it) }
            val w = images.maxOf { it.width } / 2
            val h = images.maxOf { it.height } / 2
            val gap = 10
            val label = 26
            val sheet = java.awt.image.BufferedImage(group.size * (w + gap) + gap, h + label + gap, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = sheet.createGraphics()
            g.color = java.awt.Color(0x80, 0x80, 0x80)
            g.fillRect(0, 0, sheet.width, sheet.height)
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.font = java.awt.Font("Consolas", java.awt.Font.BOLD, 16)
            images.forEachIndexed { i, image ->
                val x = gap + i * (w + gap)
                g.color = java.awt.Color.WHITE
                g.drawString(group[i].nameWithoutExtension, x + 2, 19)
                g.drawImage(image, x, label, w, h, null)
            }
            g.dispose()
            val file = File(out, "sheet%02d.png".format(index + 1))
            javax.imageio.ImageIO.write(sheet, "png", file)
            println("sheet ${file.path}: ${group.joinToString { it.nameWithoutExtension }}")
        }
    }
}
