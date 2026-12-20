package org.qaqrevival.amr.catalog

import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Only fields used by the browser are cached. A table is replaced as a unit, so removed
 * records, including old character forms and renamed scripts, cannot survive an update. */
@Serializable
internal data class GameTable(
    val names: Map<String, String> = emptyMap(),
    val scripts: Map<String, String> = emptyMap(),
    val variants: Map<String, String> = emptyMap(),
    val characters: List<Operator> = emptyList(),
    val skins: Map<String, List<Skin>> = emptyMap(),
    val forms: Map<String, List<String>> = emptyMap(),
    val backgrounds: Map<String, String> = emptyMap(),
    val themes: Map<String, String> = emptyMap(),
    val cards: Map<String, String> = emptyMap(),
)

/** Torappu data tables are FlatBuffers after a 128-byte prefix. Field numbers are
 * layout slots, independent of the content IDs, language and release date. */
private class Table(private val data: ByteBuffer, private val position: Int) {
    private fun field(slot: Int): Int {
        val v = position - data.getInt(position)
        val offset = 4 + slot * 2
        if (offset >= (data.getShort(v).toInt() and 0xffff)) return 0
        val delta = data.getShort(v + offset).toInt() and 0xffff
        return if (delta == 0) 0 else position + delta
    }

    private fun target(slot: Int): Int {
        val p = field(slot)
        return if (p == 0) 0 else p + data.getInt(p)
    }

    private fun text(p: Int): String {
        if (p == 0) return ""
        val size = data.getInt(p)
        require(size in 0..(data.limit() - p - 4))
        return String(data.array(), data.arrayOffset() + p + 4, size, Charsets.UTF_8)
    }

    fun string(slot: Int): String = text(target(slot))
    fun int(slot: Int): Int = field(slot).let { if (it == 0) 0 else data.getInt(it) }
    fun flag(slot: Int): Boolean = field(slot).let { it != 0 && data.get(it).toInt() != 0 }
    fun child(slot: Int): Table? = target(slot).takeIf { it != 0 }?.let { Table(data, it) }

    private fun vector(slot: Int): Sequence<Int> {
        val v = target(slot)
        if (v == 0) return emptySequence()
        val count = data.getInt(v)
        require(count in 0..((data.limit() - v - 4) / 4))
        return (0 until count).asSequence().map { i ->
            val p = v + 4 + i * 4
            p + data.getInt(p)
        }
    }

    fun strings(slot: Int) = vector(slot).map(::text).toList()
    fun rows(slot: Int) = vector(slot).map { Table(data, it) }
    fun entries(slot: Int) = rows(slot).mapNotNull { item -> item.child(1)?.let { item.string(0).lowercase() to it } }
}

internal object GameTables {
    private val professions = mapOf(
        1 to "WARRIOR", 2 to "SNIPER", 4 to "TANK", 8 to "MEDIC", 16 to "SUPPORT",
        32 to "CASTER", 64 to "SPECIAL", 512 to "PIONEER",
    )
    private val operatorId = Regex("""char_\d+_[a-z0-9]+""")
    private val tableName = Regex(
        """^(story_review_table|roguelike_topic_table|character_table|skin_table|char_patch_table|stage_table|building_data|activity_table|display_meta_table|enemy_handbook_table|audio_data)(?:[._]?[a-f0-9]{6})?$""",
    )

    fun name(path: String): String? =
        tableName.matchEntire(path.substringAfterLast('/').lowercase().removeSuffix(".bytes"))?.groupValues?.get(1)

    fun read(name: String, bytes: ByteArray, start: Int, length: Int): GameTable {
        val data = ByteBuffer.wrap(bytes, start + 128, length - 128).slice().order(ByteOrder.LITTLE_ENDIAN)
        val root = Table(data, data.getInt(0))
        return when (name) {
            "character_table" -> {
                val operators = root.entries(0).mapNotNull { (id, c) ->
                    if (!operatorId.matches(id)) return@mapNotNull null
                    // Reserve operators and the squad lent in the story cannot be obtained, but they
                    // have artwork and models like any other. Summons and devices have no class.
                    val profession = professions[c.int(26)] ?: return@mapNotNull null
                    Operator(id, c.string(0).ifBlank { id }, c.string(16), c.int(25) + 1, profession, c.string(27))
                }.sortedWith(compareBy({ -it.rarity }, { it.id })).toList()
                require(operators.isNotEmpty())
                val summons = root.entries(0).filter { it.first.startsWith("token_") || it.first.startsWith("trap_") }
                    .associate { (id, row) -> id to row.string(0) }
                GameTable(characters = operators, names = summons)
            }
            "stage_table" -> GameTable(names = buildMap {
                for ((key, row) in root.entries(0)) {
                    val title = listOf(row.string(8), row.string(9)).filter { it.isNotBlank() }.joinToString(" · ")
                    val level = row.string(6).lowercase().removeSuffix(".json")
                    if (title.isNotBlank() && level.isNotEmpty()) {
                        putIfAbsent(level, title)
                        putIfAbsent(key, title)
                    }
                }
            })
            "activity_table" -> GameTable(names = root.entries(0).associate { (id, row) -> id to row.string(3) })
            "building_data" -> {
                val custom = root.child(64)
                GameTable(names = buildMap {
                    if (custom != null) for ((slot, field) in listOf(0 to 2, 1 to 3, 2 to 2)) {
                        for ((id, row) in custom.entries(slot)) put(id, row.string(field))
                    }
                })
            }
            "skin_table" -> {
                val skins = root.entries(0).map { it.second }.filter { operatorId.matches(it.string(1)) }.groupBy({ it.string(1) }) { s ->
                    val display = s.child(19)
                    Skin(s.string(0), display?.string(0).orEmpty(), display?.string(7).orEmpty(),
                        s.string(3), s.string(5), s.string(9), s.string(7), s.string(13))
                }
                require(skins.isNotEmpty())
                GameTable(skins = skins.mapValues { (_, list) -> list.sortedWith(compareBy({ !it.isDefault }, { it.id })) })
            }
            "char_patch_table" -> GameTable(forms = root.entries(0).associate { (id, row) -> id to row.strings(0) })
            "story_review_table" -> {
                val names = mutableMapOf<String, String>()
                val scripts = mutableMapOf<String, String>()
                for ((id, group) in root.entries(0)) {
                    val title = group.string(1)
                    if (title.isBlank()) continue
                    names[id] = title
                    for (part in group.rows(16)) {
                        val key = part.string(11).lowercase().removeSuffix(".txt")
                        if (key.isNotBlank()) scripts[key] = id
                    }
                }
                require(names.isNotEmpty() && scripts.isNotEmpty())
                GameTable(names = names, scripts = scripts)
            }
            "roguelike_topic_table" -> GameTable(names = root.entries(0).associate { (id, topic) -> id to topic.string(1) })
            "display_meta_table" -> {
                val home = root.child(1)
                GameTable(
                    backgrounds = home?.rows(2)?.associate { it.string(0) to it.string(5) }.orEmpty(),
                    themes = home?.rows(4)?.associate { it.string(0) to it.string(5) }.orEmpty(),
                    cards = root.child(2)?.entries(2)?.associate { (id, skin) -> id to skin.string(1) }.orEmpty(),
                    variants = root.entries(6).associate { (path, row) -> path to row.string(2).lowercase() },
                )
            }
            "enemy_handbook_table" -> GameTable(names = root.entries(1).associate { (id, enemy) -> id to enemy.string(4) })
            "audio_data" -> {
                val titles = root.rows(5).associate { it.string(2) to it.string(1) }
                GameTable(names = buildMap {
                    for (bank in root.rows(0)) {
                        val title = titles[bank.string(6)]?.takeIf(String::isNotBlank) ?: continue
                        for (slot in 0..1) {
                            val key = bank.string(slot).substringAfterLast('/').lowercase().removeSuffix("_intro").removeSuffix("_loop")
                            if (key.isNotBlank()) put(key, title)
                        }
                    }
                })
            }
            else -> error("Unknown game table $name")
        }
    }
}
