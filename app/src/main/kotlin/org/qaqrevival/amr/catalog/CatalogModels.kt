package org.qaqrevival.amr.catalog

import kotlinx.serialization.Serializable
import org.qaqrevival.amr.unity.ark.LogicalPath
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

/** Special forms use `_sp` on pictures and `sp_` on skeleton assets; exact catalog names win. */
fun <T> Map<String, T>.skinByName(name: String): T? {
    val lower = name.lowercase()
    return this[lower] ?: this[lower.removePrefix("sp_").removeSuffix("_sp")]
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
    val forms: List<String> = emptyList(),
) {
    /** Forms share one catalog entry, but keep their own IDs in game bundles (e.g. Amiya). */
    val resourceIds: Set<String>
        get() = setOf(id.lowercase()) + forms + skins.flatMap { LogicalPath.characterIds(it.id) }

    companion object {
        val PROFESSIONS = listOf("PIONEER", "WARRIOR", "TANK", "SNIPER", "CASTER", "MEDIC", "SUPPORT", "SPECIAL")
    }
}

/** Primary IDs win; form IDs also lead to the operator that owns their outfits. */
fun indexOperators(operators: List<Operator>): Map<String, Operator> =
    operators.associateBy { it.id.lowercase() }.toMutableMap().apply {
        for (operator in operators) for (id in operator.resourceIds) putIfAbsent(id, operator)
    }

/** Pictures of operators and outfits, loaded from the community asset mirror. */
object OperatorImages {
    private const val ASSETS = "https://raw.githubusercontent.com/ArknightsAssets/ArknightsAssets2/cn/assets/dyn/arts/"

    fun avatarUrl(operatorId: String): String = ASSETS + "charavatars/" + encode(operatorId) + ".png"

    fun skinPortraitUrl(skin: Skin): String? {
        val id = skin.portrait.ifEmpty { skin.avatar }.ifEmpty { return null }
        // Default outfits sit beside the folder that holds the purchasable ones.
        return ASSETS + (if (skin.isDefault) "charportraits/" else "charportraits/skins/") + encode(id) + ".png"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
