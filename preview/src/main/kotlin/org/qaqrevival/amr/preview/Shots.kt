package org.qaqrevival.amr.preview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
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
import org.qaqrevival.amr.work.LockedArchive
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
        private val save: (String, Long) -> Unit,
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

        suspend fun tap(x: Int, y: Int, settleAfter: Boolean = true) {
            mouse(PointerEventType.Move, x, y, false)
            mouse(PointerEventType.Press, x, y, true)
            frames(3)
            mouse(PointerEventType.Release, x, y, false)
            if (settleAfter) settle()
        }

        /** One short drag, for horizontally scrolling controls. */
        suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, onStep: (Int) -> Unit = {}) {
            touch(PointerEventType.Press, fromX, fromY)
            frames(2)
            for (step in 1..12) {
                touch(PointerEventType.Move, fromX + (toX - fromX) * step / 12, fromY + (toY - fromY) * step / 12)
                frames(1)
                onStep(step)
            }
            touch(PointerEventType.Release, toX, toY)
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
            snapNow(name)
        }

        /** Captures the current gesture/animation frame without settling or rewinding its clock. */
        fun snapNow(name: String) = save(name, time)
    }

    private class Shot(
        val name: String,
        val scenario: Scenario = Scenario.NORMAL,
        val tab: Int = MainTab.HOME,
        val routes: List<Route> = emptyList(),
        /** Routes chosen from the sample library, e.g. the page of its first outfit mod. */
        val pick: ((FakeController) -> List<Route>)? = null,
        val prepare: (FakeController) -> Unit = {},
        val content: (@Composable (FakeController) -> Unit)? = null,
        val script: suspend Stage.() -> Unit = {},
    )

    private val pagerSample = PagerSample()
    private val previewSwipe = PreviewSwipeSample()
    private val tabsFollowSample = TabsFollowSample()

    private fun conflictSample(controller: FakeController) {
        val paths = listOf("skinpack/char_103_angel.ab", "skinpack/char_103_angel.ab", "chararts/char_103_angel.ab")
        val ids = listOf("conflict-old", "conflict-new", "conflict-unrelated")
        val names = listOf("整合包", "新的皮肤 MOD", "原皮 MOD")
        controller.settings.value = controller.settings.value.copy(onlineImages = false)
        controller.mods.value = paths.mapIndexed { i, path ->
            org.qaqrevival.amr.library.LibraryMod(
                org.qaqrevival.amr.library.ModInfo(ids[i], names[i], characters = listOf("char_103_angel"),
                    tags = listOf(if (i == 2) "original" else "skin"),
                    importedAt = 1797699048438,
                    files = listOf(org.qaqrevival.amr.library.ModFile(path, logical = path, size = 2_000_000, sha1 = ids[i]))),
                org.qaqrevival.amr.library.ModState(enabled = true, priority = i + 1),
            )
        }
        controller.applied.value = SampleData.applied(controller.mods.value)
        controller.picked.value = controller.applied.value.bundles.values.map { record ->
            org.qaqrevival.amr.viewer.ViewerFile(record.logical, record.physical, "skin", record.outputSize) { ByteArray(0) }
        }
    }

    /** Skadi the Corrupting Heart with two packs for her default look, one for her outfits and animated artwork. */
    private fun partsSample(c: FakeController) {
        val id = "char_1012_skadi2"
        val files = listOf("chararts/$id.ab", "chararts/$id.ab", "skinpack/$id.ab", "arts/dynchars/${id}_boc#4.ab")
        val names = listOf("制冰机合集", "斯卡蒂 · 立绘重绘", "制冰机合集", "升华 · 动态效果")
        val states = listOf(
            org.qaqrevival.amr.library.ModState(enabled = true, priority = 1),
            org.qaqrevival.amr.library.ModState(),
            org.qaqrevival.amr.library.ModState(enabled = true, priority = 2, parts = setOf("battle:${id}_boc#4")),
            org.qaqrevival.amr.library.ModState(),
        )
        c.mods.value = files.mapIndexed { i, logical ->
            val file = org.qaqrevival.amr.library.ModFile(logical, logical, size = 7_000_000, sha1 = "parts-$i")
            val sample = c.mods.value[i]
            org.qaqrevival.amr.library.LibraryMod(
                sample.info.copy(name = names[i], files = listOf(file), characters = listOf(id), skins = emptyList(),
                    tags = org.qaqrevival.amr.library.ContentTypes.of(listOf(file)), warnings = emptyList(), description = ""),
                states[i],
            )
        }
        c.settings.value = c.settings.value.copy(onlineImages = false)
        c.applied.value = SampleData.applied(c.mods.value)
    }

    /** [partsSample] with both packs for the default look switched on whole: every part of it is contested. */
    private fun partsConflict(c: FakeController) {
        partsSample(c)
        c.mods.value = c.mods.value.mapIndexed { i, mod ->
            if (i == 1) mod.copy(state = org.qaqrevival.amr.library.ModState(enabled = true, priority = 5)) else mod
        }
        c.applied.value = SampleData.applied(c.mods.value)
    }

    private fun angelSample(controller: FakeController, dynamic: Boolean) {
        val logical = if (dynamic) "arts/dynchars/char_1041_angel2_iteration#6.ab" else "skinpack/char_1041_angel2.ab"
        val id = if (dynamic) "sample-angel-dynamic" else "sample-angel-skin"
        controller.settings.value = controller.settings.value.copy(onlineImages = false)
        controller.mods.value += org.qaqrevival.amr.library.LibraryMod(
            org.qaqrevival.amr.library.ModInfo(
                id, "寻翼之歌", characters = listOf("char_1041_angel2"), skins = listOf("char_1041_angel2@iteration#6"),
                tags = listOf(if (dynamic) "dynamic" else "skin"),
                files = listOf(org.qaqrevival.amr.library.ModFile(logical, logical = logical)),
            ),
            org.qaqrevival.amr.library.ModState(),
        )
    }

    private val shots = listOf(
        Shot("conflict-operator", routes = listOf(Route.Operator("char_103_angel")), prepare = ::conflictSample),
        Shot("conflict-mod", routes = listOf(Route.Mod("conflict-new")), prepare = ::conflictSample),
        Shot("conflict-overridden", routes = listOf(Route.Mod("conflict-old")), prepare = ::conflictSample),
        Shot("enabled-mods-sheet", routes = listOf(Route.Viewer("picked")), prepare = ::conflictSample) { settle(400) },
        Shot("conflict-result", routes = listOf(Route.Operator("char_103_angel")), prepare = ::conflictSample) {
            controller.results.emit(org.qaqrevival.amr.work.OperationResult("应用 MOD", "替换 1 个文件，1 处冲突", true,
                details = listOf("skinpack/char_103_angel.ab"), conflictFiles = listOf("skinpack/char_103_angel.ab")))
            settle(300)
            snap("conflict-snackbar")
            tap(365, 858)
        },
        Shot("preview-tab-follow", content = { tabsFollowSample.Content(it) }) {
            scroll(220)
            snap("preview-tab-follow-start")
            repeat(3) { swipe(360, 280, 25, 280) }
            tabsFollowSample.checkPage(3)
            snap("preview-tab-follow-forward")
            tabsFollowSample.selectFirst()
            settle(250)
            tabsFollowSample.checkPage(0)
        },
        Shot("preview-labels", content = { PreviewLabelsSample(it) }),
        Shot("preview-inner", content = { previewSwipe.Content(it) }) {
            swipe(345, 245, 42, 245)
            snap("preview-second")
            tap(190, 245)
            settle(420)
            previewSwipe.expect("精二")
            swipe(345, 245, 42, 245)
            previewSwipe.expect("战斗正面")
            swipe(42, 245, 345, 245)
            previewSwipe.expect("精二")
            swipe(42, 245, 345, 245)
            previewSwipe.expect("精一")
            swipe(42, 245, 345, 245)
            previewSwipe.expect("精一")
            tap(180, 250)
            settle(420)
            previewSwipe.expect(null)
            repeat(2) { swipe(345, 245, 42, 245) }
            snap("preview-model")
            swipe(42, 245, 345, 245)
        },
        Shot("preview-skin", content = { previewSwipe.Content(it, single = true) }) {
            repeat(2) { swipe(345, 245, 42, 245) }
            snap("preview-skin-back")
            tap(180, 245)
            settle(420)
            previewSwipe.expect("战斗背面")
            swipe(345, 245, 42, 245)
            previewSwipe.expect("基建")
        },
        // A row of choices that can scroll keeps the drag: running into its end turns no page.
        Shot("preview-strip", content = { previewSwipe.Long(it) }) {
            // One drag longer than the row has left to scroll; it stays with the row.
            swipe(300, 132, 20, 132)
            snap("preview-strip-end")
            tap(190, 300)
            settle(420)
            previewSwipe.expect("选项 1")
            tap(190, 400)
            settle(420)
            // Back to the start from the button at its end, which is part of the row.
            swipe(362, 132, 380, 132)
            swipe(60, 132, 340, 132)
            tap(190, 300)
            settle(420)
            previewSwipe.expect("选项 1")
            tap(190, 400)
            settle(420)
            // Started where the row has nowhere left to go, the same drag turns the page around it.
            swipe(300, 132, 20, 132)
            swipe(300, 132, 20, 132)
            tap(190, 300)
            settle(420)
            previewSwipe.expect("乙")
        },
        Shot("pager-height", content = { pagerSample.Content(it) }) {
            pagerSample.checkHeight("start")
            snapNow("pager-height-start")
            swipe(360, 200, 25, 200) { step ->
                if (step in listOf(3, 6, 9)) {
                    pagerSample.checkHeight("drag-$step", intermediate = true)
                    snapNow("pager-height-drag-$step")
                }
            }
            pagerSample.checkHeight("drag-end")
            snapNow("pager-height-short")
            tap(52, 65, settleAfter = false)
            delay(16)
            frames(6)
            pagerSample.checkHeight("tab-middle", intermediate = true)
            snapNow("pager-height-tab-middle")
            settle()
            pagerSample.checkHeight("tab-end")
        },
        Shot("home"),
        Shot("home-scrolled") { scroll(420) },
        Shot("home-fresh", Scenario.FRESH),
        Shot("home-updated", Scenario.UPDATED),
        Shot("home-busy", prepare = { it.progress.value = OperationProgress("应用 MOD", "skinpack/char_103_angel.ab", 2, 5) }),
        Shot("operators", tab = MainTab.OPERATORS),
        Shot("operators-filter-reset", tab = MainTab.OPERATORS) {
            scroll(500)
            snap("operators-filter-reset-before")
            tap(128, 70)
        },
        Shot("stories", tab = MainTab.OPERATORS) { tap(70, 76); tap(120, 208) },
        Shot("story-mixed", routes = listOf(Route.Story("act12side")), prepare = { it.setByPart(false) }),
        Shot("story-rogue", routes = listOf(Route.Story("rogue_6")), prepare = { it.setByPart(false) }),
        Shot("story-links", pick = { c -> listOf(Route.Mod(c.mods.value.first { "char_1013_chen2" in it.info.characters && "story" in it.info.tags }.id)) }),
        Shot("story-expanded", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.batch == "kalts-story" }.id)) }) {
            snap("story-folded")
            tap(180, 798)
            scroll(510)
        },
        Shot("story-confirm", routes = listOf(Route.Story("act12side")), prepare = { it.setByPart(false) }) {
            val before = controller.mods.value
            tap(360, 445)
            check(controller.mods.value == before)
            snap("story-confirm-dialog")
            tap(90, 827)
            check(controller.mods.value == before)
            tap(360, 445)
            tap(300, 827)
            check(controller.mods.value.any { it.enabled && "char_1013_chen2" in it.info.characters && "story" in it.info.tags })
        },
        Shot("story-single", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.batch == "rogue" }.id)) }) {
            tap(180, 498)
        },
        Shot("categories-menu", tab = MainTab.OPERATORS) { tap(70, 76) },
        Shot("categories-other-after-scroll", tab = MainTab.OPERATORS) {
            tap(70, 76)
            tap(120, 208)
            scroll(300)
            snap("categories-story-scrolled")
            // Collapsed, the small title opens the list as the large one does.
            tap(40, 20)
            snap("categories-menu-collapsed")
        },
        // A category without a mod lists what the game has of the kind, and each file opens on the game's own copy.
        Shot("categories-namecards", tab = MainTab.OPERATORS) {
            tap(70, 76)
            tap(120, 272)
            settle(3000)
            snap("categories-namecards-list")
        },
        Shot("subject-original", routes = listOf(Route.Subject("arts/ui/namecardskin/[uc]nc_as2024_dreamer.ab"))) {
            settle(3000)
            // The place a strip is for is picked above the picture, which of its strips below.
            tap(105, 296)
            settle(1500)
            snap("subject-card-strips")
        },
        // Every story the game has, and one nothing was made for yet opened on what the game has of it.
        Shot("stories-all", tab = MainTab.OPERATORS) {
            tap(70, 76)
            tap(120, 208)
            tap(132, 139)
            settle(1500)
        },
        Shot("story-bare", routes = listOf(Route.Story("main_3"))) { settle(2500) },
        // The kind of story, and of a category's files, is a menu at the end of the filters, as an operator's class is.
        Shot("stories-kinds", tab = MainTab.OPERATORS) {
            tap(70, 76)
            tap(120, 208)
            tap(365, 139)
            snap("stories-kinds-menu")
            tap(300, 260)
            settle(800)
        },
        Shot("categories-audio", tab = MainTab.OPERATORS) {
            tap(70, 76)
            tap(120, 400)
            settle(1500)
            snap("categories-audio-list")
            tap(365, 139)
            snap("categories-audio-menu")
            tap(300, 320)
            settle(800)
        },
        // A story as the game has it now: its pictures, backgrounds and portraits in one place.
        Shot("story-game", routes = listOf(Route.Viewer(org.qaqrevival.amr.viewer.ViewerTarget.story("story_lunacu_set_1")))) {
            settle(2000)
            tap(150, 139)
            settle(3000)
        },
        Shot("professions-menu", tab = MainTab.OPERATORS) { tap(350, 130) },
        Shot("operators-filter-edge", tab = MainTab.OPERATORS) { swipe(245, 130, 40, 130) },
        Shot("subject-stacked", routes = listOf(Route.Subject("avg/characters/avg_npc_083.ab"))) { settle(1500) },
        Shot("operators-all", tab = MainTab.OPERATORS) { tap(128, 191) },
        Shot("operators-empty", Scenario.EMPTY, tab = MainTab.OPERATORS),
        Shot("operator", routes = listOf(Route.Operator("char_002_amiya")), prepare = { it.setByPart(false) }),
        Shot("parts-operator", routes = listOf(Route.Operator("char_002_amiya"))) { settle(1500) },
        Shot("parts-list", routes = listOf(Route.Operator("char_1012_skadi2")), prepare = ::partsSample) { settle(2500) },
        // An operator without a single mod still lists what the game has, as what is left to do.
        Shot("parts-todo", routes = listOf(Route.Operator("char_1016_agoat2")), prepare = { c ->
            c.mods.value = c.mods.value.filter { "char_1016_agoat2" !in it.info.characters }
            c.settings.value = c.settings.value.copy(onlineImages = false)
        }) {
            settle(1500)
            snap("parts-todo-top")
            scroll(700)
        },
        // A part no mod changes opens all the same, on the game's own.
        // A portrait with a single expression is one picture, and is shown as that.
        Shot("parts-portrait-single", routes = listOf(Route.Part("avg/characters/avg_npc_005.ab", "story:avg_npc_005"))) { settle(3000) },
        Shot("parts-original", routes = listOf(Route.Part("skinpack/char_1014_nearl2.ab", "battle:char_1014_nearl2_epoque#17"))) { settle(3000) },
        Shot("parts-conflict", routes = listOf(Route.Operator("char_1012_skadi2")), prepare = ::partsConflict) {
            settle(2500)
            snap("parts-conflict-list")
            tap(362, 361)
            settle(1500)
            snap("parts-conflict-sheet")
            // Keeps the older pack for the first part only and saves: that part alone changes hands.
            tap(350, 274)
            tap(379, 132)
            settle(800)
            val id = "char_1012_skadi2"
            val list = controller.mods.value
            check(list[0].state.parts == setOf("art:${id}_1")) { "${list[0].state}" }
            check(list[1].state.parts == setOf("art:${id}_2", "battle:$id", "base:$id")) { "${list[1].state}" }
        },
        Shot("parts-conflict-page", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "battle:char_1012_skadi2")), prepare = ::partsConflict) {
            settle(3000)
        },
        Shot("parts-toggle", routes = listOf(Route.Operator("char_1012_skadi2")), prepare = ::partsSample) {
            settle(1500)
            tap(360, 116)
            check(!controller.settings.value.byPart)
            snap("parts-toggle-whole")
            tap(360, 116)
            check(controller.settings.value.byPart)
        },
        Shot("parts-art", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "art:char_1012_skadi2_2")), prepare = ::partsSample) {
            settle(3000)
            snap("parts-art-top")
            scroll(520)
            settle(2500)
        },
        Shot("parts-model", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "battle:char_1012_skadi2")), prepare = ::partsSample) { settle(3000) },
        Shot("parts-full", routes = listOf(Route.Part("skinpack/char_1012_skadi2.ab", "battle:char_1012_skadi2_boc#4")), prepare = ::partsSample) {
            settle(3000)
            snap("parts-full-card")
            tap(200, 300)
            settle(1500)
            snap("parts-full-open")
            // Half way through a drag the page shows beside the one it replaces.
            swipe(330, 420, 60, 420) { step -> if (step == 7) snapNow("parts-full-drag") }
            settle(1200)
            snap("parts-full-next")
            tap(385, 760)
            settle(600)
        },
        Shot("full-skin", routes = listOf(Route.Viewer("mod:sample:nearl2"))) {
            settle(3000)
            snap("full-skin-card")
            tap(200, 400)
            settle(2000)
            snap("full-skin-open")
            swipe(330, 420, 60, 420) { step -> if (step == 6) snapNow("full-skin-drag") }
            settle(1500)
            snap("full-skin-next")
            tap(160, 30)
            settle(1500)
        },
        Shot("full-story", routes = listOf(Route.Viewer("mod:sample:lunacu"))) {
            settle(3000)
            snap("full-story-card")
            tap(200, 450)
            settle(1500)
            snap("full-story-open")
            swipe(330, 420, 60, 420) { step -> if (step == 6) snapNow("full-story-drag") }
            settle(1200)
            snap("full-story-next")
            tap(385, 845)
            settle(600)
        },
        Shot("parts-pick", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "art:char_1012_skadi2_2")), prepare = ::partsSample) {
            settle(1500)
            scroll(1100)
            settle(1500)
            snap("parts-pick-before")
        },
        Shot("parts-story", routes = listOf(Route.Story("act12side"))) { settle(1500) },
        Shot("parts-mod", prepare = ::partsSample, pick = { c -> listOf(Route.Mod(c.mods.value.first().id)) }) {
            settle(2500)
            scroll(430)
            settle(1500)
        },
        Shot("operator-scrolled", routes = listOf(Route.Operator("char_103_angel")), prepare = { it.setByPart(false) }) { scroll(300) },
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
        Shot("operator-mod-menu", routes = listOf(Route.Operator("char_002_amiya")), prepare = { it.setByPart(false) }) { hold(142, 425) },
        Shot("story-mod-menu", routes = listOf(Route.Story("act12side")), prepare = { it.setByPart(false) }) { hold(160, 435) },
        Shot("preview-edit-save", routes = listOf(Route.Operator("char_002_amiya")), prepare = { it.setByPart(false) }) {
            val old = controller.mods.value.first { it.id == "mod000" }
            hold(142, 425)
            tap(135, 797)
            tap(348, 525)
            snap("preview-edit-added")
            swipe(350, 700, 40, 700)
            snap("preview-edit-last")
            tap(50, 585)
            snap("preview-edit-cover")
            swipe(350, 700, 40, 700)
            tap(360, 585)
            snap("preview-edit-removed")
            tap(379, 292)
            val saved = controller.mods.value.first { it.id == old.id }
            check(saved.state == old.state && saved.info.previews.size == 2 && saved.info.previews.first() != old.info.previews.first())
        },
        Shot("story-delete-confirm", routes = listOf(Route.Story("act12side")), prepare = { it.setByPart(false) }) {
            val before = controller.mods.value
            hold(160, 435)
            tap(150, 846)
            check(controller.mods.value == before)
        },
        Shot("preview-fullscreen-nav", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.previews.size > 1 }.id)) }) {
            tap(165, 227)
            settle(420)
            swipe(60, 350, 360, 350)
            swipe(350, 350, 44, 350)
            snap("preview-fullscreen-next")
            swipe(44, 350, 350, 350)
            snap("preview-fullscreen-first")
            tap(150, 422)
            settle(420)
        },
        Shot("mod-rename-dialog", routes = listOf(Route.Mod("mod000"))) { tap(334, 26) },
        Shot("tab-switch") { tap(258, 850) },
        Shot("open-mod", tab = MainTab.MODS) { tap(200, 321) },
        Shot("open-mod-back", tab = MainTab.MODS) { tap(200, 321); back() },
        Shot("open-operator-mod-operator", routes = listOf(Route.Operator("char_002_amiya")), prepare = { it.setByPart(false) }) { tap(200, 514); tap(200, 754) },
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
        Shot("password", prepare = { it.password.value = PasswordRequest("session", listOf(LockedArchive(0, "加密的压缩包.7z")), 0) }),
        Shot("password-batch", prepare = { it.password.value = PasswordRequest("session", List(12) { n -> LockedArchive(n, "收藏 / 立绘 ${n + 1}.zip", n == 1) }, 118) }),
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
        Shot("angel-skin", routes = listOf(Route.Mod("sample-angel-skin")), prepare = { angelSample(it, false) }) { settle(1500) },
        Shot("angel-dynamic", routes = listOf(Route.Mod("sample-angel-dynamic")), prepare = { angelSample(it, true) }) { settle(1500) },
        Shot("viewer-skin-scrolled", routes = listOf(Route.Viewer("mod:sample:skinpack"))) { settle(3000); scroll(600); settle(1500) },
        Shot("viewer-chararts", routes = listOf(Route.Viewer("mod:sample:chararts"))) { settle(3000) },
        Shot("viewer-voice", routes = listOf(Route.Viewer("mod:sample:voice"))) { settle(2000) },
        Shot("viewer-story", routes = listOf(Route.Viewer("mod:sample:avg"))) { settle(2500) },
        Shot("viewer-story-nian", routes = listOf(Route.Viewer("mod:sample:char_2014_nian_1"))) { settle(1200) },
        Shot("viewer-cg-scenes", routes = listOf(Route.Viewer("mod:sample:asp_41_0"))) { settle(1200) },
        Shot("viewer-packed-skadi", routes = listOf(Route.Viewer("mod:sample:skinpack__char_1012_skadi2"))) { settle(1200) },
        Shot("viewer-packed-nearl", routes = listOf(Route.Viewer("mod:sample:skinpack__char_1014_nearl2"))) { settle(1200) },
        Shot("viewer-game", routes = listOf(Route.Viewer("game:char_002_amiya"))) { settle(2500) },
        Shot("viewer-picked", routes = listOf(Route.Viewer("picked"))),
        Shot("viewer-mod-indicators", routes = listOf(Route.Viewer("picked")), prepare = { controller ->
            val ids = controller.mods.value.take(2).map { it.id }
            controller.mods.value = controller.mods.value.map { if (it.id in ids) it.copy(state = it.state.copy(enabled = true)) else it }
            val record = controller.applied.value.bundles.values.first()
            val modified = "skinpack/modded.ab"
            val conflict = "arts/dynchars/conflict.ab"
            controller.applied.value = controller.applied.value.copy(bundles = mapOf(
                modified to record.copy(logical = modified, physical = "modded.ab", outputSize = 8, layers = listOf("${ids[0]}:a")),
                conflict to record.copy(logical = conflict, physical = "conflict.ab", outputSize = 8, layers = ids.map { "$it:b" }),
            ))
            controller.picked.value = listOf("original.ab" to "original", "modded.ab" to "skin", "conflict.ab" to "dynamic").map { (name, type) ->
                org.qaqrevival.amr.viewer.ViewerFile(name, name, type, 8) { ByteArray(0) }
            }
        }) {
            settle(400)
            back()
            snap("viewer-mod-indicators-header")
            tap(125, 114)
        },
        Shot("modded-long-list", routes = listOf(Route.Viewer("picked")), prepare = { controller ->
            controller.mods.value = controller.mods.value.map { it.copy(state = it.state.copy(enabled = true)) }
            controller.applied.value = SampleData.applied(controller.mods.value)
            controller.picked.value = controller.applied.value.bundles.values.take(8).map { record ->
                org.qaqrevival.amr.viewer.ViewerFile(record.logical, record.physical, "other", record.outputSize) { ByteArray(0) }
            }
        }) {
            settle(500)
            snap("modded-long-list-top")
            scroll(1200)
        },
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
                        if (shot.content != null) shot.content.invoke(controller)
                        else AmrRoot(controller, startTab = shot.tab, startRoutes = shot.pick?.invoke(controller) ?: shot.routes)
                    }
                }
                val suffix = (if (dark) "-dark" else "") + (if (english) "-en" else "") + (if (glass) "" else "-noglass")
                val stage = Stage(scene, controller, backInput) { name, frameTime ->
                    val file = File(out, "$name$suffix.png")
                    file.writeBytes(scene.render(frameTime).encodeToData(EncodedImageFormat.PNG)!!.bytes)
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
