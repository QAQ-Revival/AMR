package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.qaqrevival.amr.R
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.library.LibraryMod

/** Where an enabled mod stands in the game files. */
enum class ModStatus(@StringRes val label: Int, @StringRes val detail: Int, val color: Color) {
    ACTIVE(R.string.status_active, R.string.mod_status_active, AmrColors.Success),
    PENDING(R.string.status_pending, R.string.mod_status_pending, AmrColors.Warning),
    BROKEN(R.string.status_broken, R.string.mod_status_broken, AmrColors.Danger),
    UNRESOLVED(R.string.status_unresolved, R.string.mod_status_unresolved, AmrColors.Warning),
    ;

    val needsAttention: Boolean get() = this != ACTIVE
}

/** Null for a mod that is switched off and could be switched on. */
fun statusOf(mod: LibraryMod, applied: AppliedState, update: UpdateReport?): ModStatus? {
    if (mod.info.files.isNotEmpty() && mod.info.unresolved.size == mod.info.files.size) return ModStatus.UNRESOLVED
    if (!mod.enabled) return null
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

/** Mods grouped by the operators they belong to. */
fun modsByOperator(mods: List<LibraryMod>): Map<String, List<LibraryMod>> {
    val map = HashMap<String, MutableList<LibraryMod>>()
    for (mod in mods) for (id in mod.info.characters) map.getOrPut(id) { ArrayList() } += mod
    return map
}
