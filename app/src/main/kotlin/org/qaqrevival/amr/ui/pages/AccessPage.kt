package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.privileged.ShizukuStatus
import org.qaqrevival.amr.R
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.StatusDot
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.Wide
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.cards
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AccessPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val access by amr.access.collectAsState()
    val settings by amr.settings.collectAsState()
    var shizuku by remember { mutableStateOf(ShizukuStatus(false, false, false, 0)) }
    var rootLikely by remember { mutableStateOf(false) }
    LaunchedEffect(amr) { rootLikely = withContext(Dispatchers.IO) { amr.rootLikely } }
    // Shizuku is started and granted in another app; keep its state fresh while this page shows.
    LaunchedEffect(Unit) {
        while (true) {
            shizuku = withContext(Dispatchers.IO) { amr.shizukuStatus() }
            delay(1000)
        }
    }
    val connecting = access is AccessState.Connecting

    PageScaffold(title = stringResource(R.string.access_page_title), maxWidth = Wide.Column, onBack = { navigator.pop() }) { padding, modifier ->
        val columns = cardColumns(max = 2)
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("state") {
                Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
                    Row(Modifier.padding(AmrDimens.Card), verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(
                            when (access) {
                                is AccessState.Ready -> AmrColors.Success
                                is AccessState.Unavailable -> AmrColors.Danger
                                else -> AmrColors.Warning
                            },
                            size = 10.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.access_current), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Text(
                                when (val state = access) {
                                    is AccessState.Ready -> stringResource(R.string.access_connected, state.mode.label, state.identity)
                                    is AccessState.Connecting -> stringResource(R.string.access_connecting, state.mode.label)
                                    is AccessState.NeedsPermission -> stringResource(R.string.access_waiting_permission, state.mode.label)
                                    is AccessState.Unavailable -> stringResource(R.string.access_unavailable, state.mode.label, state.reason)
                                    AccessState.Idle -> stringResource(R.string.access_idle)
                                },
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
            cards(listOf(AccessMode.ROOT, AccessMode.SHIZUKU), columns, key = { it }) { mode ->
                if (mode == AccessMode.ROOT) MethodCard(
                    name = "Root",
                    hint = stringResource(if (rootLikely) R.string.access_root_found else R.string.access_root_not_found),
                    chosen = settings.accessMode == AccessMode.ROOT,
                    active = (access as? AccessState.Ready)?.mode == AccessMode.ROOT,
                    action = stringResource(R.string.access_use_root),
                    enabled = !connecting,
                    onUse = { amr.connect(AccessMode.ROOT) },
                )
                else MethodCard(
                    name = "Shizuku",
                    hint = when {
                        !shizuku.installed -> stringResource(R.string.access_shizuku_missing_hint)
                        !shizuku.running -> stringResource(R.string.access_shizuku_stopped_hint)
                        !shizuku.granted -> stringResource(R.string.access_shizuku_ungranted_hint, shizuku.version)
                        else -> stringResource(R.string.access_shizuku_ready_hint, shizuku.version)
                    },
                    chosen = settings.accessMode == AccessMode.SHIZUKU,
                    active = (access as? AccessState.Ready)?.mode == AccessMode.SHIZUKU,
                    action = stringResource(if (shizuku.granted) R.string.access_use_shizuku else R.string.access_grant_shizuku),
                    enabled = shizuku.running && !connecting,
                    onUse = { amr.connect(AccessMode.SHIZUKU) },
                )
            }
            item("auto") {
                Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
                    SwitchPreference(
                        checked = settings.accessMode == null,
                        onCheckedChange = { auto ->
                            val current = (access as? AccessState.Ready)?.mode ?: if (rootLikely) AccessMode.ROOT else AccessMode.SHIZUKU
                            amr.setAccessMode(if (auto) null else current)
                        },
                        title = stringResource(R.string.access_auto),
                        summary = stringResource(R.string.access_auto_summary),
                        enabled = !connecting,
                    )
                }
            }
            item("note") { Footnote(stringResource(R.string.access_note)) }
        }
    }
}

@Composable
private fun MethodCard(name: String, hint: String, chosen: Boolean, active: Boolean, action: String, enabled: Boolean, onUse: () -> Unit) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Column(Modifier.padding(AmrDimens.Card)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (active) Tag(stringResource(R.string.access_in_use), color = AmrColors.Success)
            }
            Spacer(Modifier.height(4.dp))
            Text(hint, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            // The way in use needs no button; the other offers its switch beside the text.
            if (!active) {
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.End) {
                    InlineAction(action, onUse, enabled = enabled, tone = if (chosen) ActionTone.Primary else ActionTone.Neutral)
                }
            }
        }
    }
}
