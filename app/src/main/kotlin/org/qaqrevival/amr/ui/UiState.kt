package org.qaqrevival.amr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.library.LibraryMod

/** What the game currently has from this app; reloaded after every operation. */
@Composable
fun rememberAppliedState(): State<AppliedState> {
    val graph = AmrApplication.graph
    val progress by graph.operations.progress.collectAsState()
    val status by graph.games.status.collectAsState()
    val idle = progress == null
    return produceState(AppliedState(), idle, status.server) {
        if (idle) {
            value = withContext(Dispatchers.IO) { graph.engine.appliedState(graph.games.selectedServer()) }
        }
    }
}

fun statusOf(mod: LibraryMod, applied: AppliedState, update: UpdateReport?): ModStatus? {
    if (mod.info.files.isNotEmpty() && mod.info.unresolved.size == mod.info.files.size) return ModStatus.UNRESOLVED
    if (!mod.enabled) return null
    val files = mod.info.files.filter { it.delta?.isEmpty() != true }.mapNotNull { it.logical?.lowercase() }
    if (files.isEmpty() && mod.info.files.any { it.logical != null }) return ModStatus.ACTIVE
    if (files.isEmpty()) return ModStatus.UNRESOLVED
    val overwritten = update?.overwritten?.map { it.lowercase() }?.toSet().orEmpty()
    var pending = false
    for (logical in files) {
        val record = applied.bundles[logical]
        if (logical in overwritten) return ModStatus.BROKEN
        if (record == null || record.layers.none { it.startsWith(mod.id + ":") }) pending = true
    }
    return if (pending) ModStatus.PENDING else ModStatus.ACTIVE
}

@Composable
fun LaunchedOnce(block: suspend () -> Unit) {
    LaunchedEffect(Unit) { block() }
}
