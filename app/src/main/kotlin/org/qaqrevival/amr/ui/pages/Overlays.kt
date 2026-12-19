package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.ui.InputDialog
import org.qaqrevival.amr.ui.rememberPageBackdrop
import org.qaqrevival.amr.work.OperationResult
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

/** Dialogs and sheets that any page can trigger through the operation runner. */
@Composable
fun GlobalOverlays() {
    val graph = AmrApplication.graph
    val runner = graph.operations
    val password by runner.password.collectAsState()
    val found by runner.found.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val resources = androidx.compose.ui.platform.LocalResources.current
    var detail by remember { mutableStateOf<OperationResult?>(null) }

    LaunchedEffect(runner) {
        runner.results.collect { result ->
            if (!result.success) {
                detail = result
            } else {
                snackbar.showSnackbar(resources.getString(R.string.item_detail, result.title, result.message))
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(state = snackbar, modifier = Modifier.padding(bottom = 96.dp))
    }

    detail?.let { result ->
        GlassDialog(
            onDismissRequest = { detail = null },
            show = true,
            backdrop = null,
            title = result.title,
            summary = result.message,
        ) {
            Column {
                if (result.details.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(result.details.take(60)) { line ->
                            Text(line, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                GlassDialogButton(onClick = { detail = null }, modifier = Modifier.fillMaxWidth(), role = GlassDialogButtonRole.Primary) { Text(stringResource(R.string.action_got_it)) }
            }
        }
    }

    val request = password
    InputDialog(
        show = request != null,
        title = stringResource(if (request?.wrong == true) R.string.password_wrong else R.string.password_needed),
        summary = request?.let { stringResource(R.string.password_summary, it.archive) },
        label = stringResource(R.string.password_label),
        password = true,
        onDismiss = { if (runner.password.value != null) runner.answerPassword(null) },
        onConfirm = { runner.answerPassword(it) },
    )

    val list = found
    if (list != null) {
        val backdrop = rememberPageBackdrop()
        val chosen = remember(list) { list.map { it.path }.toMutableStateList() }
        GlassBottomSheet(
            onDismissRequest = { runner.clearFound() },
            show = true,
            backdrop = backdrop,
            title = pluralStringResource(R.plurals.scan_found, list.size, list.size),
        ) { _ ->
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(list, key = { it.path }) { entry ->
                        Row(
                            Modifier.fillMaxWidth().clickable { if (entry.path in chosen) chosen.remove(entry.path) else chosen.add(entry.path) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                state = ToggleableState(entry.path in chosen),
                                onClick = { if (entry.path in chosen) chosen.remove(entry.path) else chosen.add(entry.path) },
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${formatBytes(entry.size)} · ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.modified))} · ${entry.path.substringBeforeLast('/').substringAfter("/emulated/0/")}",
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassDialogButton(onClick = { runner.clearFound() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
                    GlassDialogButton(
                        onClick = {
                            val sources = chosen.map { ImportSource.Remote(it) }
                            runner.clearFound()
                            if (sources.isNotEmpty()) runner.import(sources)
                        },
                        enabled = chosen.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) { Text(pluralStringResource(R.plurals.scan_import, chosen.size, chosen.size)) }
                }
            }
        }
    }
}
