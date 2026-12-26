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
import org.junit.Assert.assertNull
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.merge.TextureReview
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
import org.qaqrevival.amr.library.Pieces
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
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.serialized.SerializedFile
import java.io.File
import java.io.InputStream
import kotlin.io.path.createTempDirectory

/** java.io stand-in for the privileged service. */
internal class LocalFs : GameFs {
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

/** A game folder where what this app writes is owned by its helper (shell) and the rest by the game, as on a phone. */
private class OwnedFs(private val inner: LocalFs = LocalFs()) : GameFs by inner {
    private val ours = HashSet<String>()

    override fun stat(path: String): RemoteEntry? = inner.stat(path)?.copy(owner = if (path in ours) 2000 else GAME)

    override fun writeBytes(path: String, bytes: ByteArray) {
        inner.writeBytes(path, bytes)
        ours += path
    }

    override fun strangers(root: String, owner: Int, limit: Int): List<RemoteEntry> =
        ours.filter { it.startsWith(root) && File(it).isFile }.mapNotNull { stat(it) }.filter { it.owner != owner }

    companion object {
        const val GAME = 10419
    }
}

/**
 * Enable → game update → detect → repair → disable, on a real Arknights bundle.
 * Runs with `-Pamr.bundles=<StreamingAssets/AB/Windows>`.
 */
class EngineFlowTest {
    @Test fun onlyAnOriginalSuppliedByTheApkGetsTheBadge() {
        val dir = createTempDirectory("amr-apk-origin").toFile()
        try {
            val paths = GamePaths(GameServer.OFFICIAL, dir.absolutePath)
            val info = org.qaqrevival.amr.game.AbInfo("chararts/char_002_amiya.ab", "", 1L)
            val apk = File(dir, "game.apk")
            java.util.zip.ZipOutputStream(apk.outputStream()).use {
                it.putNextEntry(java.util.zip.ZipEntry(paths.apkBundlePrefix + info.name))
                it.write(1)
                it.closeEntry()
            }
            val source = org.qaqrevival.amr.game.OriginalSource(LocalFs(), paths, apk.path)
            assertTrue(source.apkOnly(info))
            assertFalse(source.apkOnly(info.copy(name = "other.ab")))
            File(source.persistentPath(info)).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(2)) }
            assertFalse(source.apkOnly(info))
        } finally {
            dir.deleteRecursively()
        }
    }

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
    fun qualityOnlySurvivesSyncAndRestoresExactly() = runBlocking {
        val source = System.getProperty("amr.android")?.let(::File)
        assumeTrue(source != null)
        val original = source!!.readBytes()
        val logical = "skinpack/char_002_amiya.ab"
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        writeGame(paths, logical, original, "v1")
        val local = LocalFs()
        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        // Exercise real serialized layouts without a GLES context. Only feed numerical
        // test values for small pages, leaving unsupported large textures untouched.
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), AppliedStore(File(tmp, "state")),
            OperationLog(File(tmp, "log")), codecProvider = { TextureCodec { tex ->
                if (tex.width > 512) null else IntArray(tex.width * tex.height) { 0xff445566.toInt() }
            } }) { id, _ -> "text$id" }
        fun session() = GameSession(GameServer.OFFICIAL, null, local, GameIndex.parse(File(paths.hotUpdateList).readText()), paths)
        val sync = engine.sync(session(), emptyList(), quality = mapOf(logical to true))
        assertEquals(sync.errors.toString(), listOf(logical), sync.written)
        val record = engine.appliedState(GameServer.OFFICIAL).bundles.getValue(logical)
        assertTrue(record.enhancedPages > 0)
        assertTrue(record.layers.isEmpty())
        val output = BundleFile.read(File(paths.bundle(logical)).readBytes())
        val sf = SerializedFile.read(output.serializedNodes.single().data)
        val textures = sf.objects.filter { it.classId == ClassId.TEXTURE_2D }.map { Textures.extract(sf, it.pathId, output.resourceMap())!! }
        assertTrue(textures.any { it.width == 1024 && it.format == 4 })
        assertTrue(textures.any { it.width == 1024 && it.format == 63 })
        assertEquals(1, engine.sync(session(), emptyList()).unchanged)
        assertEquals(listOf(logical), engine.sync(session(), emptyList(), quality = mapOf(logical to false)).restored)
        assertArrayEquals(original, File(paths.bundle(logical)).readBytes())
        assertTrue(engine.appliedState(GameServer.OFFICIAL).bundles.isEmpty())
    }

    @Test
    fun defaultHdAndNestedExclusionsPreserveTheActiveMod() = runBlocking {
        val input = File(bundles, "skinpack__char_1012_skadi2.ab")
        assumeTrue(bundles != null && input.isFile)
        val bytes = input.readBytes()
        val path = "skinpack/char_1012_skadi2.ab"
        val part = "battle:char_1012_skadi2_boc#4"
        val base = BundleFile.read(bytes)
        val source = BundleContents.read(base)
        val review = TextureReview(source, null, part)
        assertTrue(BundleParts.inspect(bytes)!!.objects.keys.toString(), review.options.isNotEmpty())
        val codec = TextureCodec { tex ->
            Textures.decodeSoftware(tex) ?: if (tex.width <= 1024) IntArray(tex.width * tex.height) { -1 } else null
        }
        val pair = review.load(0, codec)!!
        assertEquals(2, pair.factor)
        assertEquals(pair.before.w * 2, pair.after.w)
        val ids = BundleParts.inspect(bytes)!!.objects.getValue(part)
        val node = base.serializedNodes.single()
        val sf = SerializedFile.read(node.data)
        val obj = sf.objects.first { it.pathId in ids && it.classId == ClassId.TEXTURE_2D }
        val parsed = ParsedObject(sf, obj)
        val ref = StreamRefs.find(parsed.tree!!.root, parsed.value).single { it.size > 0 }
        val payload = base.resourceMap().getValue(ref.nodeName)
        val offset = ref.offset.toInt() + 8
        payload[offset] = (payload[offset].toInt() xor 16).toByte()
        val modBytes = base.write()
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        writeGame(paths, path, bytes, "v1")
        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        val file = ModFile(path.substringAfterLast('/'), path, size = modBytes.size.toLong(), sha1 = Hashes.sha1(modBytes),
            md5 = Hashes.md5(modBytes), platform = 13, delta = listOf(obj.pathId), comparisonVersion = 2)
        library.add(ModInfo("m", "test", file = file, parts = listOf(part)), modBytes)
        library.choose(listOf("m"))
        var policy = ArtworkQuality()
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), AppliedStore(File(tmp, "state")),
            OperationLog(File(tmp, "log")), codecProvider = { codec }, qualityProvider = { policy }) { id, _ -> "text$id" }
        fun session() = GameSession(GameServer.OFFICIAL, null, LocalFs(), GameIndex.parse(File(paths.hotUpdateList).readText()), paths)
        suspend fun sync(): Int {
            val report = engine.sync(session(), library.chosen())
            assertTrue(report.errors.toString(), report.ok)
            val record = engine.appliedState(GameServer.OFFICIAL).bundles.getValue(path)
            assertEquals(listOf("m:${file.sha1}"), record.layers)
            return record.enhancedPages
        }
        val all = sync()
        assertTrue(all >= 2)
        val raw = engine.beforeEnhancement(session(), session().index.resolve(path)!!)!!
        val game = File(paths.bundle(path))
        val rendered = TextureReview(BundleContents.read(BundleFile.read(raw)), BundleContents.read(BundleFile.read(game.readBytes())), part)
        assertTrue(rendered.options.isNotEmpty())
        val installed = rendered.load(0, codec)!!
        assertEquals(pair.after.w, installed.after.w)
        assertArrayEquals(pair.after.data, installed.after.data)
        val one = QualityScope(logical = path, part = part)
        policy = policy.with(one, false)
        val remaining = sync()
        assertTrue(remaining in 1 until all)
        val restricted = game.readBytes()
        val restrictedBundle = BundleFile.read(restricted)
        val selected = Textures.extract(SerializedFile.read(restrictedBundle.serializedNodes.single().data), obj.pathId, restrictedBundle.resourceMap())!!
        assertEquals(payload[offset], selected.data[8])
        policy = policy.with(QualityScope(), false)
        assertEquals(0, sync())
        assertArrayEquals(raw, game.readBytes())
        policy = policy.with(QualityScope(), true)
        assertEquals(remaining, sync())
        assertArrayEquals(restricted, game.readBytes())
        val operator = QualityScope(setOf("char_1012_skadi2"))
        policy = policy.with(operator, false)
        assertEquals(0, sync())
        policy = policy.with(operator, true)
        assertEquals(remaining, sync())
        engine.restoreAll(session())
        assertArrayEquals(bytes, game.readBytes())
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

        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        val delta = BundleMerger.delta(BundleFile.read(older), BundleFile.read(modBytes))
        assertEquals(setOf(texture.pathId), delta.delta)
        library.add(ModInfo(
            id = "m1", name = "测试", importedAt = 1,
            file = ModFile("char_002_amiya.ab", logical, FileKind.BUNDLE, modBytes.size.toLong(), Hashes.sha1(modBytes), Hashes.md5(modBytes), delta = delta.delta.toList(), deltaVersion = "v1"),
            fingerprint = "f",
        ), modBytes)
        library.choose(listOf("m1"))

        val log = OperationLog(File(tmp, "log.txt"))
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), AppliedStore(File(tmp, "state")), log) { id, _ -> "text$id" }
        val fs = LocalFs()
        fun session() = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(gamePaths.hotUpdateList).readText()), gamePaths)

        // 1. Enable.
        val first = engine.sync(session(), library.chosen())
        assertTrue(first.errors.toString(), first.ok)
        assertEquals(listOf(logical), first.written)
        val gameFile = File(gamePaths.bundle(logical))
        val written = gameFile.readBytes()
        assertNotEquals(Hashes.md5(older), Hashes.md5(written))
        assertEquals(Hashes.md5(written), GameIndex.parse(File(gamePaths.hotUpdateList).readText()).resolve(logical)!!.md5)
        assertFalse(engine.check(session(), library.chosen()).needsRepair)

        // 2. The game updates: the new original has three more objects.
        writeGame(gamePaths, logical, source.readBytes(), "v2")
        val report = engine.check(session(), library.chosen())
        assertTrue(report.versionChanged)
        assertEquals(listOf(logical), report.overwritten)

        // 3. Repair lays the mod over the new file.
        val repaired = engine.sync(session(), library.chosen(), force = setOf(logical))
        assertTrue(repaired.errors.toString(), repaired.ok)
        val merged = BundleFile.read(gameFile.readBytes())
        val mergedSf = SerializedFile.read(merged.serializedNodes.single().data)
        assertEquals(sf.objects.size, mergedSf.objects.size)
        assertTrue(dropped.all { id -> mergedSf.objects.any { it.pathId == id } })
        val tex = Textures.extract(mergedSf, texture.pathId, merged.resourceMap())!!
        assertArrayEquals(res.copyOfRange(ref.offset.toInt(), (ref.offset + ref.size).toInt()), tex.data)
        assertFalse(engine.check(session(), library.chosen()).needsRepair)

        // 4. Disable puts the new original back and restores the check list entry.
        library.choose(emptyList(), listOf("m1"))
        val off = engine.sync(session(), library.chosen())
        assertEquals(listOf(logical), off.restored)
        assertArrayEquals(source.readBytes(), gameFile.readBytes())
        assertEquals(Hashes.md5(source.readBytes()), GameIndex.parse(File(gamePaths.hotUpdateList).readText()).resolve(logical)!!.md5)
        assertTrue(engine.appliedState(GameServer.OFFICIAL).bundles.isEmpty())
    }

    /**
     * A pack carries along files the game already has. Such a "mod" is the original byte for
     * byte; it is neither written nor reported as replaced by another tool.
     */
    @Test
    fun aModThatIsTheGamesOwnFileIsLeftAlone() = runBlocking {
        val logical = "avg/characters/avg_npc_962_1.ab"
        val bytes = ByteArray(4096) { (it * 31).toByte() }
        val gamePaths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        writeGame(gamePaths, logical, bytes, "v1")
        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        library.add(ModInfo(id = "m1", name = "整合包", importedAt = 1, file = ModFile(logical.substringAfterLast('/'), logical, FileKind.BUNDLE, bytes.size.toLong(), Hashes.sha1(bytes), Hashes.md5(bytes)), fingerprint = "f"), bytes)
        library.choose(listOf("m1"))
        val backups = BackupStore(File(tmp, "backups"))
        val engine = ApplyEngine(library, backups, AppliedStore(File(tmp, "state")), OperationLog(File(tmp, "log.txt"))) { id, _ -> "text$id" }
        val fs = LocalFs()
        fun session() = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(gamePaths.hotUpdateList).readText()), gamePaths)

        val report = engine.sync(session(), library.chosen())
        assertTrue(report.errors.toString(), report.ok)
        assertTrue(report.skipped.toString(), report.skipped.isEmpty())
        assertTrue(report.written.isEmpty())
        assertEquals(1, report.unchanged)
        assertArrayEquals(bytes, File(gamePaths.bundle(logical)).readBytes())
        // Nothing was replaced, so nothing was backed up, and the mod is known to change nothing.
        assertTrue(backups.entries(GameServer.OFFICIAL).isEmpty())
        assertEquals(emptyList<Long>(), library.get("m1")!!.info.file.delta)
        assertFalse(engine.check(session(), library.chosen()).needsRepair)

        // A mod for a file the game does not have is skipped with the reason, and named by the check.
        val gone = "avg/characters/avg_npc_761_1.ab"
        library.add(ModInfo(id = "m2", name = "整合包", importedAt = 2, file = ModFile("avg_npc_761_1.ab", gone, FileKind.BUNDLE, 1, "s", "m"), fingerprint = "g"))
        library.choose(listOf("m2"))
        val second = engine.sync(session(), library.chosen())
        assertTrue(second.ok)
        assertEquals(1, second.skipped.size)
        val after = engine.check(session(), library.chosen())
        assertEquals(listOf("m2"), after.absent)
        assertFalse(after.needsRepair)
    }

    /**
     * A run that is cut short leaves replaced files without a record. They are owned by this
     * app's helper, not by the game, so they are not taken for originals: the original comes
     * from the backups, and a file no mod wants any more is put back.
     */
    @Test
    fun aReplacedFileWithoutARecordIsNotTakenForAnOriginal() = runBlocking {
        assumeTrue("set -Pamr.bundles to run", bundles != null)
        val source = File(bundles, "skinpack/char_002_amiya.ab")
        assumeTrue(source.isFile)
        val logical = "skinpack/char_002_amiya.ab"
        val original = source.readBytes()
        val current = BundleFile.read(original)
        val sf = SerializedFile.read(current.serializedNodes.single().data)
        val ref = sf.objects.filter { it.classId == ClassId.TEXTURE_2D }
            .firstNotNullOf { o -> ParsedObject(sf, o).let { p -> StreamRefs.find(p.tree!!.root, p.value).firstOrNull { it.size > 0 } } }
        val resources = current.resourceMap().mapValues { it.value.copyOf() }
        val res = resources.getValue(ref.nodeName)
        for (i in 0 until 2048) res[ref.offset.toInt() + i] = (res[ref.offset.toInt() + i].toInt() xor 0x33).toByte()
        val modBytes = BundleFile(current.formatVersion, current.playerVersion, current.engineVersion, current.flags,
            current.nodes.map { if (it.isSerializedFile) BundleNode(it.path, it.flags, it.data) else BundleNode(it.path, it.flags, resources.getValue(it.path)) }.toMutableList(), 2).write()

        val gamePaths = GamePaths(GameServer.OFFICIAL, File(tmp, "storage").absolutePath)
        writeGame(gamePaths, logical, original, "v1")
        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        library.add(ModInfo(id = "m1", name = "测试", importedAt = 1, file = ModFile(logical.substringAfterLast('/'), logical, FileKind.BUNDLE, modBytes.size.toLong(), Hashes.sha1(modBytes), Hashes.md5(modBytes)), fingerprint = "f"), modBytes)
        library.choose(listOf("m1"))
        val backups = BackupStore(File(tmp, "backups"))
        val engine = ApplyEngine(library, backups, AppliedStore(File(tmp, "state")), OperationLog(File(tmp, "log.txt"))) { id, _ -> "text$id" }
        val fs = OwnedFs()
        fun session() = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(gamePaths.hotUpdateList).readText()), gamePaths)
        val gameFile = File(gamePaths.bundle(logical))
        val record = File(tmp, "state/applied-${GameServer.OFFICIAL.packageName}.json")
        val pristine = Hashes.md5(original)

        val first = engine.sync(session(), library.chosen())
        assertEquals(first.errors.toString(), listOf(logical), first.written)
        val output = Hashes.md5(gameFile.readBytes())
        assertNotEquals(pristine, output)

        // The record is lost with the mod still wanted: the replaced file must not become "the original".
        assertTrue(record.delete())
        val again = engine.sync(session(), library.chosen())
        assertTrue(again.errors.toString() + again.skipped, again.ok && again.skipped.isEmpty())
        assertEquals(output, Hashes.md5(gameFile.readBytes()))
        assertEquals(pristine, engine.appliedState(GameServer.OFFICIAL).bundles.getValue(logical).originalMd5)
        assertEquals(listOf(pristine), backups.entries(GameServer.OFFICIAL).map { it.md5 })

        // The record is lost and the mod switched off: the leftover is found by its owner and put back.
        assertTrue(record.delete())
        library.choose(emptyList(), listOf("m1"))
        val swept = engine.sync(session(), library.chosen())
        assertEquals(swept.errors.toString(), listOf(logical), swept.restored)
        assertArrayEquals(original, gameFile.readBytes())
        assertEquals(pristine, GameIndex.parse(File(gamePaths.hotUpdateList).readText()).resolve(logical)!!.md5)
        // The file is still this app's by owner, but known to hold the original: left alone from now on.
        assertTrue(engine.sync(session(), library.chosen()).restored.isEmpty())

        // Switched on again, the put-back original serves as the original.
        library.choose(listOf("m1"))
        val back = engine.sync(session(), library.chosen())
        assertEquals(back.errors.toString() + back.skipped, listOf(logical), back.written)
        assertEquals(output, Hashes.md5(gameFile.readBytes()))
        assertEquals(pristine, engine.appliedState(GameServer.OFFICIAL).bundles.getValue(logical).originalMd5)
    }

    @Test
    fun mixesPartsCutFromTwoModsRebuildsOnAChangeAndRejectsBadParts() = runBlocking {
        val logical = "skinpack/char_377_gdglow.ab"
        val sample = File(bundles, logical)
        assumeTrue(bundles != null && sample.isFile)
        val original = sample.readBytes()
        val groups = BundleParts.inspect(original)!!.objects
        val parts = listOf("art", "battle", "base").map { "${it}:char_377_gdglow_summer#12" }
        val source = BundleFile.read(original)
        val sf = SerializedFile.read(source.serializedNodes.single().data)
        val textures = parts.map { part ->
            val obj = sf.objects.first { it.classId == ClassId.TEXTURE_2D && it.pathId in groups.getValue(part) }
            obj.pathId
        }
        // Both test mods change all three textures. Cut apart, a version writes the one of its part.
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "mix").absolutePath)
        writeGame(paths, logical, original, "one")
        val library = ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json"))
        library.load()
        val versions = HashMap<Pair<String, String>, String>()
        for ((id, marker) in listOf("one" to 17, "two" to 43)) {
            val bundle = BundleFile.read(original)
            val node = bundle.serializedNodes.single()
            val edited = SerializedFile.read(node.data)
            for (pid in textures) {
                val item = edited.objectByPathId(pid)!!
                val parsed = ParsedObject(edited, item)
                val ref = StreamRefs.find(parsed.tree!!.root, parsed.value).firstOrNull { it.size > 0 }
                val data = if (ref == null) parsed.value.getValue("image data") as ByteArray else bundle.resourceMap().getValue(ref.nodeName)
                val offset = ref?.offset?.toInt() ?: 0
                data[offset + 32] = (data[offset + 32].toInt() xor marker).toByte()
                if (ref == null) item.data = parsed.encode()
            }
            node.data = edited.write()
            val bytes = bundle.write()
            val f = ModFile("char_377_gdglow.ab", logical, size = bytes.size.toLong(), sha1 = Hashes.sha1(bytes), md5 = Hashes.md5(bytes), delta = textures)
            val pieces = Pieces.plan(f, trim = false) { BundleParts.inspect(bytes) }
            assertEquals(parts.toSet(), pieces.map { it.parts.single() }.toSet())
            Pieces.cut(ModInfo(id, id, file = f), bytes, pieces) { info, slice -> runBlocking { versions[id to info.parts.single()] = library.add(info, slice).id } }
        }
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), AppliedStore(File(tmp, "records")),
            OperationLog(File(tmp, "log"))) { id, _ -> "text$id" }
        fun session() = GameSession(GameServer.OFFICIAL, null, LocalFs(), GameIndex.parse(File(paths.hotUpdateList).readText()), paths)
        suspend fun choose(one: String, two: String) =
            library.choose(listOf(versions.getValue("one" to one), versions.getValue("two" to two)))
        val game = File(paths.bundle(logical))
        fun verify(markers: List<Int>) {
            val output = BundleFile.read(game.readBytes())
            val file = SerializedFile.read(output.serializedNodes.single().data)
            for ((i, texture) in textures.withIndex()) {
                val initial = Textures.extract(sf, texture, source.resourceMap())!!.data
                val result = Textures.extract(file, texture, output.resourceMap())!!.data
                initial[32] = (initial[32].toInt() xor markers[i]).toByte()
                assertArrayEquals(initial, result)
            }
        }
        choose(parts[0], parts[1])
        val first = engine.sync(session(), library.chosen())
        assertTrue("${first.errors} ${File(tmp, "log").readText()}", first.ok)
        assertEquals(listOf(logical), first.written)
        verify(listOf(17, 43, 0))
        assertEquals(2, engine.appliedState(GameServer.OFFICIAL).bundles.getValue(logical).layers.size)
        choose(parts[1], parts[0])
        assertTrue(engine.check(session(), library.chosen()).needsRepair)
        val swapped = engine.sync(session(), library.chosen(), targets = setOf(logical))
        assertEquals(listOf(logical), swapped.written)
        verify(listOf(43, 17, 0))
        val lastGood = Hashes.md5(game.readBytes())
        val file = library.get(versions.getValue("one" to parts[2]))!!.info
        library.add(file.copy(id = "invalid", parts = listOf("art:missing")), library.fileOf(file).readBytes())
        library.choose(listOf("invalid"))
        val bad = engine.sync(session(), library.chosen())
        assertEquals(setOf(logical), bad.rejected)
        assertEquals(lastGood, Hashes.md5(game.readBytes()))
        engine.restoreAll(session())
        assertArrayEquals(original, game.readBytes())
    }

    private fun writeGame(paths: GamePaths, logical: String, bytes: ByteArray, version: String) {
        File(paths.bundle(logical)).apply { parentFile.mkdirs(); writeBytes(bytes) }
        File(paths.hotUpdateList).writeText(
            """{"versionId":"$version","abInfos":[{"name":"$logical","hash":"x","md5":"${Hashes.md5(bytes)}","totalSize":1,"abSize":${bytes.size},"cid":1}],"manifestName":"0123456789abcdef0123456789abcdef.idx"}""",
        )
    }

    @Test
    fun scopedSwitchKeepsOtherFilesRecordsAndWarnings() = runBlocking {
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "scoped").absolutePath)
        val originals = mapOf("a.ab" to byteArrayOf(1, 2), "b.ab" to byteArrayOf(3, 4), "c.ab" to byteArrayOf(5, 6))
        for ((name, bytes) in originals) File(paths.bundle(name)).apply { parentFile.mkdirs(); writeBytes(bytes) }
        File(paths.hotUpdateList).writeText("""{"versionId":"v1","abInfos":[${originals.entries.joinToString { (name, bytes) -> """{"name":"$name","md5":"${Hashes.md5(bytes)}","abSize":${bytes.size}}""" }}]}""")
        val library = ModLibrary(File(tmp, "library"), File(tmp, "states.json"))
        library.load()
        for ((id, logical, byte) in listOf(Triple("a1", "a.ab", 11), Triple("a2", "a.ab", 12), Triple("b", "b.ab", 13))) {
            val bytes = byteArrayOf(byte.toByte())
            val file = ModFile(logical, logical, FileKind.RAW, 1, Hashes.sha1(bytes), Hashes.md5(bytes))
            library.add(ModInfo(id, id, file = file), bytes)
        }
        library.choose(listOf("a1", "a2", "b"))
        val touched = ArrayList<String>()
        val owned = OwnedFs()
        var fullScans = 0
        val fs = object : GameFs by owned {
            override fun stat(path: String): RemoteEntry? { touched += path; return owned.stat(path) }
            override fun readBytes(path: String): ByteArray { touched += path; return owned.readBytes(path) }
            override fun md5(path: String): String? { touched += path; return owned.md5(path) }
            override fun strangers(root: String, owner: Int, limit: Int): List<RemoteEntry> { fullScans++; return owned.strangers(root, owner, limit) }
        }
        val store = AppliedStore(File(tmp, "applied"))
        val engine = ApplyEngine(library, BackupStore(File(tmp, "backups")), store, OperationLog(File(tmp, "log"))) { id, _ -> "text$id" }
        fun session() = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(paths.hotUpdateList).readText()), paths)
        val initial = engine.sync(session(), library.chosen())
        assertTrue(initial.ok)
        val details = File(tmp, "log").readText()
        assertTrue("originalBytes=2 · modBytes=1" in details)
        assertTrue("objects={RawFile=1}" in details && "enhancedPages=0" in details)
        assertEquals(listOf(library.get("a2")!!.layerKey), engine.appliedState(GameServer.OFFICIAL).bundles.getValue("a.ab").layers)
        val bRecord = engine.appliedState(GameServer.OFFICIAL).bundles.getValue("b.ab")
        // Removing just one layer leaves every still-selected version present.
        // It must be repaired, but not counted as a game overwrite.
        val saved = store.load(GameServer.OFFICIAL)
        val a = saved.bundles.getValue("a.ab")
        store.save(GameServer.OFFICIAL, saved.copy(bundles = saved.bundles + ("a.ab" to a.copy(layers = a.layers + "old:removed"))))
        val checks = mutableListOf<Pair<Int,Int>>()
        val pending = engine.check(session(), library.chosen(), progress = { _, done, total -> checks += done to total })
        assertEquals(0 to 2, checks.first())
        assertEquals(2 to 2, checks.last())
        assertEquals(listOf("a.ab"), pending.selectionChanges)
        assertTrue(pending.overwritten.isEmpty())
        assertTrue(pending.needsRepair)
        val repairs = mutableListOf<String>()
        val repair = engine.sync(session(), library.chosen(), repair = true, progress = { name, done, total ->
            if (name.endsWith(".ab")) {
                repairs += name
                assertEquals(0 to 1, done to total)
            }
        })
        assertEquals(listOf("a.ab"), repairs)
        assertEquals(listOf("a.ab"), repair.written)
        assertEquals(1, repair.unchanged)
        assertEquals(bRecord, store.load(GameServer.OFFICIAL).bundles["b.ab"])
        assertFalse(engine.check(session(), library.chosen()).needsRepair)
        val clean = engine.sync(session(), library.chosen(), repair = true)
        assertEquals(2, clean.unchanged)
        assertTrue(clean.written.isEmpty())
        // A known returned original and an unrelated external change must survive a switch.
        owned.writeBytes(paths.bundle("c.ab"), originals.getValue("c.ab"))
        val stamp = owned.stat(paths.bundle("c.ab"))!!.modified
        store.save(GameServer.OFFICIAL, store.load(GameServer.OFFICIAL).copy(returned = mapOf("c.ab" to stamp)))
        File(paths.bundle("b.ab")).writeBytes(byteArrayOf(33, 34, 35))
        val before = engine.check(session(), library.chosen())
        assertEquals(listOf("b.ab"), before.overwritten)
        library.choose(listOf("a1"))
        touched.clear()
        fullScans = 0
        val steps = ArrayList<String>()
        val report = engine.sync(session(), library.chosen(), targets = setOf("a.ab"), progress = { step, _, _ -> steps += step })
        assertTrue(report.errors.toString(), report.ok)
        assertEquals(setOf("a.ab"), report.targets)
        assertArrayEquals(byteArrayOf(11), File(paths.bundle("a.ab")).readBytes())
        val after = engine.check(session(), library.chosen(), report.targets, before)
        assertEquals(listOf("b.ab"), after.overwritten)
        assertEquals(bRecord, store.load(GameServer.OFFICIAL).bundles["b.ab"])
        assertEquals(stamp, store.load(GameServer.OFFICIAL).returned["c.ab"])
        assertFalse(touched.any { it == paths.bundle("b.ab") || it == paths.bundle("c.ab") })
        assertFalse(steps.contains("b.ab"))
        assertEquals(0, fullScans)
        library.choose(emptyList(), listOf("a1"))
        val restored = engine.sync(session(), library.chosen(), targets = setOf("a.ab"))
        assertEquals(listOf("a.ab"), restored.restored)
        assertArrayEquals(originals.getValue("a.ab"), File(paths.bundle("a.ab")).readBytes())
        // Resource updates still use the full recovery path, even for a single switch.
        val updated = GameSession(GameServer.OFFICIAL, null, fs, GameIndex.parse(File(paths.hotUpdateList).readText().replace("\"v1\"", "\"v2\"")), paths)
        val full = engine.sync(updated, library.chosen(), targets = setOf("a.ab"))
        assertEquals(null, full.targets)
        assertEquals(1, fullScans)
    }

    @Test fun differentlyPackedGameBundleNeedsMatchingRevisionAndOwner() {
        val file = File(bundles, "logos-original.ab")
        assumeTrue(bundles != null && file.isFile)
        val logical = "skinpack/char_4133_logos.ab"
        val paths = GamePaths(GameServer.OFFICIAL, File(tmp, "repacked").absolutePath)
        val bytes = file.readBytes()
        val path = paths.bundle(logical)
        File(path).apply { parentFile.mkdirs(); writeBytes(bytes) }
        fun listing(hash: String, size: Int) = """{"versionId":"1","abInfos":[{"name":"$logical","hash":"$hash","md5":"old","abSize":$size}]}"""
        val fs = OwnedFs()
        val library = ModLibrary(File(tmp,"mods"),File(tmp,"state.json"))
        val engine = ApplyEngine(library, BackupStore(File(tmp,"originals")), AppliedStore(File(tmp,"applied")),
            OperationLog(File(tmp,"test.log"))) { id, _ -> "text$id" }
        fun baseline(hash: String = "same", size: Int = bytes.size): ByteArray? {
            val index = GameIndex.parse(listing("same", bytes.size - 1000), listing(hash, size))
            return engine.pristineOriginal(GameSession(GameServer.OFFICIAL, null, fs, index, paths), index.resolve(logical)!!)
        }
        assertArrayEquals(bytes, baseline())
        assertNull(baseline("other"))
        assertNull(baseline(size = bytes.size - 1))
        fs.writeBytes(path, bytes)
        assertNull(baseline())
    }
}
