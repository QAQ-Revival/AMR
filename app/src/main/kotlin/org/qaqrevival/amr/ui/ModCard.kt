package org.qaqrevival.amr.ui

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
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * How much a card says about its mod. Mods of one import share a name, so a card leads with what
 * the list around it does not already tell.
 */
enum class ModCardStyle {
    /** In a list that mixes imports: the operator, the type, and the import's name below. */
    FULL,

    /** Under an import's header: the operator and the type. */
    IN_IMPORT,

    /** Under a type's header on an operator's page: the import's name, what sets the mod apart, and when it came. */
    IN_TYPE,
}

/**
 * One mod in a list: picture, who it is for, what kind it is, where it stands, and its switch.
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
    style: ModCardStyle = ModCardStyle.FULL,
    selected: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
    conflict: Boolean = false,
    target: String? = null,
) {
    val info = mod.info
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val title = target ?: if (style == ModCardStyle.IN_TYPE) info.name else modSubject(info)
    val line = if (target != null) info.name else when (style) {
        ModCardStyle.IN_TYPE -> listOf(modVariant(info), dateTime(info.importedAt)).filter { it.isNotEmpty() }.joinToString(" · ")
        else -> modKind(info)
    }
    // The import's name, unless the title already is it.
    val source = info.name.takeIf { style == ModCardStyle.FULL && it != title }
    val attention = info.warnings.isNotEmpty() && status != ModStatus.UNRESOLVED
    Card(
        modifier = modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
        onLongPress = onLongPress,
    ) {
        Row(Modifier.fillMaxWidth().conflictHighlight(conflict && mod.enabled).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModThumbnail(mod, Modifier.size(56.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(line, style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // Working as it should is the usual case and goes unmarked.
                    if (!conflict && status != null && status.needsAttention) StatusTag(status)
                    if (mod.partial) Tag(stringResource(R.string.parts_count, mod.state.parts.orEmpty().size), color = MiuixTheme.colorScheme.primary)
                    if (attention) Tag(stringResource(R.string.tag_attention), color = AmrColors.Warning)
                }
                if (conflict) {
                    Spacer(Modifier.height(4.dp))
                    ConflictTags(true, status == ModStatus.ACTIVE)
                }
                if (source != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(source, style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
