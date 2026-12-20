package org.qaqrevival.amr.catalog

import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.game.AbInfo
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.unity.ark.ResourceManifest
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.serialized.SerializedFile
import java.security.MessageDigest

/** No script text or game artwork is retained. The digest is over the script itself,
 * independent of the bundle in which a client update happens to pack it. */
@Serializable
internal data class ScriptRefs(val digest: String, val portraits: Set<String>, val pictures: Set<String>) {
    companion object {
        private val command = Regex("""\[(?:character|charslot|charactercutin)\s*\(([^\]\r\n]+)""", RegexOption.IGNORE_CASE)
        private val portrait = Regex("""\bname[12]?\s*=\s*"((?:avg(?:new)?|char|npc)_[\w-]+)(?:[#$][^"]*)?"""", RegexOption.IGNORE_CASE)
        private val picture = Regex("""\bimage\s*=\s*"([\w-]+)"""", RegexOption.IGNORE_CASE)

        fun parse(digest: String, text: String): ScriptRefs {
            val people = mutableSetOf<String>()
            val images = mutableSetOf<String>()
            for (line in text.lineSequence()) {
                if (!line.trimStart().startsWith('[')) continue
                for (match in command.findAll(line)) {
                    portrait.findAll(match.groupValues[1]).mapTo(people) { it.groupValues[1].lowercase() }
                }
                picture.findAll(line).mapTo(images) { it.groupValues[1].lowercase() }
            }
            return ScriptRefs(digest, people, images)
        }
    }
}

@Serializable
internal data class CatalogPlan(
    val manifest: String,
    val sources: Map<String, List<String>>,
    val images: Map<String, List<String>>,
    val actors: Map<String, List<String>>,
    val members: Map<String, List<String>> = emptyMap(),
    val effects: Map<String, String> = emptyMap(),
) {
    companion object {
        private val imageDirs = listOf("avg/images/", "avg/imgs/", "avg/bg/", "avg/backgrounds/")
        private val scriptDirs = listOf("dyn/gamedata/story/activities/", "dyn/gamedata/story/obt/")

        fun read(stamp: String, bytes: ByteArray): CatalogPlan {
            val manifest = ResourceManifest.parse(bytes) {
                it.endsWith(".bin") || it.startsWith("avg/") || it.startsWith("anon/") || it.startsWith("gamedata/") ||
                    it.startsWith("battle/") || it.startsWith("building/") || it.startsWith("pkgrps/") || it.startsWith("arts/maps/")
            }
            val sources = mutableMapOf<String, List<String>>()
            val images = mutableMapOf<String, List<String>>()
            val actors = mutableMapOf<String, List<String>>()
            val members = mutableMapOf<String, List<String>>()
            val effects = mutableMapOf<String, String>()
            for ((key, paths) in manifest.assetsByBundle) {
                val stem = key.substringAfterLast('/').substringBeforeLast('.')
                val assets = paths.map { it.lowercase() }
                when {
                    key.startsWith("avg/characters/") -> actors[stem] = assets.stems()
                    imageDirs.any(key::startsWith) -> images[stem] = assets.stems()
                    else -> {
                        if (key.startsWith("pkgrps/") || key.startsWith("battle/prefabs/effects/")) {
                            for (path in assets) if (path.startsWith("dyn/battle/prefabs/effects/") && path.endsWith(".prefab")) effects[path] = key
                        }
                        val ids = assets.stems().filter { it.startsWith("enemy_") || it.startsWith("furni_") ||
                            it.startsWith("token_") || it.startsWith("trap_") }
                        if (ids.isNotEmpty()) members[key] = ids
                        val files = assets.filter { path ->
                            (path.startsWith("dyn/gamedata/excel/") && GameTables.name(path) != null) ||
                                (path.endsWith(".txt") && scriptDirs.any(path::startsWith))
                        }
                        if (files.isNotEmpty()) sources[key] = files.sorted()
                    }
                }
            }
            require(sources.isNotEmpty() && sources.values.any { paths -> paths.any { GameTables.name(it) == "story_review_table" } })
            return CatalogPlan(stamp, sources, images, actors, members, effects)
        }

        private fun List<String>.stems() = map { it.substringAfterLast('/').substringBeforeLast('.') }.distinct()
    }
}

@Serializable
internal data class CatalogPack(
    val stamp: String,
    val tables: Map<String, GameTable>,
    val scripts: Map<String, ScriptRefs>,
)

@Serializable
internal data class DeviceIndex(
    val revision: String,
    val plan: CatalogPlan,
    val packs: Map<String, CatalogPack>,
    val version: String = "",
) {
    /** Rejoin cached references when a story changes name or a picture moves between atlases.
     * Unreferenced data is not filled back in from an older bundled snapshot. */
    fun materialize(fallback: ResourceCatalog, fallbackOperators: List<Operator>): Pair<ResourceCatalog, List<Operator>> {
        val tables = packs.values.flatMap { it.tables.entries }.associate { it.toPair() }
        val skins = tables["skin_table"]?.skins
        val forms = tables["char_patch_table"]?.forms
        val characters = tables["character_table"]?.characters ?: fallbackOperators
        val operators = characters.map { op ->
            op.copy(skins = skins?.get(op.id) ?: if (skins == null) op.skins else emptyList(),
                forms = forms?.get(op.id).orEmpty())
        }
        val names = operators.associate { it.id.substringAfterLast('_') to it.name }
        val review = tables.getValue("story_review_table")
        val display = tables["display_meta_table"]
        val topics = tables["roguelike_topic_table"]?.names.orEmpty()
        val titles = review.names.mapValues { (id, name) ->
            when {
                id.startsWith("main_") -> chapter(id.substringAfter('_').toIntOrNull(), name)
                id.startsWith("story_") -> names[id.removePrefix("story_").substringBefore('_')]?.let { "$it · $name" } ?: name
                else -> name
            }
        } + topics
        val pictures = mutableMapOf<String, MutableSet<String>>()
        val portraits = mutableMapOf<String, MutableSet<String>>()
        for (pack in packs.values) for ((script, refs) in pack.scripts) {
            val key = display?.variants?.get(script) ?: script
            val id = review.scripts[key] ?: rogue.find(key)?.let { "rogue_" + it.groupValues[1] }?.takeIf { it in topics } ?: continue
            for (name in refs.portraits) portraits.getOrPut(name) { linkedSetOf() } += id
            for (name in refs.pictures) pictures.getOrPut(name) { linkedSetOf() } += id
        }
        fun resolve(assets: Map<String, List<String>>, refs: Map<String, Set<String>>) = buildMap {
            for ((bundle, names) in assets) {
                val uses = names.flatMap { refs[it].orEmpty() }.distinct().sorted()
                if (uses.isNotEmpty()) put(bundle, uses)
            }
        }
        val albums = resolve(plan.images.filter { (k, v) -> v.singleOrNull() != k }, pictures)
        val textureIds = fallback.textures.filter { (stem, mapping) ->
            // Only reuse a path-ID mapping for the very same set of picture names.
            mapping.values.toSet() == plan.images[stem]?.toSet()
        }
        val byId = indexOperators(operators)
        val portraitOwners = buildMap {
            for ((bundle, assets) in plan.actors) {
                val owners = assets.mapNotNull { StoryPortraits.resolve(it, byId) }.distinct()
                val owner = owners.singleOrNull() ?: StoryPortraits.resolve(bundle, byId)
                if (owner != null) put(bundle, owner)
            }
        }
        val entities = tables["character_table"]?.names.orEmpty() + tables["building_data"]?.names.orEmpty() +
            (tables["enemy_handbook_table"]?.names ?: fallback.enemies)
        val resources = ResourceCatalog(
            effects = plan.effects, entities = entities, stages = tables["stage_table"]?.names.orEmpty(),
            events = tables["activity_table"]?.names.orEmpty(),
            members = plan.members.mapValues { (_, ids) -> ids.mapNotNull(entities::get).distinct() }.filterValues { it.isNotEmpty() },
            titles = titles, gameVersion = version, portraitOwners = portraitOwners,
            portraits = portraits.mapValues { it.value.sorted() } + resolve(plan.actors, portraits),
            pictures = pictures.mapValues { it.value.sorted() }, albums = albums, textures = textureIds,
            backgrounds = display?.backgrounds ?: fallback.backgrounds, cards = display?.cards ?: fallback.cards,
            themes = display?.themes ?: fallback.themes, enemies = tables["enemy_handbook_table"]?.names ?: fallback.enemies,
            music = tables["audio_data"]?.names ?: fallback.music,
        )
        return resources to operators
    }

    companion object {
        private val rogue = Regex("""^obt/rogue(?:like)?/.*?rogue_?(\d+)(?:\D|$)""")
        private fun chapter(number: Int?, name: String): String {
            if (number == null || number !in 0..99) return name
            val digits = "〇一二三四五六七八九"
            val tens = number / 10
            val prefix = if (tens > 1) digits[tens].toString() else ""
            val units = if (number % 10 > 0) digits[number % 10].toString() else ""
            val label = if (number == 0) "序章" else "第" + prefix + (if (tens > 0) "十" else "") + units + "章"
            return "$label · $name"
        }
    }
}

internal class IndexStats {
    var bundles = 0
    var parsed = 0
    var reused = 0
    var removed = 0
}

/** The game lists data bins separately from replaceable ABs. Ignore changes to modded
 * AB checksums. Some Android bins have short digests, so include both names and size. */
internal fun AbInfo.catalogStamp() = "$READER:$name:$md5:$size:$stored:$storedMd5"

/** Raised when the tables are read differently, so an index made by an older reader is made again. */
private const val READER = 4

internal fun GameIndex.catalogRevision(): String = Hashes.sha256(buildString {
    appendLine(READER)
    appendLine(versionId)
    appendLine(manifestName)
    for ((_, info) in dataFiles.toSortedMap()) appendLine(info.catalogStamp())
})

internal object DeviceIndexer {
    fun update(
        game: GameIndex, previous: DeviceIndex?, stats: IndexStats, read: (AbInfo) -> ByteArray?,
    ): DeviceIndex {
        val revision = game.catalogRevision()
        if (previous?.revision == revision) return previous
        val name = requireNotNull(game.manifestName)
        val manifest = game.dataFiles[name.lowercase()] ?: AbInfo(name, game.versionId, 0)
        val stamp = manifest.catalogStamp()
        val plan = previous?.plan?.takeIf { it.manifest == stamp } ?: CatalogPlan.read(stamp, checkNotNull(read(manifest)))
        val oldScripts = previous?.packs?.values.orEmpty().flatMap { it.scripts.entries }.associate { it.toPair() }
        val packs = mutableMapOf<String, CatalogPack>()
        for ((key, paths) in plan.sources) {
            val info = checkNotNull(game.dataFiles[key] ?: game.resolve(key)) { "No game entry for $key" }
            val old = previous?.packs?.get(key)
            if (old != null && old.stamp == info.catalogStamp() && previous.plan.sources[key] == paths) {
                packs[key] = old
                continue
            }
            stats.bundles++
            val bytes = checkNotNull(read(info)) { "Unavailable game data $key" }
            packs[key] = extract(info.catalogStamp(), paths, bytes, oldScripts, stats)
        }
        val current = packs.values.flatMapTo(hashSetOf()) { it.scripts.keys }
        stats.removed = oldScripts.keys.count { it !in current }
        check(current.isNotEmpty() && packs.values.any { "story_review_table" in it.tables })
        return DeviceIndex(revision, plan, packs, game.versionId)
    }

    private data class Range(val id: Long, val start: Int, val size: Int)

    private fun extract(
        stamp: String, paths: List<String>, bytes: ByteArray, old: Map<String, ScriptRefs>, stats: IndexStats,
    ): CatalogPack {
        val tables = mutableMapOf<String, GameTable>()
        val scripts = mutableMapOf<String, ScriptRefs>()
        val pathSet = paths.toHashSet()
        val byStem = paths.groupBy { it.substringAfterLast('/').substringBeforeLast('.') }
        val digest = MessageDigest.getInstance("SHA-256")
        for (node in BundleFile.read(bytes) { _, flags -> flags and 4 == 0 }.serializedNodes) {
            val ranges = mutableListOf<Range>()
            val file = SerializedFile.readSelected(node.data) { type, id, start, size ->
                if (type == ClassId.TEXT_ASSET) ranges += Range(id, start, size)
                type == ClassId.ASSET_BUNDLE
            }
            val named = AssetBundleInfo.read(file)?.containers.orEmpty().associate { it.pathId to it.path.lowercase() }
            for (entry in ranges) {
                val reader = ByteReader(node.data, entry.start, entry.start + entry.size, file.bigEndian)
                val stem = reader.lengthString().lowercase()
                val path = named[entry.id]?.takeIf { it in pathSet } ?: byStem[stem]?.singleOrNull() ?: continue
                reader.align(4)
                val size = reader.i32()
                require(size in 0..reader.remaining)
                val offset = reader.position
                val table = GameTables.name(path)
                if (table != null) {
                    tables[table] = GameTables.read(table, node.data, offset, size)
                    continue
                }
                val key = path.substringAfter("dyn/gamedata/story/").removeSuffix(".txt")
                digest.update(node.data, offset, size)
                val hash = Hashes.hex(digest.digest())
                val cached = old[key]
                scripts[key] = if (cached?.digest == hash) {
                    stats.reused++
                    cached
                } else {
                    stats.parsed++
                    ScriptRefs.parse(hash, String(node.data, offset, size, Charsets.UTF_8))
                }
            }
        }
        check(tables.size + scripts.size == paths.size) { "Incomplete game data (${tables.size + scripts.size}/${paths.size})" }
        return CatalogPack(stamp, tables, scripts)
    }
}
