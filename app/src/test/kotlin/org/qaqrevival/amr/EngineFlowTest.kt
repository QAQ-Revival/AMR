package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.engine.AppliedStore
import org.qaqrevival.amr.engine.ApplyEngine
import org.qaqrevival.amr.engine.BackupStore
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.game.CheckLists
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.game.GamePaths
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.assets.StreamRefs
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.serialized.SerializedFile
import java.io.File
import java.io.InputStream
import kotlin.io.path.createTempDirectory

/** java.io stand-in for the privileged service. */
private class LocalFs : GameFs {
    override fun stat(path: String): RemoteEntry? {
        val f = File(path)
        return if (!f.exists()) null else RemoteEntry(f.name, path, f.isDirectory, f.length(), f.lastModified())
    }

    override fun readBytes(path: String) = File(path).readBytes()
    override fun writeBytes(path: String, bytes: ByteArray) {
        File(path).parentFile?.mkdirs()
        File(path).writeBytes(bytes)
    }

    override fun md5(path: String) = File(path).takeIf { it.isFile }?.let { Hashes.md5(it.readBytes()) }
    override fun delete(path: String, recursive: Boolean) = File(path).let { if (recursive) it.deleteRecursively() else it.delete() }
    override fun isRunning(packageName: String) = false
    override fun forceStop(packageName: String) = true
    override fun find(root: String, suffixes: List<String>, maxDepth: Int, limit: Int) = emptyList<RemoteEntry>()
    override fun <T> read(path: String, block: (InputStream) -> T): T = File(path).inputStream().use(block)
}

/**
 * Enable → game update → detect → repair → disable, on a real Arknights bundle.
 * Runs with `-Pamr.bundles=<StreamingAssets/AB/Windows>`.
 */
class EngineFlowTest {
    private lateinit var tmp: File
    private val bundles = System.getProperty("amr.bundles")?.let(::File)?.takeIf { it.isDirectory }

    @Before
    fun setUp() {
        tmp = createTempDirectory("amr-engine").toFile()
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    @Test
    fun checkListPatchKeepsOtherFields() {
        val text = """{"versionId":"v1","abInfos":[{"name":"a/b.ab","hash":"h","md5":"old","totalSize":1,"abSize":2,"cid":3},{"name":"c.ab","md5":"x","abSize":5}],"manifestName":"m.idx"}"""
        val (patched, count) = CheckLists.patchText(text, mapOf("a/b.ab" to ("new" to 99L)))
        assertEquals(1, count)
        val index = GameIndex.parse(patched)
        assertEquals("new", index.resolve("a/b.ab")!!.md5)
        assertEquals(99L, index.resolve("a/b.ab")!!.size)
        assertEquals("x", index.resolve("c.ab")!!.md5)
        assertTrue(patched.contains("\"hash\":\"h\"") && patched.contains("\"cid\":3"))
    }

    @Test
    fun logicalPathsIgnoreContentTags() {
        val index = GameIndex.parse("""{"versionId":"v","abInfos":[{"name":"avg/characters/avg_4178_alanna_1.fb6d92.ab","md5":"m","abSize":1},{"name":"chararts/char_002_amiya.ab","md5":"a","abSize":1},{"name":"skinpack/char_002_amiya.ab","md5":"b","abSize":1}]}""")
        assertEquals("avg/characters/avg_4178_alanna_1.fb6d92.ab", index.resolve("avg/characters/avg_4178_alanna_1.ab")!!.name)
        assertEquals("avg/characters/avg_4178_alanna_1.fb6d92.ab", index.match("MyMod/characters/avg_4178_alanna_1.123abc.ab")!!.name)
        assertEquals("skinpack/char_002_amiya.ab", index.match("Pack/skinpack/char_002_amiya.ab")!!.name)
        assertEquals(null, index.match("char_002_amiya.ab"))
    }

    @Test
    fun enableUpdateRepairDisable() = runBlocking {
        assumeTrue("set -Pamr.bundles to run", bundles != null)
        val source = File(bundles, "skinpack/char_002_amiya.ab")
        assumeTrue(source.isFile)
        val logical = "skinpack/char_002_amiya.ab"

        // Build an "older" original (missing three objects) and a mod made from it.
        val current = BundleFile.read(source.readBytes())
        val sfNode = current.serializedNodes.single()
        val olderSf = SerializedFile.read(sfNode.data)
        val dropped = olderSf.objects.filter { it.classId != ClassId.ASSET_BUNDLE && it.classId != ClassId.TEXTURE_2D }.takeLast(3).map { it.pathId }.toSet()
        olderSf.objects.removeAll { it.pathId in dropped }
        val older = BundleFile(current.formatVersion, current.playerVersion, current.engineVersion, current.flags,
            current.nodes.map { if (it.isSerializedFile) BundleNode(it.path, it.flags, olderSf.write()) else BundleNode(it.path, it.flags, it.data) }.toMutableList(), 2).write()

        val sf = SerializedFile.read(sfNode.data)
        val texture = sf.objects.first { o ->
            o.classId == ClassId.TEXTURE_2D && ParsedObject(sf, o).let { p -> StreamRefs.find(p.tree!!.root, p.value).any { it.size > 0 } }
        }
        val ref = ParsedObject(sf, texture).let { p -> StreamRefs.find(p.tree!!.root, p.value).first { it.size > 0 } }
        val modResources = current.resourceMap().mapValues { it.value.copyOf() }
        val res = modResources.getValue(ref.nodeName)
        for (i in 0 until 2048) res[ref.offset.toInt() + i] = (res[ref.offset.toInt() + i].toInt() xor 0x33).toByte()
        val olderBundle = BundleFile.read(older)
        val modBytes = BundleFile(current.formatVersion, current.playerVersion, current.engineVersion, current.flags,
            olderBundle.nodes.map { if (it.isSerializedFile) BundleNode(it.path, it.flags, it.data) else BundleNode(it.path, it.flags, modResources.getValue(it.path)) }.toMutableList(), 2).write()

        // Game folder at the older version.
        val gamePaths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        writeGame(gamePaths, logical, older, "v1")

        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/mods.json"))
        library.load()
        val delta = BundleMerger.delta(BundleFile.read(older), BundleFile.read(modBytes))
        assertEquals(setOf(texture.pathId), delta.delta)
        val modFile = File(library.dir("m1"), "files/$logical").apply { parentFile.mkdirs(); writeBytes(modBytes) }
        library.save(ModInfo(
            id = "m1", name = "测试", importedAt = 1,
            files = listOf(ModFile(logical, logical, FileKind.BUNDLE, modFile.length(), Hashes.sha1(modBytes), Hashes.md5(modBytes), delta = delta.delta.toList(), deltaVersion = "v1")),
            fingerprint = "f",
        ))
        library.setStates(mapOf("m1" to { s -> s.copy(enabled = true) }))

        val log = OperationLog(File(tmp, "log.txt"))
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), AppliedStore(File(tmp, "state")), log) { id, _ -> "text$id" }
        val fs = LocalFs()
        fun session() = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(gamePaths.hotUpdateList).readText()), gamePaths)

        // 1. Enable.
        val first = engine.sync(session(), library.enabledInOrder())
        assertTrue(first.errors.toString(), first.ok)
        assertEquals(listOf(logical), first.written)
        val gameFile = File(gamePaths.bundle(logical))
        val written = gameFile.readBytes()
        assertNotEquals(Hashes.md5(older), Hashes.md5(written))
        assertEquals(Hashes.md5(written), GameIndex.parse(File(gamePaths.hotUpdateList).readText()).resolve(logical)!!.md5)
        assertFalse(engine.check(session(), library.enabledInOrder()).needsRepair)

        // 2. The game updates: the new original has three more objects.
        writeGame(gamePaths, logical, source.readBytes(), "v2")
        val report = engine.check(session(), library.enabledInOrder())
        assertTrue(report.versionChanged)
        assertEquals(listOf(logical), report.overwritten)

        // 3. Repair lays the mod over the new file.
        val repaired = engine.sync(session(), library.enabledInOrder(), force = setOf(logical))
        assertTrue(repaired.errors.toString(), repaired.ok)
        val merged = BundleFile.read(gameFile.readBytes())
        val mergedSf = SerializedFile.read(merged.serializedNodes.single().data)
        assertEquals(sf.objects.size, mergedSf.objects.size)
        assertTrue(dropped.all { id -> mergedSf.objects.any { it.pathId == id } })
        val tex = Textures.extract(mergedSf, texture.pathId, merged.resourceMap())!!
        assertArrayEquals(res.copyOfRange(ref.offset.toInt(), (ref.offset + ref.size).toInt()), tex.data)
        assertFalse(engine.check(session(), library.enabledInOrder()).needsRepair)

        // 4. Disable puts the new original back and restores the check list entry.
        library.setStates(mapOf("m1" to { s -> s.copy(enabled = false) }))
        val off = engine.sync(session(), library.enabledInOrder())
        assertEquals(listOf(logical), off.restored)
        assertArrayEquals(source.readBytes(), gameFile.readBytes())
        assertEquals(Hashes.md5(source.readBytes()), GameIndex.parse(File(gamePaths.hotUpdateList).readText()).resolve(logical)!!.md5)
        assertTrue(engine.appliedState(GameServer.OFFICIAL).bundles.isEmpty())
    }

    private fun writeGame(paths: GamePaths, logical: String, bytes: ByteArray, version: String) {
        File(paths.bundle(logical)).apply { parentFile.mkdirs(); writeBytes(bytes) }
        File(paths.hotUpdateList).writeText(
            """{"versionId":"$version","abInfos":[{"name":"$logical","hash":"x","md5":"${Hashes.md5(bytes)}","totalSize":1,"abSize":${bytes.size},"cid":1}],"manifestName":"0123456789abcdef0123456789abcdef.idx"}""",
        )
    }
}
