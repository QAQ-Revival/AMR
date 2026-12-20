package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.qaqrevival.amr.R
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.engine.activeModIds
import org.qaqrevival.amr.engine.conflictingModIds
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod

/** Where an enabled mod stands in the game files. */
enum class ModStatus(@StringRes val label: Int, @StringRes val detail: Int, val color: Color) {
    ACTIVE(R.string.status_active, R.string.mod_status_active, AmrColors.Success),
    OVERRIDDEN(R.string.mod_inactive, R.string.mod_status_overridden, AmrColors.Warning),
    PENDING(R.string.status_pending, R.string.mod_status_pending, AmrColors.Warning),
    BROKEN(R.string.status_broken, R.string.mod_status_broken, AmrColors.Danger),
    UNRESOLVED(R.string.status_unresolved, R.string.mod_status_unresolved, AmrColors.Warning),

    /** Switched on, but the game in its current version has no such file to replace. */
    ABSENT(R.string.status_absent, R.string.mod_status_absent, AmrColors.Warning),
    ;

    val needsAttention: Boolean get() = this != ACTIVE
}

/** Null for a mod that is switched off and could be switched on. */
fun statusOf(mod: LibraryMod, applied: AppliedState, update: UpdateReport?): ModStatus? {
    if (mod.info.files.isNotEmpty() && mod.info.unresolved.size == mod.info.files.size) return ModStatus.UNRESOLVED
    if (!mod.enabled) return null
    if (update != null && mod.id in update.absent) return ModStatus.ABSENT
    val files = mod.info.files.filter { it.delta?.isEmpty() != true && it.logical != null }
    if (files.isEmpty() && mod.info.files.any { it.logical != null }) return ModStatus.ACTIVE
    if (files.isEmpty()) return ModStatus.UNRESOLVED
    val overwritten = update?.overwritten?.map { it.lowercase() }?.toSet().orEmpty()
    var pending = false
    var active = false
    var overridden = false
    for (file in files) {
        val logical = file.logical!!.lowercase()
        if (logical in overwritten) return ModStatus.BROKEN
        val record = applied.bundles[logical]
        if (record == null || mod.layerKey(file) !in record.layers) pending = true
        else if (mod.id in record.activeModIds()) active = true else overridden = true
    }
    return if (pending) ModStatus.PENDING else if (overridden && !active) ModStatus.OVERRIDDEN else ModStatus.ACTIVE
}

/** Only currently enabled mods that actually overlap; unrelated files and layers stay out. */
fun conflictGroups(mods: List<LibraryMod>, applied: AppliedState, files: Collection<String>? = null): Map<String, List<LibraryMod>> {
    val selected = files?.map { it.lowercase() }?.toSet()
    val enabled = mods.filter { it.enabled }.associateBy { it.id }
    return applied.bundles.mapNotNull { (key, record) ->
        if (selected != null && key !in selected) return@mapNotNull null
        val ids = record.conflictingModIds().toSet()
        val members = record.layers.map { it.substringBefore(':') }.distinct().filter { it in ids }.mapNotNull { enabled[it] }
        if (members.size > 1) record.logical to members else null
    }.toMap()
}

fun hasConflict(mod: LibraryMod, applied: AppliedState): Boolean = mod.enabled && mod.info.files.any { file ->
    file.logical?.lowercase()?.let { applied.bundles[it] }?.conflictingModIds()?.contains(mod.id) == true
}

/** A resolution starts with one proposed keeper per file; saving is the only write. */
fun initialModSelection(groups: Map<String, List<LibraryMod>>, conflictsOnly: Boolean): Map<String, Boolean> {
    val draft = groups.values.flatten().associate { it.id to it.enabled }.toMutableMap()
    if (conflictsOnly) for (group in groups.values) {
        val winner = group.lastOrNull { it.enabled }?.id
        for (mod in group) draft[mod.id] = mod.id == winner
    }
    return draft
}

fun selectModForFiles(draft: MutableMap<String, Boolean>, groups: Map<String, List<LibraryMod>>, id: String, on: Boolean) {
    if (on) for (group in groups.values) {
        val selected = group.firstOrNull { it.id == id } ?: continue
        for (other in group) {
            if (other.id == id) continue
            val parts = selected.state.parts
            val sibling = other.state.parts
            if (parts != null && sibling != null && parts.none { it in sibling }) continue
            draft[other.id] = false
        }
    }
    draft[id] = on
}

/** What one import brought in: everything picked in one go, each bundle a mod. */
class ImportBatch(val id: String, mods: List<LibraryMod>) {
    /** An operator's mods together, each operator's in the order types are listed. */
    val mods: List<LibraryMod> = mods.sortedWith(
        compareBy<LibraryMod>({ it.info.characters.firstOrNull() ?: "~" }, { ContentTypes.ALL.indexOf(it.info.tags.firstOrNull()) }, { it.info.files.firstOrNull()?.logical.orEmpty() }),
    )

    /** Names given to the mods, the most used first; one unless several things were picked or mods were renamed. */
    val names: List<String> = mods.groupingBy { it.info.name }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    val sources: List<String> = mods.map { it.info.source }.filter { it.isNotEmpty() }.distinct()
    val importedAt: Long = mods.minOf { it.info.importedAt }
    val enabled: Int = mods.count { it.enabled }
}

/** [mods] by the import that brought them in, newest first. A mod from before imports were recorded stands alone. */
fun importBatches(mods: List<LibraryMod>): List<ImportBatch> =
    mods.groupBy { it.info.batch.ifEmpty { it.id } }.map { ImportBatch(it.key, it.value) }.sortedByDescending { it.importedAt }

/** Mods grouped by the operators they belong to. */
fun modsByOperator(mods: List<LibraryMod>): Map<String, List<LibraryMod>> {
    val map = HashMap<String, MutableList<LibraryMod>>()
    for (mod in mods) for (id in mod.info.characters.distinct()) map.getOrPut(id) { ArrayList() } += mod
    return map
}

/** Select/deselect the visible list without losing selections made under another filter. */
fun toggleVisibleSelection(selected: Set<String>, visible: Set<String>): Set<String> =
    if (selected.containsAll(visible)) selected - visible else selected + visible
