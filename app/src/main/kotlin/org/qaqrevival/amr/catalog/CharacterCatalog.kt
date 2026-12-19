package org.qaqrevival.amr.catalog

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.writeTextAtomically
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@Serializable
data class Skin(
    val id: String,
    val name: String = "",
    val group: String = "",
    val illust: String = "",
    val dyn: String = "",
    val portrait: String = "",
    val avatar: String = "",
    val building: String = "",
) {
    /** Default outfits have no name; their id ends with #1, #1+ or #2 (elite stages). */
    val eliteStage: String get() = id.substringAfterLast('#', "")

    val isDefault: Boolean get() = name.isEmpty()

    /** Ids that appear in bundle and texture names, lower case, `#`/`@` also as `_`. */
    val aliases: Set<String>
        get() = listOf(illust, dyn, portrait, avatar, building).filter { it.isNotBlank() }.flatMap {
            val lower = it.lowercase()
            listOf(lower, lower.replace('#', '_').replace('@', '_'))
        }.toSet()
}

@Serializable
data class Operator(
    val id: String,
    val name: String,
    val en: String = "",
    val rarity: Int = 0,
    val profession: String = "",
    val branch: String = "",
    val skins: List<Skin> = emptyList(),
) {
    companion object {
        val PROFESSIONS = listOf("PIONEER", "WARRIOR", "TANK", "SNIPER", "CASTER", "MEDIC", "SUPPORT", "SPECIAL")
    }
}

@Serializable
private data class CatalogFile(val schema: Int = 1, val generatedAt: String = "", val operators: List<Operator> = emptyList())

/** Operator list bundled with the app, refreshable from ArknightsGameData. */
class CharacterCatalog(private val context: Context) {
    private val cacheFile = File(context.filesDir, "catalog/operators.json")
    private val _operators = MutableStateFlow<List<Operator>>(emptyList())
    val operators: StateFlow<List<Operator>> = _operators.asStateFlow()
    private val _generatedAt = MutableStateFlow("")
    val generatedAt: StateFlow<String> = _generatedAt.asStateFlow()

    @Volatile private var byId: Map<String, Operator> = emptyMap()
    @Volatile private var skinOwner: Map<String, Pair<Operator, Skin>> = emptyMap()

    suspend fun load() = withContext(Dispatchers.IO) {
        val bundled = runCatching {
            context.assets.open("catalog/operators.json").use { AppJson.decodeFromString(CatalogFile.serializer(), it.readBytes().decodeToString()) }
        }.getOrNull()
        val cached = runCatching {
            cacheFile.takeIf { it.isFile }?.let { AppJson.decodeFromString(CatalogFile.serializer(), it.readText()) }
        }.getOrNull()
        val best = listOfNotNull(bundled, cached).maxByOrNull { it.generatedAt } ?: CatalogFile()
        publish(best)
    }

    private fun publish(file: CatalogFile) {
        _operators.value = file.operators
        _generatedAt.value = file.generatedAt
        byId = file.operators.associateBy { it.id.lowercase() }
        skinOwner = buildMap {
            for (op in file.operators) for (skin in op.skins) {
                for (alias in skin.aliases) put(alias, op to skin)
                put(skin.id.lowercase(), op to skin)
            }
        }
    }

    fun operator(id: String): Operator? = byId[id.lowercase()]

    fun skin(id: String): Pair<Operator, Skin>? = skinOwner[id.lowercase()]

    /**
     * Skins whose identifiers occur in [texts] (bundle names, container paths, texture names).
     * Longer aliases win so `char_002_amiya_epoque#4` is not also counted as a default outfit.
     */
    fun skinsIn(texts: Collection<String>): Set<String> {
        val found = HashSet<String>()
        val haystack = texts.map { it.lowercase() }
        val candidates = HashSet<Pair<Operator, Skin>>()
        for (text in haystack) {
            for (id in org.qaqrevival.amr.unity.ark.LogicalPath.characterIds(text)) {
                operator(id)?.let { op -> op.skins.forEach { candidates += op to it } }
            }
        }
        for ((_, skin) in candidates) {
            if (skin.isDefault) continue
            if (skin.aliases.any { alias -> haystack.any { it.contains(alias) } }) found += skin.id
        }
        return found
    }

    fun search(query: String): List<Operator> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return operators.value
        return operators.value.filter { op ->
            op.name.lowercase().contains(q) || op.en.lowercase().contains(q) || op.id.contains(q) ||
                op.skins.any { it.name.lowercase().contains(q) }
        }
    }

    /** Downloads the latest tables and rebuilds the catalog. */
    suspend fun refresh(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val characters = AppJson.parseToJsonElement(fetch(BASE + "character_table.json"))
            val skins = AppJson.parseToJsonElement(fetch(BASE + "skin_table.json"))
            val built = CatalogBuilder.build(characters, skins)
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeTextAtomically(AppJson.encodeToString(CatalogFile.serializer(), built))
            publish(built)
            built.operators.size
        }
    }

    private fun fetch(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "AMR")
        return connection.inputStream.use { it.readBytes().decodeToString() }
    }

    private object CatalogBuilder {
        private val operatorId = Regex("""^char_\d+_[a-z0-9]+$""", RegexOption.IGNORE_CASE)

        fun build(characters: kotlinx.serialization.json.JsonElement, skinTable: kotlinx.serialization.json.JsonElement): CatalogFile {
            fun kotlinx.serialization.json.JsonElement?.str(): String =
                (this as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val bySkinOwner = HashMap<String, MutableList<Skin>>()
            val charSkins = (skinTable as? kotlinx.serialization.json.JsonObject)?.get("charSkins") as? kotlinx.serialization.json.JsonObject
            charSkins?.values?.forEach { element ->
                val skin = element as? kotlinx.serialization.json.JsonObject ?: return@forEach
                val charId = skin["charId"].str()
                if (!operatorId.matches(charId)) return@forEach
                val display = skin["displaySkin"] as? kotlinx.serialization.json.JsonObject
                bySkinOwner.getOrPut(charId) { ArrayList() } += Skin(
                    skin["skinId"].str(), display?.get("skinName").str(), display?.get("skinGroupName").str(),
                    skin["illustId"].str(), skin["dynIllustId"].str(), skin["portraitId"].str(),
                    skin["avatarId"].str(), skin["buildingId"].str(),
                )
            }
            val operators = (characters as? kotlinx.serialization.json.JsonObject)?.mapNotNull { (id, element) ->
                val item = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                if (!operatorId.matches(id)) return@mapNotNull null
                if ((item["isNotObtainable"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") return@mapNotNull null
                val profession = item["profession"].str()
                if (profession == "TOKEN" || profession == "TRAP") return@mapNotNull null
                val rarityText = (item["rarity"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                val rarity = rarityText.toIntOrNull()?.plus(1) ?: Regex("""\d+""").find(rarityText)?.value?.toIntOrNull() ?: 0
                Operator(
                    id, item["name"].str().ifEmpty { id }, item["appellation"].str(), rarity, profession,
                    item["subProfessionId"].str(),
                    bySkinOwner[id].orEmpty().sortedWith(compareBy({ it.name.isNotEmpty() }, { it.id })),
                )
            }.orEmpty().sortedWith(compareBy({ -it.rarity }, { it.id }))
            return CatalogFile(1, java.time.Instant.now().toString(), operators)
        }
    }

    companion object {
        private const val BASE = "https://raw.githubusercontent.com/Kengxxiao/ArknightsGameData/master/zh_CN/gamedata/excel/"
        private const val ASSETS = "https://raw.githubusercontent.com/ArknightsAssets/ArknightsAssets2/cn/assets/dyn/arts/"

        fun avatarUrl(operatorId: String): String = ASSETS + "charavatars/" + encode(operatorId) + ".png"

        fun skinPortraitUrl(skin: Skin): String? {
            val id = skin.portrait.ifEmpty { skin.avatar }.ifEmpty { return null }
            return ASSETS + "charportraits/skins/" + encode(id) + ".png"
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
