package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLocale
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.library.ModWarning
import org.qaqrevival.amr.privileged.AccessState

@StringRes
fun professionLabel(key: String): Int = when (key) {
    "PIONEER" -> R.string.profession_vanguard
    "WARRIOR" -> R.string.profession_guard
    "TANK" -> R.string.profession_defender
    "SNIPER" -> R.string.profession_sniper
    "CASTER" -> R.string.profession_caster
    "MEDIC" -> R.string.profession_medic
    "SUPPORT" -> R.string.profession_supporter
    "SPECIAL" -> R.string.profession_specialist
    else -> R.string.profession_unknown
}

/** The game data is Chinese; other languages show the English appellation when there is one. */
@Composable
@ReadOnlyComposable
private fun chinese(): Boolean = LocalLocale.current.language == "zh"

@Composable
@ReadOnlyComposable
fun operatorName(op: Operator): String = if (chinese()) op.name else op.en.ifEmpty { op.name }

@Composable
@ReadOnlyComposable
fun operatorSecondaryName(op: Operator): String = if (chinese()) op.en else op.name

@Composable
@ReadOnlyComposable
fun listSeparator(): String = stringResource(R.string.list_join)

@Composable
@ReadOnlyComposable
fun warningText(warning: ModWarning): String = when (warning.code) {
    ModWarning.PLATFORM -> stringResource(R.string.warning_platform, warning.file, warning.detail)
    ModWarning.UNRESOLVED -> stringResource(R.string.warning_unresolved, warning.file)
    ModWarning.SAME_AS_GAME -> stringResource(R.string.warning_same_as_game, warning.file)
    ModWarning.NO_CHANGE -> stringResource(R.string.warning_no_change, warning.file)
    ModWarning.FILE_MISMATCH -> stringResource(R.string.warning_file_mismatch, warning.file)
    else -> warning.file
}

@Composable
@ReadOnlyComposable
fun accessLabel(state: AccessState): String = when (state) {
    AccessState.Idle -> stringResource(R.string.access_idle)
    is AccessState.Connecting -> stringResource(R.string.access_connecting, state.mode.label)
    is AccessState.Ready -> stringResource(R.string.access_ready, state.mode.label, state.identity)
    is AccessState.NeedsPermission -> stringResource(R.string.access_waiting_permission, state.mode.label)
    is AccessState.Unavailable -> stringResource(R.string.access_unavailable, state.mode.label, state.reason)
}

/** Short name of the selected client, e.g. "官服". */
@Composable
@ReadOnlyComposable
fun serverName(game: GameStatus): String = game.server?.let { stringResource(it.shortLabel) } ?: stringResource(R.string.game_name)
