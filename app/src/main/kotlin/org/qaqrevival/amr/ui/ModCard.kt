package org.qaqrevival.amr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * One mod in a list: picture, name, who it is for, what it changes, and its switch.
 *
 * @param selected null outside multi-select; otherwise whether this mod is ticked.
 */
@Composable
fun ModCard(
    mod: LibraryMod,
    status: ModStatus?,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val amr = LocalAmr.current
    val info = mod.info
    Card(
        modifier = modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
        onLongPress = onLongPress,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModThumbnail(mod, Modifier.size(64.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(info.name, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val separator = listSeparator()
                val names = info.characters.take(2).mapNotNull { amr.operator(it) }.map { operatorName(it) }
                val line = remember(names, info.characters.size, info.author, separator) {
                    buildList {
                        if (names.isNotEmpty()) add(names.joinToString(separator) + if (info.characters.size > names.size) "…" else "")
                        if (info.author.isNotEmpty()) add(info.author)
                    }.joinToString(" · ")
                }
                if (line.isNotEmpty()) {
                    Text(line, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val attention = info.warnings.isNotEmpty() && status != ModStatus.UNRESOLVED
                if (status != null || info.tags.isNotEmpty() || attention) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), maxLines = 1) {
                        if (status != null) StatusTag(status)
                        if (attention) Tag(stringResource(R.string.tag_attention), color = AmrColors.Warning)
                        info.tags.take(3).forEach { Tag(stringResource(ContentTypes.label(it))) }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (selected != null) {
                Checkbox(state = ToggleableState(selected), onClick = onClick)
            } else {
                Switch(checked = mod.enabled, onCheckedChange = onToggle, enabled = status != ModStatus.UNRESOLVED || mod.enabled)
            }
        }
    }
}
