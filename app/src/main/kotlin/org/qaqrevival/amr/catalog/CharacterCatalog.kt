package org.qaqrevival.amr.catalog

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.AppJson
import java.io.File

@Serializable
private data class CatalogFile(val schema: Int = 1, val generatedAt: String = "", val operators: List<Operator> = emptyList())

/** Device tables replace the packaged fallback and older cached operator lists. */
class CharacterCatalog(private val context: Context) {
    // Observed even on a story-only patch, when neither mods nor operators change.
    var resources by mutableStateOf(ResourceCatalog())
        private set
    internal var bundledResources = ResourceCatalog()
        private set
    private var fallback = CatalogFile()
    internal val fallbackOperators get() = fallback.operators
    private val cacheFile = File(context.filesDir, "catalog/operators.json")
    private val _operators = MutableStateFlow<List<Operator>>(emptyList())
    val operators: StateFlow<List<Operator>> = _operators.asStateFlow()
    private val _generatedAt = MutableStateFlow("")
    val generatedAt: StateFlow<String> = _generatedAt.asStateFlow()

    @Volatile private var byId: Map<String, Operator> = emptyMap()
    @Volatile private var skinOwner: Map<String, Pair<Operator, Skin>> = emptyMap()

    suspend fun load(publishFallback: Boolean = true) = withContext(Dispatchers.IO) {
        val resources = async {
            context.assets.open("catalog/resources.json").use {
                AppJson.decodeFromString(ResourceCatalog.serializer(), it.readBytes().decodeToString())
            }
        }
        val bundled = runCatching {
            context.assets.open("catalog/operators.json").use { AppJson.decodeFromString(CatalogFile.serializer(), it.readBytes().decodeToString()) }
        }.getOrNull()
        val cached = runCatching {
            cacheFile.takeIf { it.isFile }?.let { AppJson.decodeFromString(CatalogFile.serializer(), it.readText()) }
        }.getOrNull()
        val best = listOfNotNull(bundled, cached).maxByOrNull { it.generatedAt } ?: CatalogFile()
        fallback = best
        bundledResources = resources.await()
        // DeviceCatalog.prepare chooses the first operator list before publishing the roster.
        if (publishFallback) useFallback()
    }

    internal fun useFallback() {
        publish(fallback)
        resources = bundledResources
    }

    internal fun useDevice(data: Pair<ResourceCatalog, List<Operator>>, version: String) {
        val date = if (version.matches(Regex("""\d{2}-\d{2}-\d{2}-.*"""))) "20" + version.take(8) else version
        if (_operators.value != data.second) publish(CatalogFile(generatedAt = date, operators = data.second))
        else _generatedAt.value = date
        resources = data.first
    }

    private fun publish(file: CatalogFile) {
        byId = indexOperators(file.operators)
        skinOwner = buildMap {
            for (op in file.operators) for (skin in op.skins) {
                for (alias in skin.aliases) put(alias, op to skin)
                put(skin.id.lowercase(), op to skin)
            }
        }
        _operators.value = file.operators
        _generatedAt.value = file.generatedAt
    }

    fun operator(id: String): Operator? = byId[id.lowercase()]

    fun skin(id: String): Pair<Operator, Skin>? = skinOwner.skinByName(id)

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
}
