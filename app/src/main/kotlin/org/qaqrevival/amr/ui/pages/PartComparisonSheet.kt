package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.PartSlot
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.viewer.LocalViewerCache
import org.qaqrevival.amr.unity.assets.TextureDifference.Kind
import org.qaqrevival.amr.unity.merge.PartDifferences
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.viewer.BundleViewer
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val comparisonLock = Mutex()

/** Purely on demand. Selecting a reference never toggles either version. */
@Composable
internal fun PartComparisonSheet(slot: PartSlot, source: String?, busy: Boolean, close: () -> Unit) {
    val amr = LocalAmr.current
    val cache = LocalViewerCache.current
    val current = slot.offers.firstOrNull { it.mod.id == source }
    var reference by remember(source, slot.logical, slot.key) { mutableStateOf<String?>(null) }
    val original = ViewerTarget.original(slot.logical)
    val selected = reference
    val stamps = slot.offers.map { it.mod.id to it.mod.info.files.single().sha1 }
    val findings by produceState<List<PartDifferences.Finding>?>(null, source, selected, stamps, busy) {
        value = null
        if (source == null || selected == null || busy) return@produceState
        value = try {
            withContext(Dispatchers.Default) {
                comparisonLock.withLock {
                    suspend fun read(target: String): BundleViewer {
                        val file = amr.viewerFiles(target).single { it.title.equals(slot.logical, ignoreCase = true) }
                        cache?.get(file.key)?.takeIf { it.file.size == file.size && it.file.changed == file.changed }?.let { return it }
                        return BundleViewer.open(file, amr.media).also { cache?.put(file, it) }
                    }
                    val left = read(ViewerTarget.mod(source))
                    ensureActive()
                    val right = read(selected)
                    val codec = TextureCodec { tex -> amr.media.decode(tex, maxOf(tex.width, tex.height))?.argb }
                    PartDifferences.compare(left.contents, right.contents, slot.key, codec) { ensureActive() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        } catch (_: OutOfMemoryError) {
            emptyList()
        }
    }
    AmrSheet(show = current != null, title = stringResource(R.string.compare_textures), onDismissRequest = close) {
        if (current == null) return@AmrSheet
        val choices = listOf(original to stringResource(R.string.parts_original)) +
            slot.offers.filter { it.mod.id != source }.map { ViewerTarget.mod(it.mod.id) to versionName(it.mod, slot.offers) }
        val name = versionName(current.mod, slot.offers)
        val other = choices.firstOrNull { it.first == selected }?.second
        Footnote(if (other == null) stringResource(R.string.compare_choose, name) else "$name ↔ $other")
        LazyColumn(Modifier.fillMaxWidth()) {
            if (other != null) {
                val results = findings
                when {
                    busy -> item { Footnote(stringResource(R.string.compare_busy)) }
                    results == null -> item { Footnote(stringResource(R.string.compare_reading)) }
                    results.isEmpty() -> item { Footnote(stringResource(R.string.compare_unknown)) }
                    else -> items(results) { FindingRow(it) }
                }
            }
            item { Footnote(stringResource(R.string.compare_hint), Modifier.padding(vertical = 8.dp)) }
            items(choices, key = { it.first }) { (target, title) ->
                Text(
                    title, style = MiuixTheme.textStyles.body1,
                    color = if (selected == target) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) { reference = target }
                        .padding(horizontal = AmrDimens.Page, vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun FindingRow(item: PartDifferences.Finding) {
    val r = item.result
    val description = when (r.kind) {
        Kind.EXACT -> stringResource(R.string.compare_same)
        Kind.NOISE -> stringResource(R.string.compare_noise)
        Kind.RESIZED -> stringResource(R.string.compare_resize)
        Kind.LOCAL -> stringResource(R.string.compare_local, r.x, r.y, r.window)
        Kind.DIFFERENT -> stringResource(R.string.compare_different)
        Kind.LAYOUT -> stringResource(R.string.compare_layout)
        Kind.UNAVAILABLE -> stringResource(R.string.compare_unknown)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = AmrDimens.Page, vertical = 8.dp)) {
        Text(listOf(item.name, item.sizes).filter { it.isNotBlank() }.joinToString(" · "),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(description, style = MiuixTheme.textStyles.body2,
            color = if (r.kind == Kind.LOCAL) AmrColors.Warning else MiuixTheme.colorScheme.onSurface)
        if (r.changed > 0) Text(stringResource(R.string.compare_pixels, r.changed, r.peak),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
