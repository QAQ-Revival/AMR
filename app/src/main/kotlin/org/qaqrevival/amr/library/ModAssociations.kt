package org.qaqrevival.amr.library

import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.catalog.indexOperators
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.unity.ark.LogicalPath

/** A reverse lookup built while mod.json is already being read. No library directory walks,
 * bundle reads, thumbnail generation or writes are needed to update these derived labels. */
internal class ModAssociations {
    private var source: List<Operator>? = null
    private var operators = emptyMap<String, Operator>()
    private var resources = ResourceCatalog()
    private var game: GameIndex? = null
    private var ready = false
    private val dependents = mutableMapOf<String, MutableSet<String>>()
    private val dependencies = mutableMapOf<String, Set<String>>()
    private val pending = mutableSetOf<String>()

    fun clear() {
        dependents.clear()
        dependencies.clear()
        pending.clear()
    }

    fun forget(id: String) {
        for (key in dependencies.remove(id).orEmpty()) {
            val ids = dependents[key] ?: continue
            ids.remove(id)
            if (ids.isEmpty()) dependents.remove(key)
        }
        pending.remove(id)
    }

    /** Compare the catalogs, not the library. Changes to a title alone need no reassignment. */
    fun configure(roster: List<Operator>, catalog: ResourceCatalog, index: GameIndex?): Set<String> {
        val affected = mutableSetOf<String>()
        fun changed(key: String) { dependents[key]?.let { affected.addAll(it) } }
        if (source !== roster) {
            val next = indexOperators(roster)
            for (id in operators.keys + next.keys) {
                if (operators[id] != next[id]) changed(id)
            }
            operators = next
            source = roster
        }
        val before = resources.portraitOwners
        val after = catalog.portraitOwners
        if (before !== after) for (stem in before.keys + after.keys) {
            if (before[stem] != after[stem]) changed("portrait:$stem")
        }
        val old = game
        if (index != null && old !== index) {
            if (old == null) affected += pending
            else {
                for (path in index.logicalPaths) if (path !in old.logicalPaths) changed(fileKey(path))
                for (path in old.logicalPaths) if (path !in index.logicalPaths) changed(fileKey(path))
            }
        }
        resources = catalog
        game = index
        ready = true
        return affected
    }

    private fun fileKey(path: String) = "file:" + LogicalPath.of(path).substringAfterLast('/').lowercase()

    private fun resolve(file: ModFile): ModFile {
        val index = game ?: return file
        val internal = file.assetBundleName?.let(index::resolve)
        val current = file.logical?.let(index::resolve)
        // An explicit asset-bundle path wins. A loose filename is a hint only if unambiguous.
        val match = internal ?: current ?: index.match(file.origin.ifEmpty { file.path }) ?: return file
        if (match.logical.equals(file.logical, true)) return file
        return file.copy(logical = match.logical, contents = listOf(ContentTypes.classify(match.logical)),
            delta = null, deltaVersion = null, replaced = 0, added = 0, identical = 0)
    }

    fun attach(info: ModInfo): ModInfo {
        forget(info.id)
        val keys = linkedSetOf<String>()
        val ids = linkedSetOf<String>()
        val outfits = linkedSetOf<String>()
        var named = false
        var hasDynamic = false
        val files = info.files.map { original ->
            val file = if (ready) resolve(original) else original
            val path = file.logical
            val origin = file.origin.ifEmpty { file.path }
            keys += fileKey(origin)
            file.assetBundleName?.let { keys += fileKey(it) }
            if (path != null) keys += fileKey(path)
            if (path == null || ContentTypes.classify(path) == ContentTypes.OTHER || (file.assetBundleName != null && !LogicalPath.of(file.assetBundleName).equals(path, true))) {
                pending += info.id
            }
            if (path == null) return@map file
            val type = ContentTypes.classify(path)
            val references = when (type) {
                ContentTypes.STORY -> {
                    named = true
                    val stem = path.substringAfterLast('/').substringBefore('.').lowercase()
                    keys += "portrait:$stem"
                    StoryPortraits.operatorId(stem)?.let { keys += it }
                    listOfNotNull(resources.portraitOwner(stem))
                }
                ContentTypes.CG -> {
                    named = true
                    emptyList()
                }
                else -> LogicalPath.characterIds(path).toList()
            }
            if (references.isNotEmpty()) named = true
            if (type == ContentTypes.DYNAMIC) hasDynamic = true
            for (ref in references) {
                keys += ref
                val op = operators[ref] ?: continue
                ids += op.id
                if (type == ContentTypes.DYNAMIC) {
                    val lower = path.lowercase()
                    for (skin in op.skins) if (!skin.isDefault && skin.aliases.any { it in lower }) outfits += skin.id
                }
            }
            file
        }
        // Opaque packs may only name an operator inside the bundle. Preserve that evidence
        // when no path describes the owner. Never union a stale owner with an exact match.
        if (!named) for (stored in info.characters) {
            keys += stored
            ids += operators[stored]?.id ?: stored
        }
        dependencies[info.id] = keys
        for (key in keys) dependents.getOrPut(key) { mutableSetOf() } += info.id
        if (!ready) return info
        val moved = files != info.files
        val skins = if (hasDynamic) outfits.toList() else info.skins
        if (!moved && info.characters == ids.toList() && info.skins == skins) return info
        return info.copy(
            characters = ids.toList(), skins = skins, files = files,
            tags = if (moved) ContentTypes.of(files) else info.tags,
            warnings = if (moved && files.all { it.logical != null }) info.warnings.filterNot { it.code == ModWarning.UNRESOLVED } else info.warnings,
            fingerprint = if (moved && files.size == 1) Hashes.sha256("${files.single().logical}|${files.single().sha1}") else info.fingerprint,
        )
    }
}
