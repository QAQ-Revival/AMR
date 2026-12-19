package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.qaqrevival.amr.R
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod

/** Where an enabled mod stands in the game files. */
enum class ModStatus(@StringRes val label: Int, @StringRes val detail: Int, val color: Color) {
    ACTIVE(R.string.status_active, R.string.mod_status_active, AmrColors.Success),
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
    val files = mod.info.files.filter { it.delta?.isEmpty() != true }.mapNotNull { it.logical?.lowercase() }
    if (files.isEmpty() && mod.info.files.any { it.logical != null }) return ModStatus.ACTIVE
    if (files.isEmpty()) return ModStatus.UNRESOLVED
    val overwritten = update?.overwritten?.map { it.lowercase() }?.toSet().orEmpty()
    var pending = false
    for (logical in files) {
        if (logical in overwritten) return ModStatus.BROKEN
        val record = applied.bundles[logical]
        if (record == null || record.layers.none { it.startsWith(mod.id + ":") }) pending = true
    }
    return if (pending) ModStatus.PENDING else ModStatus.ACTIVE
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
