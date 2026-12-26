package org.qaqrevival.amr.unity

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.UnityString
import java.io.File

class MergeActivityTest {
    @Test
    fun reportsFullAndPartialOverridesFromFinalObjectOwnership() {
        val file = System.getProperty("amr.samples")?.let { File(it, "avg__imgs__asp_40_0.ab") }
        assumeTrue("set -Pamr.samples with the CG sample", file?.isFile == true)
        val bytes = file!!.readBytes()
        val base = BundleFile.read(bytes)
        val ids = SerializedFile.read(base.serializedNodes.single().data).objects.filter { it.classId == ClassId.TEXTURE_2D }.take(2).map { it.pathId }
        fun layer(id: String, changed: List<Long>): MergeLayer {
            val bundle = BundleFile.read(bytes)
            val node = bundle.serializedNodes.single()
            val sf = SerializedFile.read(node.data)
            for (info in sf.objects.filter { it.pathId in changed }) {
                val p = ParsedObject(sf, info)
                p.value["m_Name"] = UnityString.of("$id-${info.pathId}")
                info.data = p.encode()
            }
            node.data = sf.write()
            return MergeLayer(id, bundle)
        }
        val full = BundleMerger.merge(base, listOf(layer("old", ids.take(1)), layer("new", ids.take(1))))
        assertEquals(setOf("new"), full.activeLayers)
        assertEquals(mapOf("Texture2D" to 1), full.changedTypes)
        assertEquals(listOf("old", "new"), full.conflicts.single().layers)
        val partial = BundleMerger.merge(base, listOf(layer("old", ids), layer("new", ids.take(1))))
        assertEquals(setOf("old", "new"), partial.activeLayers)
        assertEquals(mapOf("Texture2D" to 2), partial.changedTypes)
    }
}
