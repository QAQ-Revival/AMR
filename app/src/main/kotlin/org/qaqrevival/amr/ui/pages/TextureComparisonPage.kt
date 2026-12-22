package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.WHOLE_FILE
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.ui.*
import org.qaqrevival.amr.ui.viewer.ChoiceStrip
import org.qaqrevival.amr.ui.viewer.ScrubBar
import org.qaqrevival.amr.ui.viewer.ZoomState
import org.qaqrevival.amr.ui.viewer.zoomable
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.assets.TextureDifference
import org.qaqrevival.amr.unity.assets.TextureDifference.Kind
import org.qaqrevival.amr.unity.merge.DifferenceMask
import org.qaqrevival.amr.unity.merge.Surface
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.merge.TextureReview
import org.qaqrevival.amr.viewer.*
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.min
import kotlin.math.roundToInt

private val comparisonLock = Mutex()

private suspend fun <T> loadComparison(block: suspend CoroutineScope.() -> T): Result<T> = try {
    Result.success(withContext(Dispatchers.Default) { comparisonLock.withLock { block() } })
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
} catch (e: OutOfMemoryError) {
    Result.failure(e)
}

internal class Frame(
    val a: ImageBitmap, val b: ImageBitmap, val mask: DifferenceMask?,
    val stats: TextureDifference.Result?, val sizeA: String, val sizeB: String,
    val skipped: Boolean, val pose: Boolean,
)

private fun Surface.image(media: ViewerMedia) = media.image(Pixels(w, h, data, pma))

private fun ImageBitmap.surface(): Surface {
    val pixels = IntArray(width * height)
    readPixels(pixels)
    return Surface(width, height, pixels, false)
}

/** The two sides always come from original decoded data, bypassing normal preview filters.
 * Render single-page Spine on the same skeleton at the same time for both sides. */
private fun frame(
    review: TextureReview, index: Int, media: ViewerMedia, hd: Boolean, pose: Boolean, check: () -> Unit,
): Frame {
    val codec = TextureCodec { t -> media.decode(t, maxOf(t.width, t.height))?.argb }
    val pair = review.load(index, codec, check) ?: error("Cannot decode page")
    val entry = review.options[index]
    val left = pair.before
    val right = pair.after
    val stats = when {
        entry.layoutChanged -> TextureDifference.Result(Kind.LAYOUT)
        hd -> null
        else -> TextureDifference.compare(left.data, left.w, left.h, right.data, right.w, right.h, check)
    }
    check()
    val sizeA = "${left.w}×${left.h}"
    val sizeB = "${right.w}×${right.h}"
    val a = left.image(media)
    val b = if (left === right) a else right.image(media)
    val spine = entry.spine ?: entry.originalSpine?.takeIf { entry.layoutChanged && it.pages.size == 1 }
    val skipped = hd && review.other == null && pair.factor == 0
    if (pose && spine != null) {
        fun snapshot(image: ImageBitmap, other: Boolean = false): ImageBitmap? {
            val owner = if (other) review.other ?: review.source else review.source
            val rig = if (other) entry.incomingSpine ?: spine else spine
            val data = ViewerDecode.spine(owner, rig, media, enhance = false, singlePage = image)
            return SpineSnapshot.render(data, media, 1536)
        }
        val first = runCatching { snapshot(a) }.getOrNull()
        check()
        val second = runCatching { snapshot(b, true) }.getOrNull()
        if (first != null && second != null) {
            val mask = DifferenceMask.between(first.surface(), second.surface(), check)
            return Frame(first, second, mask, stats, sizeA, sizeB, skipped, true)
        }
    }
    return Frame(a, b, DifferenceMask.between(left, right, check), stats, sizeA, sizeB, skipped, false)
}

internal enum class CompareMode(val label: Int) {
    STACK(R.string.compare_stack), OVERLAY(R.string.compare_overlay),
    WIPE(R.string.compare_wipe), DIFFERENCE(R.string.compare_highlight)
}

/** One mode at a time. Keep the mix and the heat scale independent when
 * changing modes or inspecting another page of the same comparison. */
@Composable
internal fun ColumnScope.ComparisonView(
    shown: Frame, first: String, last: String, zoom: ZoomState, area: Modifier,
    mode: CompareMode, select: (CompareMode) -> Unit, hd: Boolean,
) {
    var blend by rememberSaveable { mutableFloatStateOf(.5f) }
    var gain by rememberSaveable { mutableIntStateOf(if (hd) 4 else 1) }
    var filter by rememberSaveable { mutableStateOf(false) }
    val scheme = MiuixTheme.colorScheme
    val media = LocalAmr.current.media
    val mask = shown.mask
    val difference = mode == CompareMode.DIFFERENCE && mask != null
    val cutoff = if (filter && (mask?.peak ?: 0) > 6) 6 else 0
    when {
        difference -> {
            val data = checkNotNull(mask)
            val heat by key(data) {
                produceState<ImageBitmap?>(null, gain, cutoff) {
                    if (data.peak > 0) value = loadComparison {
                        media.image(Pixels(data.w, data.h, data.overlay(cutoff, gain) { ensureActive() }))
                    }.getOrNull()
                }
            }
            ComparePane("$first\n$last", shown.a, null, heat, 0f, zoom, area, grey = true)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val title = stringResource(R.string.compare_sensitivity)
                Text(title, style = MiuixTheme.textStyles.footnote1)
                ScrubBar((gain-1)/31f, { gain = 1 + (it*31).roundToInt() }, Modifier.weight(1f).semantics {
                    contentDescription = title
                    progressBarRangeInfo = ProgressBarRangeInfo(gain.toFloat(), 1f..32f, 30)
                    setProgress { gain = it.roundToInt().coerceIn(1,32); true }
                })
                Text("$gain×", style = MiuixTheme.textStyles.body2, color = scheme.primary)
                if (data.peak > 6) InlineAction(stringResource(R.string.compare_suppress), { filter = !filter },
                    tone = if (filter) ActionTone.Primary else ActionTone.Neutral)
            }
        }
        mode == CompareMode.STACK -> {
            ComparePane(first, shown.a, null, null, 0f, zoom, area)
            Spacer(Modifier.height(6.dp))
            ComparePane(last, shown.b, null, null, 0f, zoom, area)
        }
        else -> {
            val wipe = mode != CompareMode.OVERLAY
            ComparePane("$first\n$last", shown.a, shown.b, null, blend, zoom, area,
                wipe = if (wipe) ({ v -> blend = v }) else null)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A", Modifier.clickable { blend = 0f }.padding(8.dp), color = scheme.primary)
                val label = stringResource(if (wipe) R.string.compare_wipe else R.string.compare_opacity)
                ScrubBar(blend, { blend = it }, Modifier.weight(1f).semantics {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(blend, 0f..1f)
                    setProgress { blend = it.coerceIn(0f, 1f); true }
                })
                Text("B ${(blend * 100).roundToInt()}%", Modifier.clickable { blend = 1f }.padding(8.dp), color = scheme.primary)
            }
        }
    }
    // All four choices fit in one track. The active one is also announced as a tab.
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth()
        .clip(RoundedCornerShape(16.dp)).background(scheme.onSurface.copy(alpha = .06f))
        .padding(3.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        CompareMode.entries.forEach { choice ->
            val selected = (if (mode == CompareMode.DIFFERENCE && mask == null) CompareMode.WIPE else mode) == choice
            val enabled = choice != CompareMode.DIFFERENCE || mask != null
            val tint = when {
                !enabled -> scheme.disabledOnSurface
                selected -> scheme.primary
                else -> scheme.onSurface
            }
            Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(13.dp))
                .background(if (selected) scheme.surfaceContainer else Color.Transparent)
                .selectable(selected, enabled, role = Role.Tab) { select(choice) }.padding(vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                Text(stringResource(choice.label), color = tint, style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


@Composable
internal fun ImportComparison(offer: org.qaqrevival.amr.work.HeldImport) {
    val amr = LocalAmr.current
    val review = offer.comparison ?: return
    val scheme = MiuixTheme.colorScheme
    fun decide(keep: Boolean) { offer.decision.complete(keep) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { decide(false) },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(Modifier.fillMaxSize().background(scheme.surface).systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.similar_import), style = MiuixTheme.textStyles.headline2)
            Text(offer.files.last(), style = MiuixTheme.textStyles.footnote1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            var index by remember { mutableIntStateOf(0) }
            var mode by remember { mutableStateOf(CompareMode.WIPE) }
            if (review.options.size > 1) {
                ChoiceStrip(review.options.map { it.name }, index) { index = it }
            }
            val loaded by produceState<Result<Frame>?>(null, index) {
                value = null
                value = loadComparison { frame(review, index, amr.media, hd = false, pose = true) { ensureActive() } }
            }
            val shown = loaded?.getOrNull()
            if (shown == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Footnote(stringResource(if (loaded == null) R.string.compare_reading else R.string.compare_unknown))
                }
            } else {
                val zoom = remember(shown) { ZoomState() }
                val area = Modifier.fillMaxWidth().weight(1f)
                val first = "A · " + stringResource(R.string.import_existing) + " · " + offer.files[0] + "  " + shown.sizeA
                val last = "B · " + stringResource(R.string.import_incoming) + " · " + offer.files[1] + "  " + shown.sizeB
                ComparisonView(shown, first, last, zoom, area, mode, { mode = it }, hd = false)
            }
            Footnote(stringResource(R.string.import_match_hint))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                InlineAction(stringResource(R.string.import_skip_one), { decide(false) })
                InlineAction(stringResource(R.string.import_keep_one), { decide(true) }, tone = ActionTone.Primary)
            }
        }
    }
}

@Composable
internal fun TextureComparisonPage(route: Route.Compare) {
    val amr = LocalAmr.current
    val nav = LocalNavigator.current
    val settings by amr.settings.collectAsState()
    val applied by amr.applied.collectAsState()
    val busy by amr.progress.collectAsState()
    val hd = route.candidate == null
    val scope = QualityScope(logical = route.logical, part = route.key)
    val policy = settings.quality
    val record = applied.bundles[route.logical.lowercase()]
    val installed = hd && route.active && policy.active(scope) && (record?.enhancedPages ?: 0) > 0
    var reference by rememberSaveable(route) { mutableStateOf(route.source) }
    var choosing by remember { mutableStateOf(false) }
    val mods by amr.mods.collectAsState()
    val offers = remember(mods, route) {
        val part = PartRef(route.logical.lowercase(), route.key ?: WHOLE_FILE)
        if (hd) emptyList() else partSlots(mods.filter { it.info.file.logical.equals(part.logical, ignoreCase = true) }, listOf(part)).firstOrNull { it.ref == part }?.offers.orEmpty()
    }
    val labels = mapOf(ViewerTarget.original(route.logical) to stringResource(R.string.parts_original)) +
        offers.associate { ViewerTarget.mod(it.id) to versionName(it, offers) }
    val ref = if (installed) ViewerTarget.BEFORE + route.logical else reference
    val second = if (installed) ViewerTarget.bundle(route.logical) else route.candidate
    val comparison by produceState<Result<TextureReview>?>(null, ref, second, record, busy != null) {
        value = null
        if (busy != null) return@produceState
        value = loadComparison {
            suspend fun read(target: String): BundleViewer {
                val file = amr.viewerFiles(target).single { it.title.equals(route.logical, ignoreCase = true) }
                return BundleViewer.open(file, amr.media)
            }
            val left = read(ref)
            ensureActive()
            val right = second?.let { read(it) }
            TextureReview(left.contents, right?.contents, route.key, right?.file?.changed.orEmpty() + left.file.changed,
                if (hd && right == null) left.originalAtlas() else null)
                .also { require(it.options.isNotEmpty()) }
        }
    }
    val review = comparison?.getOrNull()
    var selection by rememberSaveable(route, reference) { mutableIntStateOf(0) }
    val index = selection.coerceIn(0, (review?.options?.lastIndex ?: 0).coerceAtLeast(0))
    var pose by rememberSaveable(route) { mutableStateOf(true) }
    var mode by rememberSaveable { mutableStateOf(CompareMode.WIPE) }
    val loaded by produceState<Result<Frame>?>(null, review, index, pose) {
        value = null
        if (review != null) value = loadComparison { frame(review, index, amr.media, hd, pose) { ensureActive() } }
    }
    val shown = loaded?.getOrNull()
    val option = review?.options?.getOrNull(index)
    val zoom = remember(shown) { ZoomState() }
    var panel by remember { mutableStateOf(IntSize.Zero) }
    val scheme = MiuixTheme.colorScheme
    Column(Modifier.fillMaxSize().background(scheme.surface).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TopBarButton(MiuixIcons.Symbol.ChevronBackward, stringResource(R.string.action_back)) { nav.pop() }
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (hd) R.string.quality_compare else R.string.compare_textures),
                    style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(option?.name ?: route.logical.substringAfterLast('/'), style = MiuixTheme.textStyles.footnote1,
                    color = scheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (!hd && labels.size > 2) InlineAction(stringResource(R.string.compare_reference), { choosing = true })
            if (hd && route.active) {
                Text(stringResource(if (route.key == null) R.string.quality_bundle else R.string.quality_part), style = MiuixTheme.textStyles.footnote1)
                Switch(checked = policy.active(scope), enabled = busy == null && policy.parentEnabled(scope),
                    onCheckedChange = { amr.setTextureQuality(scope, it) })
            }
        }
        if (review != null && (review.options.size > 1 || option?.spine != null)) {
            Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (review.options.size > 1) {
                    val names = review.options.map { item ->
                        when (item.role) {
                            SpineRole.FRONT -> stringResource(R.string.viewer_role_front)
                            SpineRole.BACK -> stringResource(R.string.viewer_role_back)
                            SpineRole.BASE -> stringResource(R.string.viewer_role_base)
                            else -> item.name
                        }
                    }
                    ChoiceStrip(names.mapIndexed { i, name -> if (names.count { it == name } > 1) "$name · ${i + 1}" else name },
                        index, Modifier.weight(1f)) { selection = it }
                } else Spacer(Modifier.weight(1f))
                if (option?.spine != null) InlineAction(
                    stringResource(if (pose) R.string.compare_atlas else R.string.compare_model), { pose = !pose })
            }
        }
        if (shown == null) {
            val label = when {
                busy != null -> R.string.compare_busy
                comparison?.isFailure == true || loaded?.isFailure == true -> R.string.compare_unknown
                else -> R.string.compare_reading
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { Footnote(stringResource(label)) }
        } else {
            val titleA = if (hd) stringResource(R.string.compare_before) else labels[reference] ?: stringResource(R.string.parts_in_use)
            val titleB = if (hd) stringResource(if (installed) R.string.compare_written else R.string.compare_after)
                else labels[route.candidate] ?: stringResource(R.string.compare_candidate)
            val first = "A · $titleA  ${shown.sizeA}"
            val last = "B · $titleB  ${shown.sizeB}"
            val area = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp).onSizeChanged { current ->
                if (panel.width > 0 && panel.height > 0 && zoom.zoomed && current != panel) {
                    fun fit(size: IntSize) = min(size.width.toFloat() / shown.a.width, size.height.toFloat() / shown.a.height)
                    zoom.transform(1f, zoom.offset * (fit(current) / fit(panel) - 1f), Offset.Zero, current)
                }
                panel = current
            }
            ComparisonView(shown, first, last, zoom, area, mode, { mode = it }, hd)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f)) {
                    val result = shown.stats
                    val mask = shown.mask
                    val label = when {
                        shown.skipped -> stringResource(R.string.compare_skipped)
                        mask == null -> stringResource(R.string.compare_layout)
                        result != null -> findingText(result)
                        mask.changed == 0 -> stringResource(R.string.compare_no_visible)
                        else -> stringResource(R.string.compare_pixels, mask.changed, mask.peak)
                    }
                    Text(label, style = MiuixTheme.textStyles.footnote1, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (result?.kind == Kind.LOCAL) AmrColors.Warning else scheme.onSurface)
                    val detail = when {
                        mode == CompareMode.DIFFERENCE && mask != null && mask.peak > 0 -> stringResource(R.string.compare_legend)
                        result != null && result.changed > 0 -> stringResource(R.string.compare_pixels, result.changed, result.peak)
                        else -> stringResource(R.string.compare_gestures)
                    }
                    Text(detail, style = MiuixTheme.textStyles.footnote1, color = scheme.onSurfaceVariantSummary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (zoom.zoomed) InlineAction(stringResource(R.string.compare_reset), zoom::reset)
                else if ((shown.mask?.peak ?: 0) > 0) InlineAction(stringResource(R.string.compare_locate), {
                    val m = shown.mask!!
                    val scale = min(panel.width.toFloat() / shown.a.width, panel.height.toFloat() / shown.a.height)
                    val focused = !shown.pose && shown.stats?.kind == Kind.LOCAL
                    val px = if (focused) (shown.stats!!.x + .5f) / maxOf(shown.a.width, shown.b.width) else m.x
                    val py = if (focused) (shown.stats!!.y + .5f) / maxOf(shown.a.height, shown.b.height) else m.y
                    val location = Offset(panel.width / 2f + (px - .5f) * shown.a.width * scale,
                        panel.height / 2f + (py - .5f) * shown.a.height * scale)
                    zoom.transform(5f, Offset(panel.width / 2f, panel.height / 2f) - location, location, panel)
                })
            }
        }
    }
    AmrSheet(show = choosing, title = stringResource(R.string.compare_reference), onDismissRequest = { choosing = false }) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(labels.entries.filter { it.key != route.candidate }, key = { it.key }) { (target, title) ->
                Text(title, modifier = Modifier.fillMaxWidth().clickable { reference = target; choosing = false }
                    .padding(horizontal = AmrDimens.Page, vertical = 16.dp),
                    color = if (target == reference) scheme.primary else scheme.onSurface)
            }
        }
    }
}

@Composable
private fun findingText(r: TextureDifference.Result) = when (r.kind) {
    Kind.EXACT -> stringResource(R.string.compare_same)
    Kind.NOISE -> stringResource(R.string.compare_noise)
    Kind.RESIZED -> stringResource(R.string.compare_resize)
    Kind.LOCAL -> stringResource(R.string.compare_local, r.x, r.y, r.window)
    Kind.DIFFERENT -> stringResource(R.string.compare_different)
    Kind.LAYOUT -> stringResource(R.string.compare_layout)
    Kind.UNAVAILABLE -> stringResource(R.string.compare_unknown)
}

// Dim the reference, including translucent edges, against the same neutral
// background as QAQR. The heat texture itself must stay in colour.
private val heatPaper = Color(0xff121419)
private val greyReference = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .068f, .229f, .023f, 0f, 30f,
    .068f, .229f, .023f, 0f, 31f,
    .068f, .229f, .023f, 0f, 36f,
    0f, 0f, 0f, 1f, 0f,
)))

@Composable
private fun ComparePane(
    title: String, first: ImageBitmap, second: ImageBitmap?, highlight: ImageBitmap?,
    fraction: Float, zoom: ZoomState, modifier: Modifier, wipe: ((Float) -> Unit)? = null, grey: Boolean = false,
) {
    val divider = MiuixTheme.colorScheme.primary
    val currentFraction by rememberUpdatedState(fraction)
    val change by rememberUpdatedState(wipe)
    var width by remember { mutableIntStateOf(1) }
    val inset = with(LocalDensity.current) { 20.dp.roundToPx() }
    Box(modifier.onSizeChanged { width = it.width.coerceAtLeast(1) }.clip(RoundedCornerShape(16.dp))
        .background(if (grey) heatPaper else MiuixTheme.colorScheme.surfaceContainer).zoomable(zoom)) {
        // Redraw at the zoomed size so the preview never magnifies a screen-resolution cache.
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            fun layer(bitmap: ImageBitmap, alpha: Float, blend: BlendMode, fit: ImageBitmap = bitmap) {
                val scale = min(size.width / fit.width, size.height / fit.height) * zoom.scale
                val w = (fit.width * scale).roundToInt().coerceAtLeast(1)
                val h = (fit.height * scale).roundToInt().coerceAtLeast(1)
                val x = ((size.width - w) / 2 + zoom.offset.x).roundToInt()
                val y = ((size.height - h) / 2 + zoom.offset.y).roundToInt()
                drawImage(bitmap, srcOffset = IntOffset.Zero, srcSize = IntSize(bitmap.width, bitmap.height),
                    dstOffset = IntOffset(x, y), dstSize = IntSize(w, h), alpha = alpha, blendMode = blend,
                    colorFilter = if (grey && bitmap === first) greyReference else null,
                    filterQuality = FilterQuality.Low)
            }
            if (wipe != null && second != null) {
                val seam = size.width * (1f - fraction)
                clipRect(right = seam) { layer(first, 1f, BlendMode.SrcOver) }
                clipRect(left = seam) { layer(second, 1f, BlendMode.SrcOver) }
                drawLine(divider, Offset(seam, 0f), Offset(seam, size.height), 2.dp.toPx())
                drawCircle(divider, 8.dp.toPx(), Offset(seam, size.height/2))
            } else {
                layer(first, 1f - fraction, BlendMode.SrcOver)
                if (second != null) layer(second, fraction, BlendMode.Plus)
            }
            if (highlight != null) layer(highlight, 1f, BlendMode.SrcOver, first)
        }
        if (wipe != null) {
            Box(Modifier.offset { IntOffset(((1f - fraction)*width).roundToInt()-inset, 0) }
                .width(40.dp).fillMaxHeight().pointerInput(width) {
                    var position = 0f
                    detectHorizontalDragGestures(onDragStart = { position = currentFraction }) { event, distance ->
                        event.consume()
                        position = (position - distance / width).coerceIn(0f, 1f)
                        change?.invoke(position)
                    }
                })
        }
        Text(title, modifier = Modifier.padding(8.dp).background(Color.Black.copy(alpha = .62f), RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, style = MiuixTheme.textStyles.footnote1,
            maxLines = if (second == null && !grey) 1 else 2, overflow = TextOverflow.Ellipsis)
    }
}
