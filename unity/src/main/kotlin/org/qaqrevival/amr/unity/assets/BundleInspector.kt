package org.qaqrevival.amr.unity.assets

import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.serialized.string

/** What a bundle contains, for classifying mods. */
class BundleSummary(
    /** `m_AssetBundleName`, e.g. `chararts/char_002_amiya.ab`, if present. */
    val assetBundleName: String?,
    val serializedFiles: List<String>,
    val unityVersion: String,
    val targetPlatform: Int,
    val hasTypeTrees: Boolean,
    val containers: List<String>,
    val textures: List<TextureEntry>,
    val textAssets: List<String>,
    val classCounts: Map<Int, Int>,
) {
    class TextureEntry(val pathId: Long, val name: String, val width: Int, val height: Int, val format: Int)

    val logicalName: String? get() = assetBundleName?.takeIf { it.isNotBlank() }?.let { LogicalPath.of(it).lowercase() }

    val characterIds: Set<String>
        get() = buildSet {
            assetBundleName?.let { addAll(LogicalPath.characterIds(it)) }
            containers.forEach { addAll(LogicalPath.characterIds(it)) }
            textures.forEach { addAll(LogicalPath.characterIds(it.name)) }
        }

    companion object {
        const val PLATFORM_ANDROID = 13
        const val PLATFORM_WINDOWS = 5
        const val PLATFORM_WINDOWS64 = 19
        const val PLATFORM_IOS = 9

        fun platformName(platform: Int): String = when (platform) {
            PLATFORM_ANDROID -> "Android"
            PLATFORM_WINDOWS, PLATFORM_WINDOWS64 -> "Windows"
            PLATFORM_IOS -> "iOS"
            else -> "Platform $platform"
        }
    }
}

object BundleInspector {
    fun summarize(bundle: BundleFile): BundleSummary {
        var abName: String? = null
        val containers = ArrayList<String>()
        val textures = ArrayList<BundleSummary.TextureEntry>()
        val texts = ArrayList<String>()
        val counts = HashMap<Int, Int>()
        var unity = ""
        var platform = 0
        var trees = true
        val files = ArrayList<String>()
        for (node in bundle.serializedNodes) {
            val sf = runCatching { SerializedFile.view(node.data) }.getOrNull() ?: continue
            files += node.path
            unity = sf.unityVersion
            platform = sf.targetPlatform
            trees = trees && sf.enableTypeTree
            AssetBundleInfo.read(sf)?.let { info ->
                if (abName == null) abName = info.name
                info.containers.mapTo(containers) { it.path }
            }
            for (obj in sf.objects) {
                counts.merge(obj.classId, 1, Int::plus)
                when (obj.classId) {
                    ClassId.TEXTURE_2D -> runCatching {
                        val v = ParsedObject(sf, obj).metadata
                        textures += BundleSummary.TextureEntry(obj.pathId, v.string("m_Name"), v.int("m_Width"), v.int("m_Height"), v.int("m_TextureFormat"))
                    }
                    ClassId.TEXT_ASSET -> runCatching { texts += ParsedObject(sf, obj).name }
                }
            }
        }
        return BundleSummary(abName, files, unity, platform, trees, containers, textures, texts, counts)
    }
}
