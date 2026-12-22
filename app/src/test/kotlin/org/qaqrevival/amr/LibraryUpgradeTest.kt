package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.engine.AppliedBundle
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.AppliedStore
import org.qaqrevival.amr.engine.ApplyEngine
import org.qaqrevival.amr.engine.BackupStore
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.engine.Progress
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.game.GamePaths
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.library.LibrarySpaceException
import org.qaqrevival.amr.library.LibraryUpgrade
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory

/** The library of the version before parts (`library/<id>/mod.json`, one bundle each) becoming one version of a part to a folder. */
class LibraryUpgradeTest {
    private lateinit var tmp: File
    private val root get() = File(tmp, "library")
    private val states get() = File(tmp, "state/mods.json")
    private val quiet = Progress { _, _, _ -> }

    @Before
    fun setUp() {
        tmp = createTempDirectory("amr-upgrade").toFile()
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    /** A new start of the app over what is on disk. */
    private inner class App(free: Long = Long.MAX_VALUE) {
        val library = ModLibrary(root, File(tmp, "state/parts.json"))
        val store = AppliedStore(File(tmp, "state"))
        val log = OperationLog(File(tmp, "log.txt"))
        val backup = File(tmp, "library-backup")
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), store, log, qualityProvider = { ArtworkQuality(enabled = false) }) { id, _ -> "text$id" }
        val upgrade = LibraryUpgrade(library, states, backup, log, engine::rewriteLayers) { free }
        fun chosen() = library.chosen().map { it.info.slots.joinToString("+") { slot -> slot.key } to it.info.name }.toSet()
    }

    private fun old(id: String, logical: String?, bytes: ByteArray, delta: List<Long>?, at: Long = 1, preview: String = "render4_0.webp", path: String = logical ?: "x.ab") {
        val sha1 = Hashes.sha1(bytes)
        File(root, "$id/files/$path").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        File(root, "$id/previews/$preview").apply { parentFile!!.mkdirs(); writeText("picture of $id") }
        File(root, "$id/mod.json").writeText(
            """{"id":"$id","name":"name $id","note":"note $id","importedAt":$at,"batch":"batch","archiveKeys":[{"archive":"a.zip","password":"p"}],"characters":[],
                "files":[{"path":"$path",${if (logical == null) "" else "\"logical\":\"$logical\","}"size":${bytes.size},"sha1":"$sha1","md5":"${Hashes.md5(bytes)}","delta":$delta,"deltaVersion":"v1","replaced":1,"added":0,"origin":"pack/$path"}],
                "previews":["$preview"],"fingerprint":"f"}""",
        )
    }

    private fun switches(vararg on: Pair<String, String>) = states.apply { parentFile!!.mkdirs() }
        .writeText("""{"mods":{${on.joinToString { (id, state) -> "\"$id\":{$state}" }}}}""")

    /** Every file under the library by what is in it. */
    private fun tree(): Map<String, String> = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).invariantSeparatorsPath to Hashes.sha1(it.readBytes()) }

    private fun story(): Map<String, String> {
        val npc = "avg/characters/avg_npc_083.ab"
        old("low", npc, byteArrayOf(1), listOf(1, 2))
        old("top", npc, byteArrayOf(2), listOf(1, 2), preview = "image0.webp")
        old("off", npc, byteArrayOf(3), listOf(1))
        old("same", npc, byteArrayOf(4), emptyList())
        old("voice", "audio/sound_beta_2/voice_cn/char_002_amiya.ab", byteArrayOf(5), null)
        old("lost", null, byteArrayOf(6), null, path = "unknown.ab")
        switches(
            "low" to "\"enabled\":true,\"priority\":1", "top" to "\"enabled\":true,\"priority\":2", "same" to "\"enabled\":true,\"priority\":3,\"kept\":true",
            "voice" to "\"enabled\":true,\"priority\":0", "off" to "\"enabled\":false,\"priority\":9",
        )
        return tree()
    }

    @Test
    fun whatIsNotCutIsMovedAndWhatShowedStaysInUse() = runBlocking {
        val before = story()
        val app = App()
        app.library.load(ready = false)
        assertTrue(app.upgrade.needed)
        app.store.save(GameServer.OFFICIAL, AppliedState(bundles = mapOf("avg/characters/avg_npc_083.ab" to
            AppliedBundle("avg/characters/avg_npc_083.ab", "x", "o", 1, outputMd5 = "m", outputSize = 1, layers = listOf("low:${Hashes.sha1(byteArrayOf(1))}", "top:${Hashes.sha1(byteArrayOf(2))}"), versionId = "v1", appliedAt = 1))))
        assertEquals(6, app.upgrade.run(quiet))

        assertTrue(File(root, "npcs/avg_npc_083/story-avg_npc_083/top/avg_npc_083.ab").isFile)
        assertTrue(File(root, "operators/char_002_amiya/voice_cn/voice/char_002_amiya.ab").isFile)
        assertTrue(File(root, "other/unknown/unknown.ab/lost/unknown.ab").isFile)
        assertEquals(setOf("top", "voice"), app.library.chosen().map { it.id }.toSet())
        val top = app.library.get("top")!!.info
        assertEquals(listOf("name top", "note top", "batch", "p"), listOf(top.name, top.note, top.batch, top.archiveKeys.single().password))
        assertEquals("picture of top", app.library.previewOf("top", top.previews.single()).readText())
        assertTrue(app.library.get("same")!!.kept)
        // The file that showed is the one the record names, so the game's file is right as it is.
        assertEquals(listOf(app.library.get("top")!!.layerKey), app.store.load(GameServer.OFFICIAL).bundles.values.single().layers)
        // Moved files take nothing in the backup, which holds the old records only.
        assertTrue(app.backup.walk().filter { it.isFile }.none { it.extension == "ab" })
        assertFalse(states.exists())
        assertFalse(App().upgrade.needed)

        val switched = "restored switches"
        assertEquals(switched, 6, App().run { library.load(); upgrade.restore(quiet) })
        assertEquals(before, tree())
        assertEquals(0L, app.upgrade.size())
        assertTrue(App().upgrade.needed)
        assertEquals(setOf("top", "voice"), App().run { library.load(false); upgrade.run(quiet); library.chosen().map { it.id }.toSet() })
    }

    @Test
    fun stoppedAnywhereItIsTakenUpAgain() = runBlocking {
        story()
        for (stop in 1..5) {
            val app = App()
            app.library.load(ready = false)
            // Each start gets one mod further and is killed.
            assertTrue(runCatching { app.upgrade.run { _, done, total -> if (done == 1 && total > 1) throw IOException("killed") } }.isFailure)
            assertFalse(app.library.loaded.value)
        }
        val app = App()
        app.library.load(ready = false)
        assertEquals(6, app.upgrade.run(quiet))
        assertEquals(setOf("top", "voice"), app.library.chosen().map { it.id }.toSet())
        assertTrue(app.library.loaded.value)
    }

    /** `-Pamr.cuts=<folder>` with `<id>.json` (the old record), `<id>.ab` and `<id>.original.ab` from a real library. */
    @Test
    fun realBundlesAreCutKeepTheGameAsItIsAndComeBackWhole() = runBlocking {
        val samples = System.getProperty("amr.cuts")?.let(::File)?.takeIf { it.isDirectory }
        assumeTrue(samples != null)
        val ids = samples!!.list()!!.filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sorted()
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        val versions = ArrayList<String>()
        val records = HashMap<String, AppliedBundle>()
        val used = HashSet<String>()
        val backups = BackupStore(File(tmp, "backups"))
        for (id in ids) {
            val record = AppJson.parseToJsonElement(File(samples, "$id.json").readText()) as JsonObject
            val file = record.getValue("files").jsonArray.single().jsonObject
            fun text(key: String) = file.getValue(key).jsonPrimitive.content
            File(samples, "$id.ab").copyTo(File(root, "$id/files/${text("path")}"))
            File(root, "$id/mod.json").writeText(File(samples, "$id.json").readText())
            val logical = text("logical")
            if (!used.add(logical.lowercase())) continue
            // The game as the older app left it: the whole bundle laid over the original.
            val original = File(samples, "$id.original.ab").readBytes()
            val delta = file.getValue("delta").jsonArray.map { it.jsonPrimitive.long }.toSet()
            val output = BundleMerger.merge(BundleFile.read(original), listOf(MergeLayer(id, BundleFile.read(File(samples, "$id.ab").readBytes()), delta))).bytes!!
            backups.save(GameServer.OFFICIAL, logical, logical, "v1", original)
            val target = File(paths.bundle(logical)).apply { parentFile!!.mkdirs(); writeBytes(output) }
            versions += """{"name":"$logical","md5":"${Hashes.md5(output)}","abSize":${output.size}}"""
            records[logical.lowercase()] = AppliedBundle(logical, logical, Hashes.md5(original), original.size.toLong(), outputMd5 = Hashes.md5(output), outputSize = output.size.toLong(),
                outputModified = target.lastModified(), layers = listOf("$id:${text("sha1")}"), versionId = "v1", appliedAt = 1)
        }
        File(paths.hotUpdateList).apply { parentFile!!.mkdirs() }.writeText("""{"versionId":"v1","abInfos":[${versions.joinToString()}]}""")
        val on = records.values.map { it.layers.single().substringBefore(':') }
        switches(*on.map { it to "\"enabled\":true,\"priority\":1" }.toTypedArray())
        val before = tree()
        App().store.save(GameServer.OFFICIAL, AppliedState(versionId = "v1", bundles = records))

        // Too little space stops it before anything is touched.
        val full = runCatching { App(free = 600L * 1024 * 1024).run { library.load(false); upgrade.run(quiet) } }.exceptionOrNull()
        assertTrue("$full", full is LibrarySpaceException)
        assertEquals(before, tree())

        // Killed after the first few, with one bundle half cut.
        val stopped = App()
        stopped.library.load(ready = false)
        assertTrue(runCatching { stopped.upgrade.run { _, done, _ -> if (done == 4) throw IOException("killed") } }.isFailure)
        val half = root.walk().first { it.name == "version.json" && "\"cut\":true" in it.readText().replace(" ", "") }.parentFile!!
        val app = App()
        app.library.load(ready = false)
        val count = app.upgrade.run(quiet)
        assertTrue("$count of ${ids.size}", count > ids.size)
        assertTrue(File(half, "version.json").isFile)
        println("UPGRADE|${ids.size} bundles|$count versions|library ${root.walk().filter { it.isFile }.sumOf { it.length() }}|backup ${app.upgrade.size()}")
        for (id in on) {
            val parts = app.library.mods.value.filter { it.id == id || it.info.from?.sha1 == File(samples, "$id.ab").let { f -> Hashes.sha1(f.readBytes()) } }
            assertTrue(id, parts.isNotEmpty() && parts.all { it.inUse || it.info.changesNothing })
        }

        // Nothing in the game has to be written again...
        fun session() = GameSession(GameServer.OFFICIAL, null, LocalFs(), GameIndex.parse(File(paths.hotUpdateList).readText()), paths)
        val renamed = app.store.load(GameServer.OFFICIAL).bundles
        assertTrue(renamed.all { (key, bundle) -> bundle.layers != records.getValue(key).layers || app.library.get(bundle.layers.single().substringBefore(':')) != null })
        val wanted = app.library.chosen().groupBy { it.info.file.logical!!.lowercase() }
        for ((key, bundle) in renamed) assertEquals(key, wanted.getValue(key).map { it.layerKey }, bundle.layers)
        val sync = app.engine.sync(session(), app.library.chosen())
        assertEquals(sync.errors.toString() + sync.written, records.size, sync.unchanged)
        // ...and when it is, the parts put together give the file the whole bundles gave.
        val rebuilt = app.engine.sync(session(), app.library.chosen(), force = records.values.map { it.logical }.toSet())
        assertTrue(rebuilt.errors.toString(), rebuilt.ok)
        val same = records.values.count { Hashes.md5(File(paths.bundle(it.logical)).readBytes()) == it.outputMd5 }
        println("REBUILT|${records.size}|same $same")
        assertTrue("$same of ${records.size}", same >= records.size * 9 / 10)
        // The old library comes back byte for byte.
        val again = App()
        again.library.load()
        assertEquals(ids.size, again.upgrade.restore(quiet))
        assertEquals(before, tree())
        assertEquals(0L, again.upgrade.size())
    }
}
