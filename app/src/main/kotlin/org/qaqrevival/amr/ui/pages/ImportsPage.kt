package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.ImportBatch
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.batchTitle
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.cards
import org.qaqrevival.amr.ui.dateTime
import org.qaqrevival.amr.ui.importBatches
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.ui.rememberLast
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Waiting
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Every import with the versions it still has in the library, newest first. An import that went
 * wrong (the wrong file, the same pack twice) is taken back here in one go.
 */
@Composable
fun ImportsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val batches = remember(mods) { importBatches(mods) }
    var deleting by remember { mutableStateOf<ImportBatch?>(null) }

    PageScaffold(
        title = stringResource(R.string.imports_title),
        subtitle = if (batches.isEmpty()) "" else stringResource(R.string.imports_summary),
        onBack = { navigator.pop() },
    ) { padding, modifier ->
        val columns = cardColumns()
        LazyColumn(modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(AmrDimens.Gap)) {
            if (batches.isEmpty()) {
                item("empty") {
                    EmptyState(
                        title = stringResource(R.string.imports_empty),
                        summary = stringResource(R.string.imports_empty_hint),
                        icon = MiuixIcons.Symbol.Waiting,
                    )
                }
            }
            cards(batches, columns, key = { it.id }) { batch -> ImportCard(batch) { deleting = batch } }
        }
    }
    val shown = rememberLast(deleting)
    ConfirmDialog(
        show = deleting != null,
        title = shown?.let { pluralStringResource(R.plurals.mods_delete_title, it.mods.size, it.mods.size) }.orEmpty(),
        message = stringResource(R.string.mods_delete_message),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { deleting = null },
        onConfirm = { shown?.let { batch -> amr.delete(batch.mods.map { it.id }) } },
    )
}

@Composable
private fun ImportCard(batch: ImportBatch, onDelete: () -> Unit) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val separator = listSeparator()
    Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
        Column(Modifier.fillMaxHeight().padding(AmrDimens.Card)) {
            Text(batchTitle(batch), style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(dateTime(batch.importedAt), stringResource(R.string.mods_subtitle, batch.mods.size, batch.used)).joinToString(" · "),
                style = MiuixTheme.textStyles.body2,
                color = summary,
            )
            // What was picked, when it is not simply the name again.
            val sources = batch.sources.take(3).joinToString(separator) + if (batch.sources.size > 3) "…" else ""
            if (sources.isNotEmpty() && sources.substringBeforeLast('.') != batchTitle(batch)) {
                Text(sources, style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            val types = remember(batch) { ContentTypes.ALL.mapNotNull { t -> batch.mods.count { t in it.info.tags }.takeIf { it > 0 }?.let { t to it } } }
            Text(
                types.map { (type, count) -> "${stringResource(ContentTypes.label(type))} $count" }.joinToString(" · "),
                style = MiuixTheme.textStyles.footnote1,
                color = summary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // At the bottom also of a card made higher by the one beside it.
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.End) {
                InlineAction(stringResource(R.string.imports_delete), onDelete, icon = MiuixIcons.Symbol.Delete, tone = ActionTone.Danger)
            }
        }
    }
}
