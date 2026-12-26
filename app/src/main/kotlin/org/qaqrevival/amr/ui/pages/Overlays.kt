package org.qaqrevival.amr.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.ui.AmrDialog
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.PreviewLines
import org.qaqrevival.amr.ui.modLine
import org.qaqrevival.amr.ui.rememberLast
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.work.ImportRequest
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import org.qaqrevival.amr.work.PasswordRequest
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SnackbarDefaults
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

/**
 * What any page can cause through the controller: the running operation, its outcome, the
 * password prompt and the list a scan found.
 *
 * @param bottomBar what the bar the page in front keeps at the bottom takes up, from the edge of
 *   the screen; null when the page has none and only the system's bar is to be cleared.
 */
@Composable
fun GlobalOverlays(bottomBar: Dp?) {
    val amr = LocalAmr.current
    val progress by amr.progress.collectAsState()
    val password by amr.password.collectAsState()
    val found by amr.found.collectAsState()
    val importRequest by amr.importRequest.collectAsState()
    val held by amr.held.collectAsState()
    val redundant by amr.redundant.collectAsState()
    val absent by amr.absent.collectAsState()
    val usable by amr.usable.collectAsState()
    val pending = held != null || usable != null || redundant.isNotEmpty() || absent.isNotEmpty()
    val chrome = LocalMainChrome.current
    // Long work shows in a dialog that can be put away; the rest in a pill at the bottom.
    val detailed = progress?.detailed == true
    // A failure is reported in a dialog. What went well is a snackbar, with the way to the details
    // when something was skipped along the way.
    var failure by remember { mutableStateOf<OperationResult?>(null) }
    val snackbars = remember { SnackbarHostState() }
    val joiner = stringResource(R.string.item_detail, "", "")
    val detailsLabel = stringResource(R.string.action_details)

    LaunchedEffect(amr, joiner, detailsLabel) {
        amr.results.collect { result ->
            if (!result.success) {
                failure = result
            } else {
                launch {
                    val detailed = result.details.isNotEmpty()
                    val answer = snackbars.showSnackbar(
                        message = result.title + joiner + result.message,
                        actionLabel = detailsLabel.takeIf { detailed },
                        duration = if (detailed) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (answer == SnackbarResult.ActionPerformed) failure = result
                }
            }
        }
    }
    // What an operation leaves to ask is asked at once only when the user watched it end. In the
    // background, or with its dialog put away, the question waits behind the dot on the home page.
    var running by remember { mutableStateOf(false) }
    var watched by remember { mutableStateOf(false) }
    LaunchedEffect(progress == null) {
        if (progress != null) {
            running = true
        } else {
            if (running) watched = amr.visible && !chrome.progressHidden
            running = false
            chrome.progressHidden = false
        }
    }
    LaunchedEffect(watched, pending) {
        if (watched) {
            // The question about an import arrives a moment after its progress ends.
            if (!pending) delay(1500)
            if (pending) chrome.asking = true
            watched = false
        }
    }
    LaunchedEffect(pending) {
        if (!pending) chrome.asking = false
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            // Clear of the bar below, by what it really takes up, with air between.
            (if (bottomBar != null) Modifier.padding(bottom = bottomBar + 4.dp) else Modifier.navigationBarsPadding()).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shownProgress = rememberLast(progress?.takeIf { !it.detailed })
            AnimatedVisibility(
                visible = progress != null && !detailed && !chrome.progressHidden,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
            ) {
                if (shownProgress != null) ProgressSnackbar(shownProgress) { chrome.progressHidden = true }
            }
            SnackbarHost(snackbars, Modifier.fillMaxWidth())
        }
    }

    // The dialog shows the first few lines; all of them open in a sheet.
    val shownFailure = rememberLast(failure)
    val details = shownFailure?.details.orEmpty()
    var allDetails by remember { mutableStateOf(false) }
    AmrDialog(
        show = failure != null && !allDetails,
        title = shownFailure?.title,
        summary = shownFailure?.message,
        onDismissRequest = { failure = null },
        dismiss = stringResource(R.string.action_details).takeIf { details.isNotEmpty() },
        onDismissAction = { allDetails = true },
        confirm = stringResource(R.string.action_got_it),
        onConfirm = { failure = null },
    ) {
        PreviewLines(details, max = PREVIEW_LINES)
    }
    AmrSheet(
        show = failure != null && allDetails,
        title = shownFailure?.title.orEmpty(),
        onDismissRequest = {
            allDetails = false
            failure = null
        },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(details) { line ->
                Text(
                    line,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }
    }

    ArchivePasswords(password != null, rememberLast(password), amr::answerPasswords)

    val shownFound = rememberLast(found?.takeIf { it.isNotEmpty() })
    FoundSheet(
        show = !found.isNullOrEmpty(),
        entries = shownFound.orEmpty(),
        onDismiss = { amr.dismissFound() },
        onImport = { amr.importFound(it) },
    )

    ImportNameDialog(
        show = importRequest != null,
        request = rememberLast(importRequest),
        onDismiss = { amr.cancelImport() },
        onConfirm = { amr.confirmImport(it) },
    )

    held?.takeIf { it.comparisons.isNotEmpty() }?.let { question ->
        androidx.compose.runtime.key(question.sessionId) {
            ImportComparison(question, show = !chrome.progressHidden, onHide = { chrome.progressHidden = true })
        }
    }
    ProgressDialog(
        show = detailed && !chrome.progressHidden && held == null,
        progress = rememberLast(progress?.takeIf { it.detailed }),
        onHide = { chrome.progressHidden = true },
    )

    // One question at a time: not over the report of what went wrong, nor over anything else that
    // waits for an answer. And never while files are being written: an answer deletes, imports or
    // uses versions, and what it is asked about (which of them change nothing, which have no file
    // in the game) is only settled once that is done.
    val asking = chrome.asking && failure == null && progress == null &&
        password == null && importRequest == null && found.isNullOrEmpty()
    val shownHeld = rememberLast(held)
    QuestionDialog(
        show = asking && held != null && shownHeld?.comparisons?.isEmpty() == true,
        title = stringResource(R.string.held_title),
        summary = shownHeld?.let { pluralStringResource(R.plurals.held_summary, it.files.size, it.files.size) }.orEmpty(),
        lines = shownHeld?.files.orEmpty(),
        // Leaving them out is the usual answer, so that is the button that stands out.
        other = stringResource(R.string.held_yes),
        main = stringResource(R.string.held_no),
        onDismiss = { chrome.asking = false },
        onOther = { amr.answerHeld(true) },
        onMain = { amr.answerHeld(false) },
    )
    val shownImport = rememberLast(usable)
    val offered = shownImport?.ids.orEmpty()
    val actions = org.qaqrevival.amr.ui.LocalStoryActions.current
    val library by amr.mods.collectAsState()
    QuestionDialog(
        show = asking && held == null && usable != null,
        title = stringResource(R.string.usable_title),
        summary = if (shownImport != null && shownImport.absent > 0)
            stringResource(R.string.usable_partial, shownImport.imported, shownImport.absent, offered.size)
        else pluralStringResource(R.plurals.usable_summary, offered.size, offered.size),
        lines = remember(offered, library) { offered.toSet().let { ids -> library.filter { it.id in ids } } }.take(PREVIEW_LINES + 1).map { modLine(it.info) },
        count = offered.size,
        other = stringResource(R.string.usable_no),
        main = stringResource(R.string.usable_yes),
        // Not now is an answer too: each can still be used from its part's page.
        onDismiss = { amr.answerUsable(false) },
        onOther = { amr.answerUsable(false) },
        onMain = {
            val ids = usable?.ids.orEmpty()
            amr.answerUsable(false)
            if (ids.isNotEmpty()) actions.choose(ids)
        },
    )
    val shownRedundant = rememberLast(redundant.takeIf { it.isNotEmpty() }).orEmpty()
    QuestionDialog(
        show = asking && held == null && usable == null && redundant.isNotEmpty(),
        title = stringResource(R.string.redundant_title),
        summary = pluralStringResource(R.plurals.redundant_summary, shownRedundant.size, shownRedundant.size),
        lines = shownRedundant.take(PREVIEW_LINES + 1).map { modLine(it.info) },
        count = shownRedundant.size,
        other = stringResource(R.string.action_keep),
        main = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { chrome.asking = false },
        onOther = { amr.keep(redundant.map { it.id }) },
        onMain = { amr.delete(redundant.map { it.id }) },
    )
    val shownAbsent = rememberLast(absent.takeIf { it.isNotEmpty() }).orEmpty()
    QuestionDialog(
        show = asking && held == null && usable == null && redundant.isEmpty() && absent.isNotEmpty(),
        title = stringResource(R.string.absent_title),
        summary = pluralStringResource(R.plurals.absent_summary, shownAbsent.size, shownAbsent.size),
        lines = shownAbsent.take(PREVIEW_LINES + 1).map { modLine(it.info) },
        count = shownAbsent.size,
        other = stringResource(R.string.action_keep),
        main = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { chrome.asking = false },
        onOther = { amr.keep(absent.map { it.id }) },
        onMain = { amr.delete(absent.map { it.id }) },
    )

    ImportSheet(
        show = chrome.importChooser,
        onDismiss = { chrome.importChooser = false },
        onPick = { folder ->
            chrome.importChooser = false
            amr.pickImport(folder)
        },
    )
}

/**
 * Something an operation left for the user to decide, with the files or versions it is about.
 * Putting the dialog away decides nothing: the question stays, behind the dot on the home page.
 */
@Composable
private fun QuestionDialog(
    show: Boolean,
    title: String,
    summary: String,
    lines: List<String>,
    count: Int = lines.size,
    other: String,
    main: String,
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onOther: () -> Unit,
    onMain: () -> Unit,
) {
    AmrDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
        dismiss = other,
        onDismissAction = onOther,
        confirm = main,
        danger = danger,
        onConfirm = onMain,
    ) {
        PreviewLines(lines, max = PREVIEW_LINES, count = count)
    }
}

/** How many lines of a list a dialog shows before it says how many more there are. */
private const val PREVIEW_LINES = 4

/**
 * Long work in a dialog of its own. Putting it away leaves the work running, with its progress
 * in the notification and in a ring at the top of the home page that brings the dialog back.
 */
@Composable
internal fun ProgressDialog(show: Boolean, progress: OperationProgress?, onHide: () -> Unit, checking: Boolean = false) {
    val amr = LocalAmr.current
    val canStop = progress?.title == stringResource(R.string.quality_all)
    AmrDialog(
        show = show,
        title = progress?.title,
        onDismissRequest = onHide,
        dismiss = stringResource(R.string.action_hide_progress),
        confirm = if (canStop) stringResource(R.string.quality_stop) else null,
        onConfirm = { amr.stopArtwork() },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val known = progress != null && progress.total > 0
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = if (known) progress.fraction else null, size = 84.dp, strokeWidth = 7.dp)
                if (known) Text("${progress.percent}%", style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                progress?.step?.ifEmpty { null } ?: stringResource(R.string.progress_working),
                style = MiuixTheme.textStyles.body2,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (known) {
                Text("${progress.done} / ${progress.total}", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(if (checking) R.string.check_read_only else R.string.progress_hide_hint),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ArchivePasswords(show: Boolean, request: PasswordRequest?, answer: (Map<Int, String>) -> Unit) {
    val archives = request?.archives.orEmpty()
    // Off-screen rows can leave composition. Keep only this prompt's edits in memory.
    val fields = remember(request, show) { archives.associate { it.id to TextFieldState() } }
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    AmrDialog(
        show = show,
        title = stringResource(R.string.password_needed),
        summary = buildList {
            if (request != null && request.imported > 0) add(stringResource(R.string.password_completed, request.imported))
            add(stringResource(R.string.password_batch_summary, archives.size))
        }.joinToString(" "),
        onDismissRequest = { answer(emptyMap()) },
        dismiss = stringResource(R.string.password_skip),
        confirm = stringResource(R.string.action_import),
        confirmEnabled = fields.values.any { it.text.isNotEmpty() },
        onConfirm = {
            answer(fields.mapValues { it.value.text.toString() }.filterValues { it.isNotEmpty() })
        },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = height * 0.46f),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(archives, key = { _, archive -> archive.id }) { i, archive ->
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "${i + 1}. ${archive.name}",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    GlassTextField(
                        state = fields.getValue(archive.id),
                        modifier = Modifier.fillMaxWidth(),
                        label = stringResource(R.string.password_label),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        outputTransformation = { for (index in 0 until length) replace(index, index + 1, "•") },
                    )
                    if (archive.wrong) Text(
                        stringResource(R.string.password_wrong),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportNameDialog(show: Boolean, request: ImportRequest?, onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit) {
    val states = remember(request) { request?.names.orEmpty().map { TextFieldState(it) } }
    val confirm = { onConfirm(states.map { it.text.toString() }) }
    AmrDialog(
        show = show && states.size <= 1,
        title = stringResource(R.string.import_name_title),
        summary = stringResource(R.string.import_name_summary),
        onDismissRequest = onDismiss,
        dismiss = stringResource(R.string.action_cancel),
        confirm = stringResource(R.string.action_import),
        onConfirm = confirm,
    ) {
        states.firstOrNull()?.let { state ->
            GlassTextField(state = state, label = stringResource(R.string.mod_name), lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
        }
    }
    AmrSheet(
        show = show && states.size > 1,
        title = stringResource(R.string.import_name_title),
        onDismissRequest = onDismiss,
        confirm = stringResource(R.string.action_import),
        onConfirm = confirm,
    ) {
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    stringResource(R.string.import_name_summary),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            itemsIndexed(states) { i, state ->
                // The sources are told apart by what was picked, above each field.
                Column {
                    Text(
                        request?.sources?.getOrNull(i).orEmpty(),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                    )
                    GlassTextField(state = state, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Asks whether to import files and archives or a whole folder. */
@Composable
private fun ImportSheet(show: Boolean, onDismiss: () -> Unit, onPick: (folder: Boolean) -> Unit) {
    AmrSheet(show = show, title = stringResource(R.string.action_import_mod), onDismissRequest = onDismiss) {
        ImportChoice(MiuixIcons.Symbol.Document, stringResource(R.string.import_pick_files), stringResource(R.string.import_pick_files_hint)) { onPick(false) }
        ImportChoice(MiuixIcons.Symbol.Folder, stringResource(R.string.import_pick_folder), stringResource(R.string.import_pick_folder_hint)) { onPick(true) }
    }
}

@Composable
private fun ImportChoice(icon: VariableSymbol, title: String, summary: String, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = scheme.onSurface)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            Text(summary, style = MiuixTheme.textStyles.footnote1, color = scheme.onSurfaceVariantSummary)
        }
        Spacer(Modifier.width(8.dp))
        Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSurfaceVariantActions)
    }
}

/** The running operation, in the place and the look of a snackbar: it sits among them. */
@Composable
private fun ProgressSnackbar(progress: OperationProgress, onHide: () -> Unit) {
    var drag by remember { mutableStateOf(Offset.Zero) }
    val hide = stringResource(R.string.action_hide_progress)
    val colors = SnackbarDefaults.snackbarColors()
    val shape = RoundedCornerShape(SnackbarDefaults.CornerRadius)
    Row(
        Modifier.padding(SnackbarDefaults.OuterPadding).widthIn(max = 520.dp).fillMaxWidth()
            .semantics { dismiss(hide) { onHide(); true } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragCancel = { drag = Offset.Zero },
                    onDragEnd = {
                        if (abs(drag.x) > size.width * .22f || drag.y > size.height * .5f) onHide()
                        drag = Offset.Zero
                    },
                ) { change, delta ->
                    change.consume()
                    val next = drag + delta
                    drag = Offset(next.x, next.y.coerceAtLeast(0f))
                }
            }
            .graphicsLayer {
                translationX = drag.x
                translationY = drag.y
                alpha = (1f - maxOf(abs(drag.x) / size.width, drag.y / size.height)).coerceIn(.3f, 1f)
            }
            .shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.1f), spotColor = Color.Black.copy(alpha = 0.1f))
            .clip(shape)
            .background(colors.containerColor)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(progress = if (progress.total > 0) progress.fraction else null, size = 24.dp, strokeWidth = 3.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(progress.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = colors.contentColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                progress.step.ifEmpty { stringResource(R.string.progress_working) },
                style = MiuixTheme.textStyles.footnote1,
                color = colors.contentColor.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        if (progress.total > 0) {
            Spacer(Modifier.width(12.dp))
            Text("${progress.done}/${progress.total}", style = MiuixTheme.textStyles.footnote1, color = colors.contentColor.copy(alpha = 0.7f))
        }
    }
}

/** Archives and bundles a scan found, to pick from. */
@Composable
private fun FoundSheet(show: Boolean, entries: List<RemoteEntry>, onDismiss: () -> Unit, onImport: (List<String>) -> Unit) {
    val chosen = remember(entries) { entries.map { it.path }.toMutableStateList() }
    AmrSheet(
        show = show,
        title = pluralStringResource(R.plurals.scan_found, entries.size, entries.size),
        onDismissRequest = onDismiss,
        confirm = pluralStringResource(R.plurals.scan_import, chosen.size, chosen.size),
        confirmEnabled = chosen.isNotEmpty(),
        onConfirm = { onImport(chosen.toList()) },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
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
    }
}
