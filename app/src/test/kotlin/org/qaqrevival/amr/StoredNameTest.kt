package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.game.CheckLists
import org.qaqrevival.amr.game.GameIndex

/**
 * A bundle downloaded before names carried a content tag keeps its old file name, while
 * `hot_update_list.json` already lists it with the tag. Taken from a client on 26-12-04.
 */
class StoredNameTest {
    private val hot = """{"versionId":"v","abInfos":[
        {"name":"avg/characters/avg_npc_962_1.9dee9c.ab","md5":"76f8","abSize":128686},
        {"name":"audio/sound_beta_2/voice_cn/char_003_kalts.a94f9a.ab","md5":"7407","abSize":1696818},
        {"name":"chararts/char_003_kalts.ab","md5":"dcfe","abSize":2128317}]}"""
    private val persistent = """{"abInfos":[
        {"name":"avg/characters/avg_npc_962_1.ab","md5":"76f8","abSize":128686},
        {"name":"chararts/char_003_kalts.ab","md5":"dcfe","abSize":2128317}]}"""

    @Test
    fun bundlesAreFoundUnderTheNameTheyAreStoredUnder() {
        val index = GameIndex.parse(hot, persistent)
        val old = index.resolve("avg/characters/avg_npc_962_1.ab")!!
        assertEquals("avg/characters/avg_npc_962_1.9dee9c.ab", old.name)
        assertEquals("avg/characters/avg_npc_962_1.ab", old.stored)
        // Not in the persistent list: stored under the listed name.
        assertEquals("audio/sound_beta_2/voice_cn/char_003_kalts.a94f9a.ab", index.resolve("audio/sound_beta_2/voice_cn/char_003_kalts.ab")!!.stored)
        assertEquals("chararts/char_003_kalts.ab", index.resolve("chararts/char_003_kalts.ab")!!.stored)
        // Without the persistent list nothing changes.
        assertEquals("avg/characters/avg_npc_962_1.9dee9c.ab", GameIndex.parse(hot).resolve("avg/characters/avg_npc_962_1.ab")!!.stored)
    }

    @Test
    fun onlyTheMatchingRevisionUsesStoredSizeAndIncompleteListsRemainReadable() {
        val hot = """{"abInfos":[{"name":"chararts/amiya.abcdef.ab","md5":"new","hash":"v","abSize":100},
            {"name":"s.bin","abSize":2},{"name":"m.idx","abSize":3}],"manifestName":"m.idx","extra":[{"x":1}]}"""
        val old = """{"abInfos":[{"name":"chararts/amiya.ab","md5":"old","hash":"v","abSize":88}]}"""
        val index = GameIndex.parse(hot, old)
        assertEquals(setOf("s.bin", "m.idx"), index.dataFiles.keys)
        val row = index.resolve("chararts/amiya.ab")!!
        assertEquals(100L, row.size)
        assertEquals(88L, row.sameRevisionSize)
        assertEquals("old", row.storedMd5)
        val changed = GameIndex.parse(hot, old.replace("\"v\"", "\"older\"")).resolve("chararts/amiya.ab")!!
        assertEquals(null, changed.sameRevisionSize)
        val mixed = GameIndex.parse("""{"abInfos":[null,42,{"name":"a.ab","abSize":"unknown"}]}""", "{")
        assertEquals(0L, mixed.resolve("a.ab")!!.size)
    }

    @Test
    fun bothListsArePatchedWhateverTheyCallTheBundle() {
        val changes = mapOf("avg/characters/avg_npc_962_1.ab" to ("new" to 99L))
        val (hotPatched, hotCount) = CheckLists.patchText(hot, changes)
        val (persistentPatched, persistentCount) = CheckLists.patchText(persistent, changes)
        assertEquals(1, hotCount)
        assertEquals(1, persistentCount)
        assertEquals("new", GameIndex.parse(hotPatched).resolve("avg/characters/avg_npc_962_1.ab")!!.md5)
        assertEquals(true, persistentPatched.contains(""""md5":"new""""))
        // The names themselves are left as they were.
        assertEquals(true, persistentPatched.contains("avg/characters/avg_npc_962_1.ab") && hotPatched.contains("avg_npc_962_1.9dee9c.ab"))
    }
}
