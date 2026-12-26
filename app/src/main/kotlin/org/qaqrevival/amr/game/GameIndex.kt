package org.qaqrevival.amr.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.privileged.readSized
import org.qaqrevival.amr.unity.ark.LogicalPath
import java.io.IOException
import java.util.zip.ZipFile

/**
 * One bundle listed by `hot_update_list.json`.
 *
 * @param stored its file name under `Bundles/`. A file downloaded before names carried a content
 *   tag keeps the old name on disk while the list already names it with the tag;
 *   `persistent_res_list.json` records the name it is stored under.
 * @param storedMd5 checksum that list gives for the stored file, which can be a version behind [md5].
 */
data class AbInfo(
    val name: String, val md5: String, val size: Long, val stored: String = name, val storedMd5: String = md5,
    /** Installed byte count only when both game lists identify the same content revision. */
    val sameRevisionSize: Long? = null,
) {
    /** Whether [digest] is a checksum the game itself has on record for this bundle. */
    fun lists(digest: String): Boolean = digest.equals(md5, true) || digest.equals(storedMd5, true)

    val logical: String get() = LogicalPath.of(name)
}

// Reading a session needs only these columns. Building a JSON tree for every field in both
// 10,000+ row lists is reserved for the write path, which must preserve unknown fields.
@Serializable
private class ResourceList(
    val versionId: String? = null,
    val manifestName: String? = null,
    val abInfos: List<ResourceRow?> = emptyList(),
)

@Serializable
private class ResourceRow(
    val name: String? = null, val md5: String? = null, val abSize: Long? = null, val hash: String? = null,
)

/** What the game says it has: the resource version and every bundle with its checksum. */
class GameIndex(
    val versionId: String,
    val manifestName: String?,
    private val byLogical: Map<String, AbInfo>,
    /** Read-only metadata, deliberately kept out of mod matching and apply targets. */
    val dataFiles: Map<String, AbInfo> = emptyMap(),
) {
    val size: Int get() = byLogical.size
    val all: Collection<AbInfo> get() = byLogical.values
    internal val logicalPaths: Set<String> get() = byLogical.keys

    private val byFileName: Map<String, List<AbInfo>> by lazy {
        byLogical.values.groupBy { it.logical.substringAfterLast('/').lowercase() }
    }

    fun resolve(logical: String): AbInfo? = byLogical[LogicalPath.of(logical).lowercase()]

    /** Only a populated list can establish absence. APK-only and undownloaded bundles still count. */
    fun excludes(logical: String?): Boolean = logical != null && size > 0 && resolve(logical) == null

    fun withFileName(fileName: String): List<AbInfo> = byFileName[LogicalPath.of(fileName).lowercase()].orEmpty()

    /** Best match for a mod file at [relativePath], using the longest matching trailing folders. */
    fun match(relativePath: String): AbInfo? {
        val normalized = LogicalPath.of(relativePath).lowercase()
        resolve(normalized)?.let { return it }
        val candidates = withFileName(normalized.substringAfterLast('/'))
        if (candidates.size == 1) return candidates.single()
        if (candidates.isEmpty()) return null
        val segments = normalized.split('/')
        val scored = candidates.map { info ->
            val other = info.logical.lowercase().split('/')
            var common = 0
            while (common < minOf(segments.size, other.size) && segments[segments.size - 1 - common] == other[other.size - 1 - common]) common++
            info to common
        }.sortedByDescending { it.second }
        return if (scored.size > 1 && scored[0].second == scored[1].second) null else scored.first().first
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun readList(text: String): ResourceList = try {
            json.decodeFromString(ResourceList.serializer(), text)
        } catch (_: SerializationException) {
            // Keep accepting older lists containing non-object rows or unparseable optional sizes.
            val root = json.parseToJsonElement(text).jsonObject
            ResourceList(root["versionId"]?.jsonPrimitive?.contentOrNull, root["manifestName"]?.jsonPrimitive?.contentOrNull,
                root["abInfos"]?.jsonArray.orEmpty().mapNotNull { element ->
                    val row = element as? JsonObject ?: return@mapNotNull null
                    ResourceRow(row["name"]?.jsonPrimitive?.contentOrNull, row["md5"]?.jsonPrimitive?.contentOrNull,
                        row["abSize"]?.jsonPrimitive?.longOrNull, row["hash"]?.jsonPrimitive?.contentOrNull)
                })
        }

        /**
         * @param persistent text of `persistent_res_list.json`, which tells what downloaded
         *   bundles are called on disk; without it every bundle is taken to be stored under its listed name.
         */
        fun parse(text: String, persistent: String? = null): GameIndex {
            val root = readList(text)
            val version = root.versionId.orEmpty()
            val manifest = root.manifestName
            val entries = HashMap<String, AbInfo>(root.abInfos.size * 4 / 3 + 1)
            val revisions = HashMap<String, String>()
            root.abInfos.forEach { item ->
                val name = item?.name ?: return@forEach
                if (!name.endsWith(".ab", true) && !name.endsWith(".bin", true) && name != manifest) return@forEach
                val info = AbInfo(name, item.md5.orEmpty(), item.abSize ?: 0L)
                val key = info.logical.lowercase()
                entries[key] = info
                if (key.startsWith("skinpack/") || key.startsWith("chararts/")) {
                    item.hash?.takeIf { it.isNotBlank() }?.let { revisions[key] = it }
                }
            }
            if (persistent != null) {
                runCatching { readList(persistent).abInfos }.getOrNull()?.forEach { item ->
                    val name = item?.name ?: return@forEach
                    val key = LogicalPath.of(name).lowercase()
                    val listed = entries[key] ?: return@forEach
                    val sameRevision = revisions[key]?.let { it == item.hash } == true
                    val storedMd5 = item.md5 ?: listed.md5
                    val sameRevisionSize = if (sameRevision) item.abSize else null
                    if (name == listed.stored && storedMd5 == listed.storedMd5 && sameRevisionSize == listed.sameRevisionSize) return@forEach
                    entries[key] = listed.copy(
                        stored = name,
                        storedMd5 = storedMd5,
                        sameRevisionSize = sameRevisionSize,
                    )
                }
            }
            val data = entries.filterKeys { !it.endsWith(".ab") }
            data.keys.forEach(entries::remove)
            return GameIndex(version, manifest, entries, data)
        }
    }
}

/**
 * Keeps `hot_update_list.json` and `persistent_res_list.json` consistent with replaced bundles,
 * so the client does not treat them as damaged. Only `md5` and `abSize` of exact entries change;
 * every other field is kept as it was.
 */
object CheckLists {
    fun patch(fs: GameFs, paths: GamePaths, changes: Map<String, Pair<String, Long>>): Int {
        if (changes.isEmpty()) return 0
        var patched = 0
        for (file in listOf(paths.hotUpdateList, paths.persistentResList)) {
            if (!fs.exists(file)) continue
            val text = fs.readBytes(file).toString(Charsets.UTF_8)
            val (updated, count) = patchText(text, changes)
            if (count > 0) {
                fs.writeBytes(file, updated.toByteArray(Charsets.UTF_8))
                patched += count
            }
        }
        return patched
    }

    /**
     * [changes] maps logical bundle paths (lower case) to md5 and size. The two lists can name the
     * same bundle differently, with and without its content tag, so entries are matched by logical path.
     */
    fun patchText(text: String, changes: Map<String, Pair<String, Long>>): Pair<String, Int> {
        val root = GameIndex.json.parseToJsonElement(text) as? JsonObject ?: throw IOException("Malformed resource list")
        var count = 0
        val rewritten = buildMap<String, JsonElement> {
            for ((key, value) in root) {
                if (key == "abInfos" && value is JsonArray) {
                    put(key, JsonArray(value.map { element ->
                        val item = element as? JsonObject ?: return@map element
                        val name = item["name"]?.jsonPrimitive?.contentOrNull ?: return@map element
                        val change = changes[LogicalPath.of(name).lowercase()] ?: return@map element
                        count++
                        JsonObject(item.toMutableMap().apply {
                            put("md5", JsonPrimitive(change.first))
                            put("abSize", JsonPrimitive(change.second))
                        })
                    }))
                } else {
                    put(key, value)
                }
            }
        }
        return JsonObject(rewritten).toString() to count
    }
}

/** Reads original bundles: the downloaded copy first, then the one shipped in the APK. */
class OriginalSource(private val fs: GameFs, private val paths: GamePaths, private val apkPath: String?) {
    fun persistentPath(info: AbInfo): String = paths.bundle(info.stored)

    fun read(info: AbInfo): ByteArray? {
        val path = persistentPath(info)
        if (fs.exists(path)) return fs.readBytes(path)
        return readFromApk(info.name)
    }

    /** Whether the game has [info] at all: downloaded, or shipped in the APK. Language packs not downloaded are neither. */
    fun has(info: AbInfo): Boolean = fs.exists(persistentPath(info)) || apkEntries.contains(paths.apkBundlePrefix + info.name)

    /** A download shadows the APK entry. Checking the directory never inflates a bundle. */
    fun apkOnly(info: AbInfo): Boolean =
        paths.apkBundlePrefix + info.name in apkEntries && !fs.exists(persistentPath(info))

    private val apkEntries: Set<String> by lazy {
        val apk = apkPath ?: return@lazy emptySet()
        runCatching { ZipFile(apk).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.startsWith(paths.apkBundlePrefix) }.toSet() } }.getOrDefault(emptySet())
    }

    fun readFromApk(physical: String): ByteArray? {
        val apk = apkPath ?: return null
        return runCatching {
            ZipFile(apk).use { zip ->
                val entry = zip.getEntry(paths.apkBundlePrefix + physical) ?: return@use null
                zip.getInputStream(entry).use { it.readSized(entry.size) }
            }
        }.getOrNull()
    }
}
