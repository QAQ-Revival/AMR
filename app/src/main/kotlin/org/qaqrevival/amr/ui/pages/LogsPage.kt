package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.*
import org.qaqrevival.amr.ui.*
import org.qaqrevival.amr.ui.Wide
import org.qaqrevival.amr.ui.hasRail
import org.qaqrevival.amr.ui.pageMargin
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun retentionLabel(days: Int): String = if (days == 0) stringResource(R.string.logs_off)
    else stringResource(R.string.logs_days, days)

@Composable
private fun levelName(level: String?) = stringResource(when (level) {
    "I" -> R.string.logs_info
    "W" -> R.string.logs_warning
    "E" -> R.string.logs_error
    else -> R.string.filter_all
})

@Composable
fun LogsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val settings by amr.settings.collectAsState()
    val revision by amr.logRevision.collectAsState()
    val search = remember { TextFieldState() }
    var level by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var retention by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<LogEntry?>(null) }
    val filter = LogFilter(level, search.text.toString().trim())
    val listState = rememberLazyListState()
    var limit by remember(filter) { mutableIntStateOf(100) }
    var entries by remember { mutableStateOf<List<LogEntry>?>(null) }
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(filter) { if (listState.firstVisibleItemIndex > 0) listState.scrollToItem(0) }
    LaunchedEffect(filter, revision, limit) {
        if (filter.query.isNotEmpty()) delay(160)
        val page = amr.logPage(filter, limit + 1)
        entries = page.take(limit)
        more = page.size > limit
    }
    val shown = entries.orEmpty()
    val menu = listOf(null, "I", "W", "E").map { option ->
        DropdownItem(text = levelName(option), selected = level == option, onClick = { level = option })
    } + listOf(
        DropdownItem(text = stringResource(R.string.logs_retention), summary = retentionLabel(settings.logDays), onClick = { retention = true }),
        DropdownItem(text = stringResource(R.string.logs_clear), onClick = { confirm = true }),
    )
    PageScaffold(
        title = stringResource(R.string.logs_title),
        subtitle = level?.let { levelName(it) }.orEmpty(),
        onBack = { navigator.pop() },
        extraBottom = 70.dp,
        maxWidth = Wide.Column,
        menu = menu,
        actions = {
            if (shown.isNotEmpty()) TopBarButton(MiuixIcons.Symbol.Share, stringResource(R.string.logs_export)) {
                amr.exportLogs(filter)
            }
        },
        floating = {
            GlassTextField(
                state = search,
                label = stringResource(R.string.logs_search),
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).navigationBarsPadding().imePadding().padding(horizontal = pageMargin(Wide.Column) + 16.dp, vertical = 8.dp),
                leadingIcon = { Icon(symbol(MiuixIcons.Symbol.Search), contentDescription = null, modifier = Modifier.padding(start = 14.dp, end = 8.dp).size(20.dp)) },
                trailingIcon = if (search.text.isNotEmpty()) {{
                    TopBarButton(MiuixIcons.Symbol.Close1, stringResource(R.string.action_clear)) { search.edit { replace(0, length, "") } }
                }} else null,
            )
        },
    ) { padding, modifier ->
        LazyColumn(state = listState, modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (entries != null && shown.isEmpty()) item {
                EmptyState(stringResource(if (filter == LogFilter()) R.string.logs_empty else R.string.logs_no_results), icon = MiuixIcons.Symbol.Notes)
            }
            items(shown) { entry ->
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = { selected = entry }) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(entry.title(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val description = entry.message.substringAfter('\n', "").trim().take(300)
                            if (description.isNotEmpty()) Text(description, style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(entry.timestamp(), style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Tag(levelName(entry.level), color = when (entry.level) {
                                    "E" -> AmrColors.Danger
                                    "W" -> AmrColors.Warning
                                    else -> MiuixTheme.colorScheme.primary
                                })
                                if (entry.tag.isNotBlank() && entry.tag != "AMR") Tag(entry.tag, Modifier.clickable {
                                    search.edit { replace(0, length, entry.tag) }
                                })
                            }
                        }
                        Icon(symbol(MiuixIcons.Symbol.ChevronForward), null, Modifier.padding(start = 8.dp).size(16.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
            }
            if (more) item {
                AmrButton(stringResource(R.string.logs_more), { limit += 100 }, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
        }
    }
    val detail = rememberLast(selected)
    AmrDialog(
        show = selected != null,
        title = detail?.title()?.take(64),
        onDismissRequest = { selected = null },
        dismiss = stringResource(R.string.action_ok),
        confirm = stringResource(R.string.logs_copy),
        onConfirm = { detail?.let { amr.copyText(it.detail()) } },
        maxWidth = if (hasRail()) 640.dp else DialogDefaults.MaxWidth,
    ) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            SelectionContainer { Text(detail?.detail().orEmpty(), fontFamily = FontFamily.Monospace, fontSize = 14.sp) }
        }
    }
    AmrDialog(
        show = retention,
        title = stringResource(R.string.logs_retention),
        onDismissRequest = { retention = false },
        dismiss = stringResource(R.string.action_cancel),
    ) {
        for (days in LOG_RETENTION_DAYS) {
            val active = days == settings.logDays
            Text(retentionLabel(days), color = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().clickable { amr.setLogDays(days); retention = false }.padding(14.dp))
        }
    }
    ConfirmDialog(show = confirm, title = stringResource(R.string.logs_clear_title), message = stringResource(R.string.logs_clear_message),
        confirm = stringResource(R.string.action_clear), danger = true, onDismiss = { confirm = false },
        onConfirm = { selected = null; amr.clearLogs() })
}

private fun LogEntry.title() = message.substringBefore('\n').trim().ifEmpty { tag }.take(300)
