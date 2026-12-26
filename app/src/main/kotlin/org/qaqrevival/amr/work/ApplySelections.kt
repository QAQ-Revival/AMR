package org.qaqrevival.amr.work

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.qaqrevival.amr.library.ModLibrary

/** Keep the last selection the game accepted for each queued file.
 * Serialize changes to the selection and its rollback point together,
 * leaving the potentially long game write outside this lock. */
internal class ApplySelections(private val library: ModLibrary) {
    private val lock = Mutex()
    private val undo = HashMap<String, Set<String>>()

    suspend fun save(choice: Choice, pendingMessage: () -> String): Set<String> = lock.withLock {
        val named = choice.use.toHashSet()
        for (mod in library.mods.value) {
            if (mod.id !in named) continue
            check(!mod.info.awaitingSplit || mod.absent, pendingMessage)
            if (!mod.canUse) named.remove(mod.id)
        }
        val usable = choice.use.filter(named::contains)
        named += choice.drop
        if (named.isEmpty()) return@withLock emptySet()
        val before = library.choose(usable, choice.drop)
        val mods = library.mods.value
        val files = HashSet<String>()
        for (mod in mods) {
            if (mod.id in before || mod.id in named) mod.info.file.logical?.lowercase()?.let(files::add)
        }
        val held = HashMap<String, MutableSet<String>>()
        for (mod in mods) {
            if (!(before[mod.id] ?: mod.inUse)) continue
            val file = mod.info.file.logical?.lowercase() ?: continue
            if (file in files && file !in undo) held.getOrPut(file) { HashSet() } += mod.id
        }
        for (file in files) undo.putIfAbsent(file, held[file].orEmpty())
        files
    }

    /** Later batches can already have saved other files while this batch
     * waited for an import or repair to finish. Leave those records alone. */
    suspend fun take(targets: Set<String>?): Map<String, Set<String>> = lock.withLock {
        if (targets == null) undo.toMap().also { undo.clear() }
        else buildMap {
            for (file in targets) undo.remove(file)?.let { put(file, it) }
        }
    }

    suspend fun revert(files: Map<String, Set<String>>) {
        if (files.isEmpty()) return
        lock.withLock {
            val back = files.filterKeys { it !in undo }
            // A newer choice is still pending. If it fails too, it must roll
            // back to the last successful version, not the earlier failed one.
            for ((file, held) in files) if (file in undo) undo[file] = held
            if (back.isEmpty()) return
            val now = library.mods.value.filter { it.inUse && it.info.file.logical?.lowercase() in back }.map { it.id }
            val held = back.values.flatten()
            library.choose(held, now - held.toSet())
        }
    }

    suspend fun clear() = lock.withLock {
        library.choose(emptyList(), library.chosen().map { it.id })
        undo.clear()
    }
}
