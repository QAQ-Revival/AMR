package org.qaqrevival.amr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.LibraryMod
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * One version in a list: its picture, who it is for, which part, and whether it is in use.
 *
 * @param named also gives the import's name, where the list around the row does not already.
 * @param selected null outside multi-select; otherwise whether this version is ticked.
 */
@Composable
fun VersionRow(
    mod: LibraryMod,
    status: ModStatus?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    named: Boolean = true,
    selected: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
) {
    Card(
        modifier = modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick, onLongPress = onLongPress,
    ) { VersionContent(mod, status, named, selected, onClick) }
}

/**
 * Line [index] of the [count] that make one card of an import: its next [mods], as many beside
 * each other as there are [columns]. Lines stay lazy items while the import reads as one card.
 */
@Composable
fun VersionLine(index: Int, count: Int, columns: Int, mods: List<LibraryMod>, cell: @Composable (LibraryMod, Modifier) -> Unit) {
    Column(Modifier.cardSegment(index, count)) {
        // Between versions the rule starts where their names do; under the header, and across columns, it is whole.
        Box(Modifier.fillMaxWidth().padding(start = if (index == 1 || columns > 1) 14.dp else 80.dp, end = 14.dp)
            .height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
        Row {
            for (mod in mods) key(mod.id) { cell(mod, Modifier.weight(1f)) }
            repeat(columns - mods.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** A version as [VersionLine] has it, without a card of its own. */
@Composable
fun VersionCell(
    mod: LibraryMod, status: ModStatus?, onClick: () -> Unit, modifier: Modifier, named: Boolean, selected: Boolean?, onLongPress: () -> Unit,
) {
    Box(modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress)) { VersionContent(mod, status, named, selected, onClick) }
}

@Composable
private fun VersionContent(mod: LibraryMod, status: ModStatus?, named: Boolean, selected: Boolean?, onClick: () -> Unit) {
    val info = mod.info
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val title = modSubject(info)
    val source = info.name.takeIf { named && it != title }
    val attention = info.warnings.isNotEmpty() && status != ModStatus.UNRESOLVED
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ModThumbnail(mod, Modifier.size(56.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(modKind(info), style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (source != null) {
                Spacer(Modifier.height(2.dp))
                Text(source, style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (attention) Tag(stringResource(R.string.tag_attention), color = AmrColors.Warning)
            when {
                status == null -> Unit
                status.needsAttention -> StatusTag(status)
                else -> Tag(stringResource(R.string.parts_in_use), color = AmrColors.Success)
            }
            if (selected != null) Checkbox(state = ToggleableState(selected), onClick = onClick)
        }
    }
}
