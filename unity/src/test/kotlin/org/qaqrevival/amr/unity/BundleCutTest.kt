package org.qaqrevival.amr.unity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.unity.merge.MergeLayer
import org.qaqrevival.amr.unity.serialized.SerializedFile
import java.io.File

/** Mods taken from a real library, each with the game's file it was made for. */
class BundleCutTest {
    @Test
    fun aCutGivesWhatTheWholeBundleGivesForItsParts() {
        val dir = System.getProperty("amr.cuts")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        var cuts = 0
        val problems = ArrayList<String>()
        for (original in dir!!.listFiles()!!.filter { it.name.endsWith(".original.ab") }.sorted()) {
            val name = original.name.removeSuffix(".original.ab")
            val mod = File(dir, "$name.ab").readBytes()
            val base = original.readBytes()
            val record = Json.parseToJsonElement(File(dir, "$name.json").readText()).jsonObject.getValue("files").jsonArray.single().jsonObject
            val delta = record.getValue("delta").jsonArray.map { it.jsonPrimitive.long }.toSet()
            val cutter = BundleMerger.Cutter(BundleFile.read(mod))
            val groups = cutter.parts.groups(delta)
            println("FILE|$name|${record.getValue("logical").jsonPrimitive.content}|parts=${cutter.parts.objects.size}|groups=${groups.size}" +
                "|linked=${groups.filter { it.keys.size > 1 }.map { it.keys }}|loose=${cutter.parts.loose(delta).size}|added=${record["added"]}")
            for (group in groups) {
                val whole = runCatching { merge(base, mod, group.delta, group.keys) }
                val cut = runCatching { cutter.cut(group.keys) }
                val result = cut.mapCatching { merge(base, it, group.delta, group.keys) }
                cuts++
                val line = "CUT|$name|${group.keys}|${mod.size}->${cut.getOrNull()?.size}|"
                when {
                    whole.isFailure && result.isFailure -> println(line + "both refuse: ${whole.exceptionOrNull()?.message} / ${result.exceptionOrNull()?.message}")
                    whole.isFailure != result.isFailure || !whole.getOrThrow().contentEquals(result.getOrThrow()) -> {
                        println(line + "DIFFERENT ${whole.exceptionOrNull()} / ${result.exceptionOrNull()}")
                        problems += line
                    }
                    else -> println(line + "same ${whole.getOrThrow()!!.size}")
                }
            }
            // All cuts together are the whole mod, when parts are all it changes.
            if (groups.size > 1 && cutter.parts.loose(delta).isEmpty()) {
                val together = runCatching { merge(base, groups.map { MergeLayer(it.keys.first(), BundleFile.read(cutter.cut(it.keys)), it.delta, it.keys) }) }
                val whole = runCatching { merge(base, listOf(MergeLayer("mod", BundleFile.read(mod), delta))) }
                val verdict = when {
                    together.isFailure || whole.isFailure -> "refused ${together.exceptionOrNull()?.message} / ${whole.exceptionOrNull()?.message}"
                    together.getOrThrow().contentEquals(whole.getOrThrow()) -> "same"
                    sameObjects(together.getOrThrow()!!, whole.getOrThrow()!!) -> "same objects"
                    else -> "DIFFERENT"
                }
                println("ALL|$name|$verdict")
                if (!verdict.startsWith("same")) problems += "$name $verdict"
            }
        }
        println("TOTAL|$cuts cuts, ${problems.size} different")
        assertTrue(cuts > 0)
        assertEquals(emptyList<String>(), problems)
    }

    /**
     * The two hold the same objects, and what the game loads for each asset path is the same but
     * for the list of what it needs: objects the mod adds are listed beside the game's, where the
     * whole mod's list replaces it. A path listed twice is found under its first entry.
     */
    private fun sameObjects(cuts: ByteArray, whole: ByteArray): Boolean {
        fun contents(bytes: ByteArray): Pair<Map<Long, Int>, Map<String, Pair<Long, Set<Long>>>> {
            val bundle = BundleFile.read(bytes)
            val file = SerializedFile.read(bundle.serializedNodes.single().data)
            val resources = bundle.resourceMap()
            val objects = file.objects.filter { it.classId != ClassId.ASSET_BUNDLE }.associate { obj ->
                obj.pathId to (Textures.extract(file, obj.pathId, resources).takeIf { obj.classId == ClassId.TEXTURE_2D }?.data ?: obj.data).contentHashCode()
            }
            val table = AssetBundleInfo.read(file)!!
            return objects to table.containers.asReversed().associate { it.path to (it.pathId to table.preloadOf(it).map { (_, id) -> id }.toSet()) }
        }
        val (a, b) = contents(cuts) to contents(whole)
        return a.first == b.first && b.second.all { (path, asset) ->
            // Assets only the mod lists belong to a part, whose first asset names them.
            val now = a.second[path] ?: return@all asset.first in a.first
            now.first == asset.first && now.second.containsAll(asset.second)
        }
    }

    private fun merge(base: ByteArray, layers: List<MergeLayer>): ByteArray? = BundleMerger.merge(BundleFile.read(base), layers).bytes

    /** The delta is given for the parts taken: what else the mod changes must not matter. */
    private fun merge(base: ByteArray, mod: ByteArray, delta: Set<Long>, keys: Set<String>): ByteArray? =
        merge(base, listOf(MergeLayer("mod", BundleFile.read(mod), delta, keys)))
}
