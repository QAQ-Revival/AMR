package org.qaqrevival.amr.catalog

import kotlinx.serialization.Serializable

/** Bundled by tools/update_resources.py. The keys are game IDs, never translated UI labels. */
@Serializable
class ResourceCatalog(
    val titles: Map<String, String> = emptyMap(),
    val gameVersion: String? = null,
    val portraits: Map<String, List<String>> = emptyMap(),
    val portraitOwners: Map<String, String> = emptyMap(),
    val pictures: Map<String, List<String>> = emptyMap(),
    val albums: Map<String, List<String>> = emptyMap(),
    val textures: Map<String, Map<Long, String>> = emptyMap(),
    val enemies: Map<String, String> = emptyMap(),
    val backgrounds: Map<String, String> = emptyMap(),
    val themes: Map<String, String> = emptyMap(),
    val cards: Map<String, String> = emptyMap(),
    val music: Map<String, String> = emptyMap(),
    val entities: Map<String, String> = emptyMap(),
    val effects: Map<String, String> = emptyMap(),
    val stages: Map<String, String> = emptyMap(),
    val events: Map<String, String> = emptyMap(),
    val members: Map<String, List<String>> = emptyMap(),
) {
    private val named: Map<String, Map<String, String>> by lazy {
        mapOf("card" to cards, "theme" to themes, "background" to backgrounds, "enemy" to enemies, "music" to music)
            .mapValues { (_, names) -> names.entries.associate { it.key.lowercase() to it.value } }
    }

    private fun name(kind: String, stem: String): String? = named.getValue(kind)[stem.lowercase().removePrefix("[uc]")]?.takeIf { it.isNotBlank() }

    /**
     * What the game calls a name card, a home theme or background, an enemy or a piece of music,
     * by its file's stem. The tables spell the same id in mixed case and the files in lower case,
     * with a `[uc]` mark in front of some: neither keeps a file from its name.
     */
    fun cardName(stem: String): String? = name("card", stem)
    fun themeName(stem: String): String? = name("theme", stem)
    fun backgroundName(stem: String): String? = name("background", stem)
    fun enemyName(stem: String): String? = name("enemy", stem)
    fun musicName(stem: String): String? = name("music", stem)

    /** A single source of labels for the listing, search, details and preview.
     * A pack containing several named enemies or pieces of furniture still has one switch. */
    fun gameName(logical: String): String? {
        val key = logical.lowercase()
        val path = key.removeSuffix(".ab")
        val stem = path.substringAfterLast('/').removePrefix("[uc]")
        if (key.startsWith("scenes/")) {
            return stages[path.removePrefix("scenes/").removeSuffix("/lightingdata").substringBeforeLast('/')]
        }
        val id = when {
            key.startsWith("arts/shop/furngroup/") -> "furni_set_" + stem.replace(year, "")
            key.startsWith("building/diy/") -> stem.replaceFirst("furni_", "furni_set_")
            else -> stem
        }
        val direct = entities[stem] ?: entities[id] ?: stages[stem] ?: events[stem] ?: titles[stem]
        if (!direct.isNullOrBlank()) return direct
        return members[key]?.singleOrNull()
    }

    // Bundle numbers come from the game, never the filtered or recently viewed order.
    fun packNumber(logical: String): Int? {
        val key = logical.lowercase()
        if ((members[key]?.size ?: 0) < 2) return null
        return key.substringAfterLast('_').removeSuffix(".ab").toIntOrNull()?.plus(1)
    }

    private fun String.entityNumber() = substringBefore('_') + "_" + substringAfter('_').substringBefore('_')

    private val entityIds by lazy {
        entities.entries.filter { it.key.startsWith("token_") || it.key.startsWith("trap_") }
            .groupBy({ it.key.entityNumber() }, { it.value }).mapValues { it.value.distinct().singleOrNull() }
    }

    /** Old Spine names sometimes spell the last word differently, e.g. tentacle vs tentac.
     * A numeric ID alone is usable only when all of its entries have the same name. */
    fun memberName(name: String): String? {
        val id = name.substringAfterLast('/').lowercase().removePrefix("front_").removePrefix("back_")
            .removePrefix("build_").removeSuffix(".skel").removeSuffix(".prefab")
        return entities[id] ?: enemyName(id) ?: entityIds[id.entityNumber()]
    }

    fun portraitOwner(path: String): String? =
        portraitOwners[path.substringAfterLast('/').substringBefore('.').lowercase()] ?: StoryPortraits.operatorId(path)

    /** A script may reference just one image from a large atlas. Keep all its uses. */
    fun pictureStories(stem: String, delta: List<Long>? = null): List<String> {
        // Only narrow the list if every changed object can be traced to a specific image.
        // Old mods, different game versions and non-texture edits keep the full scope.
        val atlas = textures[stem]
        if (atlas != null && !delta.isNullOrEmpty()) {
            val uses = delta.mapNotNull { id -> atlas[id]?.let(pictures::get) }
            if (uses.size == delta.size) return uses.flatten().distinct()
        }
        val rogue = roguePicture.find(stem)?.let { "rogue_" + it.groupValues[1] }?.takeIf { it in titles }
        val refs = albums[stem] ?: pictures[stem].orEmpty()
        return if (rogue == null) refs else (listOf(rogue) + refs).distinct()
    }

    companion object {
        private val year = Regex("""_\d{4}$""")
        private val roguePicture = Regex("""^(?:pic_rogue_|avg_img_rogue_|asp_rl)(\d+)(?:p\d+)?(?:_|$)""")
    }
}

/** Story portraits use several generations of IDs. A number alone is ambiguous
 * (1011_wizard and 1011_purgatory, for example, are different people). */
object StoryPortraits {
    private val identity = Regex("""^(?:avg(?:new)?_(?:char_)?|char_)(\d+_[a-z0-9]+)(?:_|$)""")
    private val aliases = mapOf(
        "003_kaltsn07" to "003_kalts", "003_kaltsn08" to "003_kalts", "003_kaltsn09" to "003_kalts",
        "007_closre" to "4228_closur", "017_homura" to "017_huang", "112_seige" to "112_siege",
        "150_snakekiller" to "150_snakek", "194_rosali" to "194_leto", "240_vanilla" to "240_wyvern",
        "242_mayer" to "242_otter", "249_muesys" to "249_mlyss", "254_shamare" to "254_vodfox",
        "259_jessica" to "235_jesica", "271_arene" to "271_spikes", "274_astesia" to "274_astesi",
        "277_shaw" to "277_sqrrel", "298_sussu" to "298_susuro", "304_hvrain" to "304_zebra",
        "336_scene" to "336_folivo", "343_tsukinogi" to "343_tknogi", "421_laplum" to "421_crow",
        "426_carnli" to "426_billro", "437_mizukisummer" to "437_mizuki", "440_pinecone" to "440_pinecn",
        "474_gladiia" to "474_glady", "482_pallas" to "485_pallas", "496_wdmane" to "496_wildmn",
        "502_yato" to "502_nblade", "1011_purgatory" to "1011_lava2", "1012_skadisp" to "1012_skadi2",
        "1013_spchen" to "1013_chen2", "1049_catap2a" to "1049_catap2", "1502_crowns" to "1502_crosly",
        "1504_cqbw" to "113_cqbw", "4091_ulika2" to "4091_ulika",
    )
    val npcNames = mapOf(
        "011_talula" to "塔露拉", "012_misa" to "米莎", "014_riope" to "Ace", "105_emper" to "大帝",
        "1500_skulsr" to "碎骨", "1505_frstar" to "霜星", "1507_mephisto" to "梅菲斯特",
        "1508_faust" to "浮士德", "2005_weiyw" to "魏彦吾",
    )

    fun identity(stem: String): String? = identity.find(stem)?.groupValues?.get(1)

    fun operatorId(path: String): String? {
        val id = identity(path.substringAfterLast('/').substringBefore('.').lowercase()) ?: return null
        return "char_" + (aliases[id] ?: id)
    }

    /** Prefer a real catalog ID. An older portrait name may describe an alternate form
     * by adding sp to the front or end. Never match the numeric portion alone. */
    fun resolve(stem: String, operators: Map<String, Operator>): String? {
        val token = identity(stem) ?: return null
        operators["char_$token"]?.let { return it.id }
        aliases[token]?.let { operators["char_$it"] }?.let { return it.id }
        val code = token.substringAfter('_')
        val base = code.removePrefix("sp").removeSuffix("sp")
        if (code == base || base.isBlank()) return null
        val id = token.substringBefore('_')
        return operators["char_${id}_${base}2"]?.id
    }

    fun stems(operatorIds: Set<String>): Set<String> {
        val ids = operatorIds.map { it.lowercase().removePrefix("char_") }.toSet()
        return ids + aliases.filterValues { it in ids }.keys
    }
}
