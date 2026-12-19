package org.qaqrevival.amr.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.InputDialog
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.LocalRootBackdrop
import org.qaqrevival.amr.ui.rememberLast
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

/**
 * What any page can cause through the controller: the running operation, its outcome, the
 * password prompt and the list a scan found.
 *
 * @param bottomBar height of the bar the page in front keeps at the bottom.
 */
@Composable
fun GlobalOverlays(bottomBar: Dp) {
    val amr = LocalAmr.current
    val progress by amr.progress.collectAsState()
    val password by amr.password.collectAsState()
    val found by amr.found.collectAsState()
    var notice by remember { mutableStateOf<OperationResult?>(null) }
    var failure by remember { mutableStateOf<OperationResult?>(null) }

    LaunchedEffect(amr) {
        amr.results.collect { result ->
            if (result.success) notice = result else failure = result
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.navigationBarsPadding().padding(bottom = bottomBar + 8.dp).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val shownNotice = rememberLast(notice)
            AnimatedVisibility(
                visible = notice != null && progress == null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
            ) {
                if (shownNotice != null) NoticePill(shownNotice) { notice = null }
            }
            val shownProgress = rememberLast(progress)
            AnimatedVisibility(
                visible = progress != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
            ) {
                if (shownProgress != null) ProgressPill(shownProgress)
            }
        }
    }

    val shownFailure = rememberLast(failure)
    GlassDialog(
        onDismissRequest = { failure = null },
        show = failure != null,
        backdrop = LocalRootBackdrop.current,
        title = shownFailure?.title,
        summary = shownFailure?.message,
    ) {
        Column {
            val details = shownFailure?.details.orEmpty()
            if (details.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(details.take(80)) { line ->
                        Text(line, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            GlassDialogButton(onClick = { failure = null }, modifier = Modifier.fillMaxWidth(), role = GlassDialogButtonRole.Primary) {
                Text(stringResource(R.string.action_got_it))
            }
        }
    }

    val shownPassword = rememberLast(password)
    InputDialog(
        show = password != null,
        title = stringResource(if (shownPassword?.wrong == true) R.string.password_wrong else R.string.password_needed),
        summary = shownPassword?.let { stringResource(R.string.password_summary, it.archive) },
        label = stringResource(R.string.password_label),
        onDismiss = { amr.answerPassword(null) },
        onConfirm = { amr.answerPassword(it) },
    )

    val shownFound = rememberLast(found?.takeIf { it.isNotEmpty() })
    FoundSheet(
        show = !found.isNullOrEmpty(),
        entries = shownFound.orEmpty(),
        onDismiss = { amr.dismissFound() },
        onImport = { amr.importFound(it) },
    )

    val chrome = LocalMainChrome.current
    ImportSheet(
        show = chrome.importChooser,
        onDismiss = { chrome.importChooser = false },
        onPick = { folder ->
            chrome.importChooser = false
            amr.pickImport(folder)
        },
    )
}

/** Asks whether to import files and archives or a whole folder. */
@Composable
private fun ImportSheet(show: Boolean, onDismiss: () -> Unit, onPick: (folder: Boolean) -> Unit) {
    GlassBottomSheet(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = LocalRootBackdrop.current,
        title = stringResource(R.string.action_import_mod),
    ) { _ ->
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ImportChoice(MiuixIcons.Symbol.Import, stringResource(R.string.import_pick_files), stringResource(R.string.import_pick_files_hint)) { onPick(false) }
            ImportChoice(MiuixIcons.Symbol.Folder, stringResource(R.string.import_pick_folder), stringResource(R.string.import_pick_folder_hint)) { onPick(true) }
        }
    }
}

@Composable
private fun ImportChoice(icon: VariableSymbol, title: String, summary: String, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = scheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            Text(summary, style = MiuixTheme.textStyles.footnote1, color = scheme.onSurfaceVariantSummary)
        }
        Spacer(Modifier.width(8.dp))
        Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSurfaceVariantActions)
    }
}

@Composable
private fun Pill(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier
            .widthIn(max = 420.dp)
            .shadow(14.dp, shape, ambientColor = scheme.windowDimming, spotColor = scheme.windowDimming)
            .clip(shape)
            .background(scheme.surfaceContainer)
            .border(0.5.dp, scheme.dividerLine, shape),
    ) { content() }
}

@Composable
private fun ProgressPill(progress: OperationProgress) {
    Pill(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(progress = if (progress.total > 0) progress.fraction else null, size = 24.dp, strokeWidth = 3.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(progress.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    progress.step.ifEmpty { stringResource(R.string.progress_working) },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progress.total > 0) {
                Spacer(Modifier.width(12.dp))
                Text("${progress.done}/${progress.total}", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun NoticePill(result: OperationResult, onDismiss: () -> Unit) {
    Pill(Modifier.clickable(onClick = onDismiss)) {
        Row(Modifier.padding(start = 12.dp, end = 18.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(AmrColors.Success), contentAlignment = Alignment.Center) {
                Icon(symbol(MiuixIcons.Symbol.Ok), contentDescription = null, modifier = Modifier.size(14.dp), tint = androidx.compose.ui.graphics.Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.item_detail, result.title, result.message),
                style = MiuixTheme.textStyles.body2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Archives and bundles a scan found, to pick from. */
@Composable
private fun FoundSheet(show: Boolean, entries: List<RemoteEntry>, onDismiss: () -> Unit, onImport: (List<String>) -> Unit) {
    val chosen = remember(entries) { entries.map { it.path }.toMutableStateList() }
    GlassBottomSheet(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = LocalRootBackdrop.current,
        title = pluralStringResource(R.plurals.scan_found, entries.size, entries.size),
    ) { _ ->
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(entries, key = { it.path }) { entry ->
                    val ticked = entry.path in chosen
                    val toggle = { if (ticked) chosen.remove(entry.path) else chosen.add(entry.path); Unit }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = toggle).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(state = ToggleableState(ticked), onClick = toggle)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, style = MiuixTheme.textStyles.body1, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(
                                listOf(
                                    formatBytes(entry.size),
                                    remember(entry.modified) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.modified)) },
                                    entry.path.substringBeforeLast('/').substringAfter("/emulated/").substringAfter('/'),
                                ).joinToString(" · "),
                                style = MiuixTheme.textStyles.footnote1,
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
                GlassDialogButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
                GlassDialogButton(
                    onClick = { onImport(chosen.toList()) },
                    enabled = chosen.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) { Text(pluralStringResource(R.plurals.scan_import, chosen.size, chosen.size)) }
            }
        }
    }
}
