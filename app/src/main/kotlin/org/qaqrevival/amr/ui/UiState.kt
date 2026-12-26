package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.qaqrevival.amr.R
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod

/** Where a version in use stands in the game files. */
enum class ModStatus(@StringRes val label: Int, @StringRes val detail: Int, val color: Color) {
    ACTIVE(R.string.status_active, R.string.mod_status_active, AmrColors.Success),
    PENDING(R.string.status_pending, R.string.mod_status_pending, AmrColors.Warning),
    BROKEN(R.string.status_broken, R.string.mod_status_broken, AmrColors.Danger),
    UNRESOLVED(R.string.status_unresolved, R.string.mod_status_unresolved, AmrColors.Warning),

    /** The current game list does not contain this version's target. */
    ABSENT(R.string.status_absent, R.string.mod_status_absent, AmrColors.Warning),
    ;

    val needsAttention: Boolean get() = this != ACTIVE
}

/** Null for a version that is not in use and could be. */
fun statusOf(mod: LibraryMod, applied: AppliedState, update: UpdateReport?): ModStatus? {
    val logical = mod.info.file.logical ?: return ModStatus.UNRESOLVED
    if (mod.absent) return ModStatus.ABSENT
    if (!mod.inUse) return null
    if (update != null && mod.id in update.absent) return ModStatus.ABSENT
    if (mod.info.changesNothing) return ModStatus.ACTIVE
    if (update?.overwritten?.any { it.equals(logical, ignoreCase = true) } == true) return ModStatus.BROKEN
    val record = applied.bundles[logical.lowercase()]
    return if (record == null || mod.layerKey !in record.layers) ModStatus.PENDING else ModStatus.ACTIVE
}

/** What one import brought in: everything picked in one go. */
class ImportBatch(val id: String, mods: List<LibraryMod>) {
    /** An operator's versions together, each operator's in the order types are listed. */
    val mods: List<LibraryMod> = mods.sortedWith(
        compareBy<LibraryMod>({ it.info.characters.firstOrNull() ?: "~" }, { ContentTypes.ALL.indexOf(it.info.tags.firstOrNull()) }, { it.info.file.logical.orEmpty() }, { it.info.parts.firstOrNull().orEmpty() }),
    )

    /** Names given to the versions, the most used first; one unless several things were picked or some were renamed. */
    val names: List<String> = mods.groupingBy { it.info.name }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    val sources: List<String> = mods.map { it.info.source }.filter { it.isNotEmpty() }.distinct()
    val importedAt: Long = mods.minOf { it.info.importedAt }
    val used: Int = mods.count { it.inUse }
}

/** [mods] by the import that brought them in, newest first. A version from before imports were recorded stands alone. */
fun importBatches(mods: List<LibraryMod>): List<ImportBatch> =
    mods.groupBy { it.info.batch.ifEmpty { it.id } }.map { ImportBatch(it.key, it.value) }.sortedByDescending { it.importedAt }

/** Versions grouped by the operators they belong to. */
fun modsByOperator(mods: List<LibraryMod>): Map<String, List<LibraryMod>> {
    val map = HashMap<String, MutableList<LibraryMod>>()
    for (mod in mods) for (id in mod.info.characters.distinct()) map.getOrPut(id) { ArrayList() } += mod
    return map
}

/** Select/deselect the visible list without losing selections made under another filter. */
fun toggleVisibleSelection(selected: Set<String>, visible: Set<String>): Set<String> =
    if (selected.containsAll(visible)) selected - visible else selected + visible
