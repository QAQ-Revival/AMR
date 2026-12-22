package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.interaction.MutableInteractionSource
import org.qaqrevival.amr.ui.pressState
import org.qaqrevival.amr.ui.touchTarget
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.partLabel
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Starred
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ModAction { Menu, Edit, Delete }

/** One menu per page, so filtering or recycling a card cannot move an action onto another version. */
@Composable
internal fun rememberModMenu(part: PartRef): (String) -> Unit {
    val amr = LocalAmr.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var action by rememberSaveable { mutableStateOf(ModAction.Menu) }
    val id = selected
    if (id != null) {
        val mods by amr.mods.collectAsState()
        val mod = mods.firstOrNull { it.id == id }
        if (mod != null) key(id) {
            val close = { selected = null }
            AmrSheet(action == ModAction.Menu, mod.info.name, close) {
                ArrowPreference(title = stringResource(R.string.mod_refresh), summary = stringResource(R.string.mod_refresh_hint),
                    onClick = { close(); amr.refreshMod(id) })
                ArrowPreference(title = stringResource(R.string.mod_edit_title), onClick = { action = ModAction.Edit })
                if (mod.info.slots.singleOrNull() == part) {
                    Text(
                        stringResource(R.string.part_delete, partLabel(part.key, part.logical)),
                        style = MiuixTheme.textStyles.body1, color = AmrColors.Danger,
                        modifier = Modifier.fillMaxWidth().clickable { action = ModAction.Delete }.padding(18.dp),
                    )
                } else {
                    Text(stringResource(if (mod.info.pending) R.string.parts_pending else R.string.part_delete_blocked),
                        style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(18.dp))
                }
            }
            EditSheet(action == ModAction.Edit, mod.info, close)
            DeleteModDialog(action == ModAction.Delete, mod, close, part = part)
        }
    }
    return remember { { value -> action = ModAction.Menu; selected = value } }
}

@Composable
internal fun DeleteModDialog(show: Boolean, mod: LibraryMod, onDismiss: () -> Unit, onDeleted: () -> Unit = {}, part: PartRef? = null) {
    if (part != null && mod.info.slots.singleOrNull() != part) return
    val impact = when {
        mod.info.parts.size > 1 -> stringResource(R.string.mod_delete_linked, mod.info.parts.size)
        part != null -> stringResource(R.string.part_delete_scope, partLabel(part.key, part.logical))
        else -> null
    }
    val amr = LocalAmr.current
    ConfirmDialog(
        show = show,
        title = stringResource(R.string.mod_delete_title, mod.info.name),
        message = listOfNotNull(impact, stringResource(if (mod.inUse) R.string.mod_delete_enabled else R.string.mod_delete_disabled)).joinToString("\n"),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = onDismiss,
        onConfirm = { onDeleted(); amr.delete(listOf(mod.id), part) },
    )
}

/** Picked document references live only in the draft until the user saves. */
@Composable
internal fun EditSheet(show: Boolean, info: ModInfo, onDismiss: () -> Unit) {
    val amr = LocalAmr.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(R.string.preview_invalid)
    key(info.id, show) {
        val name = rememberTextFieldState(info.name)
        val description = rememberTextFieldState(info.description)
        var images by rememberSaveable { mutableStateOf(ArrayList(info.previews)) }
        val pager = rememberPagerState { images.size }

        fun runEdit(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            error = null
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: invalid
                } finally {
                    busy = false
                }
            }
        }
        fun pick() = runEdit {
            val picked = amr.pickPreviewImages()
            if (picked.isNotEmpty()) {
                val at = images.indexOfFirst { it.startsWith("render") }.takeIf { it >= 0 } ?: images.size
                images = ArrayList(images).apply { addAll(at, picked) }
                pager.requestScrollToPage(at)
            }
        }
        AmrSheet(
            show = show,
            title = stringResource(R.string.mod_edit_title),
            onDismissRequest = { if (!busy) { error = null; onDismiss() } },
            confirm = stringResource(R.string.action_save),
            confirmEnabled = !busy && name.text.isNotBlank(),
            onConfirm = {
                runEdit {
                    amr.edit(info.id, name.text.toString(), description.text.toString(), images)
                    onDismiss()
                }
            },
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = AmrDimens.Page),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassTextField(state = name, label = stringResource(R.string.mod_name), lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
                GlassTextField(
                    state = description, label = stringResource(R.string.mod_description),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mod_previews, images.size), modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.subtitle)
                    InlineAction(stringResource(R.string.preview_add), { pick() }, enabled = !busy, tone = ActionTone.Primary)
                }
                error?.let { Text(it, color = AmrColors.Danger, style = MiuixTheme.textStyles.body2) }
                if (images.isNotEmpty()) {
                    val page = pager.currentPage.coerceIn(images.indices)
                    val enabled = !busy && !pager.isScrollInProgress
                    val height = (LocalWindowInfo.current.containerDpSize.height * 0.36f).coerceIn(190.dp, 360.dp)
                    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainerHigh)) {
                        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { i ->
                            val source = images[i]
                            AsyncImage(
                                model = if (source in info.previews) amr.preview(info.id, source) else source,
                                contentDescription = stringResource(R.string.viewer_image_label, i + 1),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        PreviewButton(Modifier.align(Alignment.TopStart), enabled && page != 0, onClick = {
                            images = ArrayList(images).apply { add(0, removeAt(page)) }
                            pager.requestScrollToPage(0)
                        }) {
                            Icon(
                                symbol(MiuixIcons.Symbol.Starred),
                                stringResource(if (page == 0) R.string.preview_cover else R.string.preview_as_cover),
                                tint = if (page == 0) AmrColors.Favorite else Color.White,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        PreviewButton(Modifier.align(Alignment.TopEnd), enabled, onClick = {
                            images = ArrayList(images).apply { removeAt(page) }
                            pager.requestScrollToPage(page.coerceAtMost(images.lastIndex).coerceAtLeast(0))
                        }) {
                            Icon(symbol(MiuixIcons.Symbol.Close1), stringResource(R.string.action_remove),
                                tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        val cover = if (page == 0) stringResource(R.string.preview_cover) + " · " else ""
                        Text(
                            "$cover${page + 1} / ${images.size}",
                            color = Color.White, style = MiuixTheme.textStyles.footnote1,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                                .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewButton(modifier: Modifier, enabled: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.padding(3.dp).size(48.dp).touchTarget(source, enabled, onClick)
            .padding(6.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).pressState(source),
        contentAlignment = Alignment.Center,
    ) { content() }
}
