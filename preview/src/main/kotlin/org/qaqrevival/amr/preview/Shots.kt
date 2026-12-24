package org.qaqrevival.amr.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.ui.pages.CompareMode
import org.qaqrevival.amr.ui.pages.ComparisonView
import org.qaqrevival.amr.ui.pages.Frame
import org.qaqrevival.amr.ui.viewer.ZoomState
import org.qaqrevival.amr.unity.merge.Surface
import org.qaqrevival.amr.unity.merge.DifferenceMask
import org.qaqrevival.amr.viewer.Pixels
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
    /** The window in dp; `size=1280x800` on the command line stands in for another device. */
    private var WIDTH = 411
    private var HEIGHT = 891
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

    /** Skadi the Corrupting Heart: a pack for each part of her default look and one redraw, her outfit's model, and animated artwork. */
    private fun partsSample(c: FakeController) {
        val id = "char_1012_skadi2"
        val files = listOf(
            Triple("制冰机合集", "chararts/$id.ab", "art:${id}_1"), Triple("制冰机合集", "chararts/$id.ab", "art:${id}_2"),
            Triple("制冰机合集", "chararts/$id.ab", "battle:$id"), Triple("制冰机合集", "chararts/$id.ab", "base:$id"),
            Triple("斯卡蒂 · 立绘重绘", "chararts/$id.ab", "art:${id}_2"), Triple("制冰机合集", "skinpack/$id.ab", "battle:${id}_boc#4"),
            Triple("升华 · 动态效果", "arts/dynchars/${id}_boc#4.ab", "dynamic:${id}_boc#4"),
        )
        c.mods.value = files.mapIndexed { i, (name, logical, part) ->
            val sample = c.mods.value[i]
            sample.copy(
                info = sample.info.copy(
                    name = name, file = org.qaqrevival.amr.library.ModFile(logical.substringAfterLast('/'), logical, size = 7_000_000, sha1 = "parts-$i", delta = listOf(1, 2, 3)),
                    parts = listOf(part), cut = i < 6, characters = listOf(id), skins = emptyList(), batch = "parts-$name",
                    tags = listOf(org.qaqrevival.amr.library.ContentTypes.classify(logical)), warnings = emptyList(), description = "",
                ),
                inUse = i in listOf(0, 1, 2, 5),
            )
        }
        c.settings.value = c.settings.value.copy(onlineImages = false)
        c.applied.value = SampleData.applied(c.mods.value)
    }

    /** [partsSample] with a version that is for two parts at once, as they share what it changes. */
    private fun linkedSample(c: FakeController) {
        partsSample(c)
        c.mods.value = c.mods.value.mapIndexed { i, mod ->
            if (i == 2) mod.copy(info = mod.info.copy(parts = listOf("base:char_1012_skadi2", "battle:char_1012_skadi2"))) else mod
        }
    }

    private fun angelSample(controller: FakeController, dynamic: Boolean) {
        val logical = if (dynamic) "arts/dynchars/char_1041_angel2_iteration#6.ab" else "skinpack/char_1041_angel2.ab"
        val id = if (dynamic) "sample-angel-dynamic" else "sample-angel-skin"
        controller.settings.value = controller.settings.value.copy(onlineImages = false)
        controller.mods.value += org.qaqrevival.amr.library.LibraryMod(
            org.qaqrevival.amr.library.ModInfo(
                id, "寻翼之歌", characters = listOf("char_1041_angel2"), skins = listOf("char_1041_angel2@iteration#6"),
                tags = listOf(if (dynamic) "dynamic" else "skin"),
                file = org.qaqrevival.amr.library.ModFile(logical.substringAfterLast('/'), logical = logical),
                parts = listOf((if (dynamic) "dynamic" else "art") + ":char_1041_angel2_iteration#6"),
            ),
        )
    }

    private val shots = listOf(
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
        Shot("comparison-compact", content = { controller ->
            org.qaqrevival.amr.ui.AmrTheme(org.qaqrevival.amr.core.ThemeMode.LIGHT, glass = false) {
                CompositionLocalProvider(org.qaqrevival.amr.ui.LocalAmr provides controller) {
                    val frame = remember {
                        val a = IntArray(256*256) { i -> if (i%256 in 30..225 && i/256 in 30..225) 0xff2080dd.toInt() else 0 }
                        val b = a.copyOf()
                        for (y in 72..183) for (x in 64..191) b[y*256+x] += ((x-64)/2) shl 16
                        val mask = DifferenceMask.between(Surface(256,256,a,false),Surface(256,256,b,false))
                        Frame(controller.media.image(Pixels(256,256,a)),controller.media.image(Pixels(256,256,b)),
                            mask,null,"256×256","256×256",false,false)
                    }
                    val mode = remember { mutableStateOf(CompareMode.WIPE) }
                    Column(Modifier.width(320.dp).height(540.dp).background(androidx.compose.ui.graphics.Color.White)) {
                        ComparisonView(frame, "A", "B", remember { ZoomState() }, Modifier.weight(1f).fillMaxWidth(),
                            mode.value, { mode.value = it }, hd = true)
                    }
                }
            }
        }) {
            snap("comparison-wipe")
            tap(275,512)
        },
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
        Shot("home-swiped", prepare = {
            it.progress.value = OperationProgress("恢复 MOD", "chararts/char_107_liskam.ab", 12, 30)
        }) {
            swipe(320, 742, 72, 742)
            snap("home-swiped-ring")
            tap(380, 26)
        },
        Shot("import-pager", prepare = { c ->
            val file = File(System.getProperty("amr.samples"), "chararts__char_107_liskam.ab")
            val pages = (1..3).map { n ->
                val part = if (n == 2) "base:char_107_liskam" else "battle:char_107_liskam"
                org.qaqrevival.amr.work.SimilarImport("incoming$n","chararts/char_107_liskam.ab",part,"已有方案","方案 $n","older$n:hash") {
                    val data = org.qaqrevival.amr.unity.assets.BundleContents.read(
                        org.qaqrevival.amr.unity.bundle.BundleFile.read(file.readBytes()))
                    org.qaqrevival.amr.unity.merge.TextureReview(data,data,part)
                }
            }
            c.held.value = HeldImport("sample-review",pages.map { it.incoming },pages)
            c.progress.value = OperationProgress("导入 MOD","等待确认相似版本",detailed = true)
        }) {
            settle(1250)
            snap("review-start")
            pinch(204, 460, 30, 76)
            swipe(205, 465, 280, 465)
            snap("review-drag")
            tap(94, 828)
            settle(650)
            snap("review-next")
            swipe(318, 416, 77, 416)
            settle(550)
            snap("review-third")
            tap(316, 828)
            settle(550)
            tap(206, 828)
            settle(550)
            check(controller.held.value!!.decision.isCompleted)
        },
        Shot("home-check", prepare = {
            it.checking.value = OperationProgress("检查 MOD", "skinpack/char_195_glassb.ab", 544, 1835)
        }) {
            snap("home-check-ring")
            tap(382, 26)
        },
        Shot("home-busy", prepare = { it.progress.value = OperationProgress("应用 MOD", "skinpack/char_103_angel.ab", 2, 5) }),
        Shot("operators", tab = MainTab.OPERATORS),
        Shot("operators-return", tab = MainTab.OPERATORS) {
            tap(130, 136) // All, so the list is long enough to recycle rows.
            val target = org.qaqrevival.amr.viewer.ViewerTarget.game("char_002_amiya")
            val first = checkNotNull(controller.cachedGameParts(target))
            snap("operators-before-scroll")
            scroll(950)
            snap("operators-scrolled")
            scroll(-1200)
            snap("operators-after-scroll")
            tap(50, 210)
            back()
            check(controller.cachedGameParts(target) === first)
        },
        Shot("operators-filter-reset", tab = MainTab.OPERATORS) {
            scroll(500)
            snap("operators-filter-reset-before")
            tap(128, 70)
        },
        Shot("stories", tab = MainTab.OPERATORS) { tap(70, 76); tap(120, 208) },
        Shot("story-rogue", routes = listOf(Route.Story("rogue_6"))),
        Shot("story-links", pick = { c -> listOf(Route.Mod(c.mods.value.first { "char_1013_chen2" in it.info.characters && "story" in it.info.tags }.id)) }),
        Shot("story-expanded", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.batch == "kalts-story" }.id)) }) {
            snap("story-folded")
            tap(180, 798)
            scroll(510)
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
        Shot("subject-npc", routes = listOf(Route.Subject("avg/characters/avg_npc_083.ab"))) { settle(1500) },
        Shot("operators-all", tab = MainTab.OPERATORS) { tap(128, 191) },
        Shot("operators-empty", Scenario.EMPTY, tab = MainTab.OPERATORS),
        Shot("liskarm-battle", routes = listOf(Route.Part("chararts/char_107_liskam.ab", "battle:char_107_liskam"))) {
            settle(1700)
            snap("liskarm-front")
            tap(162, 211)
            settle(700)
        },
        Shot("viewer-pack-quality", routes = listOf(Route.Viewer(org.qaqrevival.amr.viewer.ViewerTarget.game("char_4202_haruka")))) {
            settle(1700)
            snap("viewer-packs")
            tap(354, 26)
        },
        Shot("liskarm-outfits", routes = listOf(Route.Viewer(org.qaqrevival.amr.viewer.ViewerTarget.game("char_107_liskam")))) { settle(1800) },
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
        // Two parts that share what a version changes say so, and change hands together.
        Shot("parts-linked", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "battle:char_1012_skadi2")), prepare = ::linkedSample) {
            settle(3000)
            snap("parts-linked-top")
            scroll(700)
        },
        Shot("parts-art", routes = listOf(Route.Part("chararts/char_1012_skadi2.ab", "art:char_1012_skadi2_2")), prepare = ::partsSample) {
            settle(3000)
            snap("parts-art-top")
            scroll(520)
            settle(2500)
        },
        Shot("compare", routes = listOf(Route.Compare("chararts/char_1012_skadi2.ab", "art:char_1012_skadi2_2", "original:chararts/char_1012_skadi2.ab", "original:chararts/char_1012_skadi2.ab"))) { settle(2500) },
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
        Shot("operator-scrolled", routes = listOf(Route.Operator("char_103_angel"))) { settle(1000); scroll(300) },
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
        Shot("mod-warning", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.batch == "pc" }.id)) }),
        Shot("mod-unresolved", pick = { c -> listOf(Route.Mod(c.mods.value.first { it.info.unresolved }.id)) }),
        Shot("mod-deleted", routes = listOf(Route.Mod("gone"))),
        Shot("mod-delete-dialog", routes = listOf(Route.Mod("mod000"))) { tap(386, 26) },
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
        Shot("home-upgrade-stopped", prepare = { it.upgradeStopped.value = "可用空间不足" }),
        Shot("question-usable", prepare = { it.askUsable(6) }) { tap(325, 26) },
        Shot("settings-library-backup", tab = MainTab.SETTINGS) {
            scroll(700)
            tap(180, 520)
            snap("settings-library-backup-dialog")
            tap(290, 836)
        },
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
            val record = controller.applied.value.bundles.values.first()
            controller.picked.value = listOf(record.logical to "skin", "original.ab" to "original").map { (name, type) ->
                org.qaqrevival.amr.viewer.ViewerFile(name, name, type, 8) { ByteArray(0) }
            }
        }) {
            settle(400)
            tap(125, 114)
        },
        Shot("modded-long-list", routes = listOf(Route.Viewer("picked")), prepare = { controller ->
            val chosen = org.qaqrevival.amr.library.choose(controller.mods.value, controller.mods.value.map { it.id })
            controller.mods.value = controller.mods.value.map { it.copy(inUse = it.id in chosen) }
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
        val size = args.firstOrNull { it.startsWith("size=") }?.removePrefix("size=")
        size?.split('x')?.let { (w, h) -> WIDTH = w.toInt(); HEIGHT = h.toInt() }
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
                val suffix = (if (dark) "-dark" else "") + (if (english) "-en" else "") + (if (glass) "" else "-noglass") + (if (size != null) "-$size" else "")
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

    /** Extra steps from the command line: `tap:x,y;hold:x,y;scroll:dy;wait:ms;back;snap:name`. */
    private suspend fun runSteps(stage: Stage, steps: String) {
        for (step in steps.split(';').filter { it.isNotBlank() }) {
            val name = step.substringBefore(':')
            val numbers = step.substringAfter(':', "").split(',').mapNotNull { it.trim().toIntOrNull() }
            when (name) {
                "tap" -> stage.tap(numbers[0], numbers[1])
                "hold" -> stage.hold(numbers[0], numbers[1])
                "scroll" -> stage.scroll(numbers[0])
                "wait" -> stage.settle(numbers[0].toLong())
                "back" -> stage.back()
                "snap" -> stage.snap(step.substringAfter(':'))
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
