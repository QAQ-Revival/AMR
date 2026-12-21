package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLocale
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModWarning
import org.qaqrevival.amr.privileged.AccessState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BookCourseSchedule
import top.yukonga.miuix.kmp.icon.symbol.CoolFeatures
import top.yukonga.miuix.kmp.icon.symbol.Face
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.IdCard
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Mic
import top.yukonga.miuix.kmp.icon.symbol.MotionPhoto
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Panorama
import top.yukonga.miuix.kmp.icon.symbol.Portrait
import top.yukonga.miuix.kmp.icon.symbol.Smile
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.icon.symbol.VolumeUp
import top.yukonga.miuix.kmp.icon.symbol.Widget
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import java.text.DateFormat
import java.util.Date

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
    ModWarning.PC_TEXTURES -> stringResource(R.string.warning_pc_textures, warning.file)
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

// ---- mods ----------------------------------------------------------------------------------------

fun typeIcon(type: String?): VariableSymbol = when (type) {
    ContentTypes.ORIGINAL -> MiuixIcons.Symbol.Portrait
    ContentTypes.SKIN -> MiuixIcons.Symbol.Theme
    ContentTypes.DYNAMIC -> MiuixIcons.Symbol.MotionPhoto
    ContentTypes.VOICE -> MiuixIcons.Symbol.Mic
    ContentTypes.CHIBI, ContentTypes.ENEMY -> MiuixIcons.Symbol.Smile
    ContentTypes.STORY -> MiuixIcons.Symbol.BookCourseSchedule
    ContentTypes.CG -> MiuixIcons.Symbol.Image
    ContentTypes.MUSIC -> MiuixIcons.Symbol.Music1
    ContentTypes.SOUND -> MiuixIcons.Symbol.VolumeUp
    ContentTypes.HOME -> MiuixIcons.Symbol.Panorama
    ContentTypes.NAMECARD -> MiuixIcons.Symbol.IdCard
    ContentTypes.AVATAR -> MiuixIcons.Symbol.Face
    ContentTypes.EFFECT -> MiuixIcons.Symbol.CoolFeatures
    ContentTypes.UI -> MiuixIcons.Symbol.Widget
    else -> MiuixIcons.Symbol.File
}

@StringRes
fun voiceLabel(folder: String): Int = when (folder) {
    "voice" -> R.string.voice_jp
    "voice_cn" -> R.string.voice_cn
    "voice_en" -> R.string.voice_en
    "voice_kr" -> R.string.voice_kr
    else -> R.string.voice_custom
}

/** Amiya's forms share one operator entry, so their resource tabs need a form name. */
@StringRes
fun amiyaFormLabel(id: String?): Int? = when (id?.lowercase()) {
    "char_002_amiya" -> R.string.viewer_amiya_caster
    "char_1001_amiya2" -> R.string.profession_guard
    "char_1037_amiya3" -> R.string.profession_medic
    else -> null
}

/** Who or what a mod is for: its operators, or else the name of its bundle. */
@Composable
fun modSubject(info: ModInfo): String {
    val amr = LocalAmr.current
    val logical = info.files.singleOrNull()?.logical
    if (logical != null && ContentTypes.classify(logical) == ContentTypes.CG) {
        val name = resourceName(logical, info.files.single().delta)
        val title = amr.resources.storyIds(info).singleOrNull()?.let { amr.resources.titles[it] }
        return if (title != null && !name.contains(title)) "$title · $name" else name
    }
    if (logical != null && ContentTypes.classify(logical) == ContentTypes.STORY) return resourceName(logical)
    val names = info.characters.take(2).mapNotNull { amr.operator(it) }.map { operatorName(it) }
    if (names.isNotEmpty()) return names.joinToString(listSeparator()) + if (info.characters.size > names.size) "…" else ""
    val file = info.files.singleOrNull() ?: return info.name
    return resourceName(file.logical ?: file.origin).ifEmpty { info.name }
}

/** What sets a mod apart from others of its type: the outfit of an animated artwork, the language of a voice bundle. */
@Composable
fun modVariant(info: ModInfo): String {
    val amr = LocalAmr.current
    val file = info.files.singleOrNull() ?: return ""
    ContentTypes.voiceFolder(file.logical)?.let { folder ->
        // An outfit's own voice set is named after the outfit; the default one is just its language.
        val outfit = amr.skin(resourceStem(file.logical.orEmpty()))?.takeUnless { it.isDefault }?.name?.takeIf(String::isNotEmpty)
        return listOfNotNull(outfit, stringResource(voiceLabel(folder))).joinToString(" ")
    }
    return info.skins.mapNotNull { amr.skin(it)?.name?.takeIf(String::isNotEmpty) }.joinToString(listSeparator())
}

/** "Outfits · Coral Coast": a mod's types and what sets it apart. */
@Composable
fun modKind(info: ModInfo): String {
    val types = info.tags.take(3).map {
        if (it == ContentTypes.HOME && info.files.singleOrNull()?.logical?.startsWith("arts/ui/hometheme/") == true) {
            stringResource(R.string.resource_theme)
        } else stringResource(ContentTypes.label(it))
    }.joinToString(listSeparator())
    return listOf(types, modVariant(info)).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** The name an import goes by: the one its mods were given, or the most used of several. */
@Composable
fun batchTitle(batch: ImportBatch): String = when (batch.names.size) {
    1 -> batch.names.first()
    else -> stringResource(R.string.import_names_more, batch.names.first(), batch.names.size - 1)
}

@Composable
fun dateTime(millis: Long): String = remember(millis) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis)) }
