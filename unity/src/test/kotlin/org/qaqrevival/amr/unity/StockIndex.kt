package org.qaqrevival.amr.unity

import java.io.File
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.StockTextures
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.serialized.SerializedFile

/** Run :unity:stockIndex -Pamr.pc=<Windows AB root> against an unmodified PC install. */
object StockIndex {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args[0])
        require(root.isDirectory)
        val keys = java.util.TreeSet<ByteArray> { a, b -> StockTextures.compare(a, b) }
        var files = 0
        for (dir in listOf("chararts", "skinpack", "arts/dynchars", "charpack", "npcpack", "avg")) {
            for (file in root.resolve(dir).walkTopDown().filter { it.extension.equals("ab", true) }) {
                val bundle = BundleFile.read(file.readBytes())
                val resources = bundle.resourceMap()
                for (node in bundle.serializedNodes) {
                    val sf = SerializedFile.read(node.data)
                    if (sf.targetPlatform !in setOf(5, 19)) continue
                    val name = AssetBundleInfo.read(sf)?.name ?: continue
                    for (obj in sf.objects) {
                        if (obj.classId != ClassId.TEXTURE_2D) continue
                        val texture = Textures.extract(sf, obj.pathId, resources) ?: continue
                        keys.add(StockTextures.digest(name, texture))
                    }
                }
                files++
            }
            println("$dir: $files bundles, ${keys.size} signatures")
        }
        require(keys.isNotEmpty())
        File(args[1]).outputStream().buffered().use { out -> keys.forEach { out.write(it) } }
    }
}
