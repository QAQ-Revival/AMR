package org.qaqrevival.amr.unity.assets

import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.StreamRange
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.unity.serialized.ByteRegion
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.TypeTreeValues
import org.qaqrevival.amr.unity.serialized.UnityString
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.serialized.list
import org.qaqrevival.amr.unity.serialized.long
import org.qaqrevival.amr.unity.serialized.map
import org.qaqrevival.amr.unity.serialized.string

/** An object of the bundle: which serialized file and its path id. */
data class ObjectRef(val file: Int, val pathId: Long)

/**
 * A picture and the texture holding its alpha, when Arknights split it off. [premultiplied]: the
 * colours are already multiplied by alpha, as Spine exports them for the game's shaders; such a
 * picture must not be multiplied again, or every edge turns dark.
 */
data class TexturePair(val color: ObjectRef, val alpha: ObjectRef?, val premultiplied: Boolean = false, val fallbackAlpha: Boolean = false)

fun TexturePair.changedBy(ids: Set<Long>) = color.pathId in ids || alpha?.pathId in ids
fun SpineEntry.changedBy(ids: Set<Long>) = skel.pathId in ids || atlas.pathId in ids ||
    pages.any { it?.changedBy(ids) == true }
fun FaceSet.changedBy(ids: Set<Long>) = body.texture.changedBy(ids) || faces.any { it.image.texture.changedBy(ids) }

enum class SpineRole { DYNAMIC, ENTRANCE, PORTRAIT, FRONT, BACK, BATTLE, BASE, OTHER }

class SpineEntry(
    /** Skeleton name, e.g. `char_002_amiya_epoque#4` or `build_char_002_amiya_epoque#4`. */
    val name: String,
    val role: SpineRole,
    val skel: ObjectRef,
    val atlas: ObjectRef,
    /** One per atlas page, in page order. */
    val pages: List<TexturePair?>,
    /** The animation the game starts with, when the bundle says. */
    val defaultAnimation: String?,
    /**
     * What the game's camera shows of animated artwork, in skeleton units with y pointing down:
     * minX, minY, maxX, maxY. Parts waiting outside it to come in are left out of the frame.
     */
    val view: FloatArray? = null,
    private val prefabSubject: String? = null,
) {
    /** The outfit/form: render prefixes are removed and `sp_` becomes the pictures' `_sp` suffix. */
    val subject: String
        get() {
            prefabSubject?.let { return it }
            val special = name.startsWith("sp_", true)
            val base = (if (special) name.drop(3) else name).removePrefix("build_")
                .removePrefix("dyn_illust_").removePrefix("dyn_entrance_").removePrefix("dyn_portrait_")
                .let { if (it.endsWith("_start", true)) it.dropLast(6) else it }
            return if (special && !base.endsWith("_sp", true)) base + "_sp" else base
        }
}

class ImageEntry(
    val name: String,
    val texture: TexturePair,
    val width: Int,
    val height: Int,
    /** x, y from the top, width, height inside the texture, for sprites cut from a sheet. */
    val crop: IntArray?,
    /** Artwork, as opposed to small effect and helper textures. */
    val primary: Boolean,
)

class AudioEntry(
    val name: String,
    val ref: ObjectRef,
    val seconds: Float,
    val channels: Int,
    val frequency: Int,
)

/** A story character: one body picture and the faces that are laid over it. */
class FaceSet(
    /** Which of the bundle's portraits this is (`1`, `2`), from the `$n` its sprites end in. */
    val label: String,
    val body: ImageEntry,
    /** The expressions in the game's order. */
    val faces: List<Face>,
    /** Where a face goes on the body, in body pixels from the top left. */
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/**
 * One expression: a face laid over the body, or, when [wholeBody], a picture of the whole
 * character shown in place of the body.
 */
class Face(val image: ImageEntry, val wholeBody: Boolean, val label: String = image.name.substringBefore('$'))

class TextEntry(val name: String, val ref: ObjectRef, val size: Int)

/**
 * What a bundle holds for a viewer: Spine skeletons with their atlas pages, pictures, sounds,
 * story faces and other text. Nothing is decoded here; the accessors pull single objects out
 * when they are shown.
 */
class BundleContents private constructor(
    internal val files: List<SerializedFile>,
    internal val resources: Map<String, ByteArray>,
    val assetBundleName: String?,
    val spines: List<SpineEntry>,
    val images: List<ImageEntry>,
    val sounds: List<AudioEntry>,
    val faces: List<FaceSet>,
    val texts: List<TextEntry>,
    val effectOnly: Boolean = false,
    internal val slices: Map<StreamRange, ByteArray> = emptyMap(),
) {
    /** Byte payloads kept alive by a viewer. Compressed file length can undercount them by 10x. */
    val retainedBytes: Long = resources.values.sumOf { it.size.toLong() } + slices.values.sumOf { it.size.toLong() } +
        files.sumOf { file -> file.retainedBytes }

    val isEmpty: Boolean get() = spines.isEmpty() && images.isEmpty() && sounds.isEmpty() && faces.isEmpty() && texts.isEmpty()

    /** A version may carry hundreds of untouched objects from its source game.
     * Keep the files available for references but present only the edited entries. */
    fun changedEntries(ids: Set<Long>): BundleContents {
        val edited = BundleContents(files, resources, assetBundleName,
            spines.filter { it.changedBy(ids) }, images.filter { it.texture.changedBy(ids) },
            sounds.filter { it.ref.pathId in ids }, faces.filter { it.changedBy(ids) },
            texts.filter { it.ref.pathId in ids }, effectOnly, slices)
        // Some edits (e.g. material parameters) have no standalone preview.
        return if (edited.isEmpty) this else edited
    }

    /** Respect the same container spans as the game writer, including shared masks. */
    fun excludedTextureIds(parts: Set<String>): Set<Long>? {
        if (parts.isEmpty()) return emptySet()
        val file = files.singleOrNull() ?: return null
        val spans = org.qaqrevival.amr.unity.merge.BundleParts.read(file)?.objects ?: return null
        if (!spans.keys.containsAll(parts)) return null
        return parts.flatMapTo(hashSetOf()) { spans.getValue(it) }
    }

    /** Only a redirect-only skin needs another file. The target is a prefab
     * from the game's manifest, never a filesystem path supplied by a mod. */
    fun effectTargets(): Set<String> {
        if (!isEmpty) return emptySet()
        val paths = mutableSetOf<String>()
        for (file in files) for (info in file.objects) {
            if (info.classId != ClassId.MONO_BEHAVIOUR) continue
            val data = runCatching { ParsedObject(file, info).value }.getOrNull() ?: continue
            for (item in data.list("_replaceEffectPairs").orEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val pair = item as? Map<String, Any?> ?: continue
                val name = pair.string("toEffect").lowercase()
                if (name.isNotBlank()) paths += "dyn/battle/prefabs/effects/$name.prefab"
            }
        }
        return paths
    }

    fun textBytes(ref: ObjectRef): ByteArray? {
        val sf = files.getOrNull(ref.file) ?: return null
        val info = sf.objectByPathId(ref.pathId) ?: return null
        val v = runCatching { ParsedObject(sf, info).value }.getOrNull() ?: return null
        return when (val script = v["m_Script"]) {
            is UnityString -> script.bytes
            is ByteArray -> script
            is String -> script.toByteArray(Charsets.UTF_8)
            else -> null
        }
    }

    fun texture(ref: ObjectRef): TextureData? {
        val sf = files.getOrNull(ref.file) ?: return null
        return runCatching { Textures.extract(sf, ref.pathId, resources, slices) }.getOrNull()
    }

    /** The clip's encoded data: an FSB5 bank for Unity's own clips. */
    fun audioData(ref: ObjectRef): ByteArray? {
        val sf = files.getOrNull(ref.file) ?: return null
        val info = sf.objectByPathId(ref.pathId) ?: return null
        val parsed = runCatching { ParsedObject(sf, info) }.getOrNull() ?: return null
        val v = runCatching { parsed.value }.getOrNull() ?: return null
        (v["m_AudioData"] as? ByteArray)?.takeIf { it.isNotEmpty() }?.let { return it }
        val resource = v.map("m_Resource") ?: return null
        val source = resource.string("m_Source").substringAfterLast('/')
        val offset = resource.long("m_Offset")
        val size = resource.long("m_Size")
        val data = resources[source] ?: return null
        if (size <= 0 || offset < 0 || offset + size > data.size) return null
        return data.copyOfRange(offset.toInt(), (offset + size).toInt())
    }

    companion object {
        private val ALPHA_NAME = Regex("""(\[alpha]|\[alphe]|_alpha)$""", RegexOption.IGNORE_CASE)

        private class Tex(val ref: ObjectRef, val name: String, val width: Int, val height: Int)
        /** @param straight the material's shader takes straight alpha (`_StraightAlphaInput` set). */
        private class Mat(val name: String, val main: ObjectRef?, val alpha: ObjectRef?, val straight: Boolean)
        private class Sprite(val ref: ObjectRef, val name: String, val texture: ObjectRef?, val alpha: ObjectRef?, val rect: FloatArray, val fullRect: FloatArray)
        private class SkelAsset(val ref: ObjectRef, val name: String, val skel: ObjectRef?, val atlases: List<ObjectRef>, val scale: Float)
        /**
         * The camera of animated artwork: [size] is half its height in world units; it renders into
         * a texture of [textureWidth]×[textureHeight] pixels, which the game shows [displaySize] pixels
         * wide, moved by [offsetX], [offsetY], on a screen of 1920×1080.
         */
        private class Camera(
            val size: Float, val textureWidth: Float, val textureHeight: Float,
            val displaySize: Float, val offsetX: Float, val offsetY: Float, val skeleton: ObjectRef,
        )
        private class AtlasAsset(val atlas: ObjectRef?, val materials: List<ObjectRef>)

        /** Only the requested effect's local textures, never the rest of the shared pack. */
        fun effectImages(bundle: BundleFile, targets: Set<String>): BundleContents? {
            val files = bundle.serializedNodes.map { node ->
                SerializedFile.readSelected(node.data) { type, _, _, _ ->
                    type == ClassId.ASSET_BUNDLE || type == ClassId.MATERIAL || type == ClassId.TEXTURE_2D
                }
            }
            val result = linkedMapOf<ObjectRef, ImageEntry>()
            for ((index, file) in files.withIndex()) {
                val table = AssetBundleInfo.read(file) ?: continue
                val byId = file.objects.associateBy { it.pathId }
                for (entry in table.containers) {
                    if (entry.path.lowercase() !in targets) continue
                    val slice = table.preloadOf(entry).mapNotNull { (f, p) -> if (f == 0) byId[p] else null }
                    val main = hashSetOf<Long>()
                    for (obj in slice) if (obj.classId == ClassId.MATERIAL) {
                        val props = ParsedObject(file, obj).value.map("m_SavedProperties") ?: continue
                        for (it in props.list("m_TexEnvs").orEmpty()) {
                            @Suppress("UNCHECKED_CAST")
                            val item = it as? Map<String, Any?> ?: continue
                            val ref = item.map("second")?.map("m_Texture") ?: continue
                            if (item.string("first") == "_MainTex" && ref.int("m_FileID") == 0 &&
                                byId[ref.long("m_PathID")]?.classId == ClassId.TEXTURE_2D) main += ref.long("m_PathID")
                        }
                    }
                    for (obj in slice) {
                        if (obj.classId != ClassId.TEXTURE_2D || (main.isNotEmpty() && obj.pathId !in main)) continue
                        val v = ParsedObject(file, obj).metadata
                        val name = v.string("m_Name")
                        if (name.endsWith("[alpha]", true) || name.endsWith("_alpha", true)) continue
                        val ref = ObjectRef(index, obj.pathId)
                        result[ref] = ImageEntry(name, TexturePair(ref, null), v.int("m_Width"), v.int("m_Height"), null, true)
                    }
                }
            }
            if (result.isEmpty()) return null
            return BundleContents(files, bundle.resourceMap(), null, emptyList(), result.values.toList(), emptyList(), emptyList(), emptyList(), effectOnly = true)
        }

        /** Game and reference previews never rewrite the source. Some packs
         * contain several MiB of unused texture data between live streams. */
        fun preview(bytes: ByteArray): BundleContents {
            // Keep the normal reader's handling of broken type trees, ambiguous
            // texture references and bundles with clips or other resources.
            val indexed = try { indexedPreview(bytes) } catch (_: Exception) { null }
            return indexed ?: read(BundleFile.read(bytes), consume = true)
        }

        private fun indexedPreview(bytes: ByteArray): BundleContents? {
            val bundle = BundleFile.read(bytes) { _, flags -> flags and 4 == 0 }
            if (bundle.nodes.all { it.isSerializedFile }) return read(bundle, consume = true)
            val files = bundle.serializedNodes.map { SerializedFile.view(it.data) }
            // Without a directory there is no way to tell which external bytes are unused.
            if (files.isEmpty()) return null
            val ranges = linkedSetOf<StreamRange>()
            for (file in files) for (info in file.objects) {
                if (info.classId == ClassId.AUDIO_CLIP) return null
                if (info.classId != ClassId.TEXTURE_2D) continue
                val obj = ParsedObject(file, info)
                val tree = obj.tree ?: return null
                val value = obj.metadata
                if (((value["image data"] as? ByteRegion)?.size ?: 0) > 0) continue
                val ref = StreamRefs.find(tree.root, value).singleOrNull() ?: return null
                ranges += StreamRange(ref.nodeName, ref.offset, ref.size)
                // The block scatter checks every requested span. Leave large
                // texture banks to the ordinary whole-node reader.
                if (ranges.size > 128) return null
            }
            val slices = BundleFile.readRanges(bytes, ranges.toList(), bundle.nodes.sumOf { it.data.size.toLong() })
            return read(files, emptyMap(), slices = slices)
        }

        fun read(bundle: BundleFile, consume: Boolean = false): BundleContents {
            val files = bundle.serializedNodes.mapNotNull { node ->
                val file = try { SerializedFile.view(node.data) } catch (_: Exception) { null }
                if (consume) node.data = ByteArray(0)
                file
            }
            return read(files, bundle.resourceMap())
        }

        /** An imported PNG carries the local bundle for preview, but only the selected
         * textures belong to this MOD. Include even a separately edited "b" crop. */
        fun readTexturePatch(bundle: BundleFile, ids: Set<Long>): BundleContents {
            val files = listOf(SerializedFile.view(bundle.serializedNodes.single().data))
            val resources = bundle.resourceMap()
            val all = read(files, resources, keepCompanions = true)
            fun contains(pair: TexturePair) = pair.color.pathId in ids || pair.alpha?.pathId in ids
            return BundleContents(files, resources, all.assetBundleName,
                all.spines.filter { it.pages.filterNotNull().any(::contains) },
                all.images.filter { contains(it.texture) }, emptyList(), emptyList(), emptyList())
        }

        internal fun read(
            files: List<SerializedFile>, resources: Map<String, ByteArray>, keepCompanions: Boolean = false,
            slices: Map<StreamRange, ByteArray> = emptyMap(),
        ): BundleContents {
            val textures = LinkedHashMap<ObjectRef, Tex>()
            val materials = HashMap<ObjectRef, Mat>()
            val gameObjects = HashMap<ObjectRef, String>()
            val textAssets = LinkedHashMap<ObjectRef, Pair<String, Int>>()
            val sprites = ArrayList<Sprite>()
            val sounds = ArrayList<AudioEntry>()
            val skelAssets = LinkedHashMap<ObjectRef, SkelAsset>()
            val atlasAssets = HashMap<ObjectRef, AtlasAsset>()
            // skeleton data asset → (game object, starting animation) of a component that shows it
            val shownBy = HashMap<ObjectRef, Pair<ObjectRef?, String?>>()
            // skeleton data asset → the component showing it, which a camera points at
            val componentOf = HashMap<ObjectRef, ObjectRef>()
            val cameras = ArrayList<Camera>()
            val goComponents = HashMap<ObjectRef, List<ObjectRef>>()
            val faceGroups = ArrayList<Map<String, Any?>>()
            val faceGroupFile = ArrayList<Int>()
            var abName: String? = null
            val modelParts = mutableMapOf<Int, Map<String, Set<Long>>>()

            for ((fi, sf) in files.withIndex()) {
                fun ref(pptr: Map<String, Any?>?): ObjectRef? {
                    if (pptr == null) return null
                    val path = pptr.long("m_PathID")
                    if (path == 0L || pptr.int("m_FileID") != 0) return null
                    return ObjectRef(fi, path)
                }
                AssetBundleInfo.read(sf)?.let { bundle ->
                    if (abName == null) abName = bundle.name
                    if (bundle.name.startsWith("chararts/", true) || bundle.name.startsWith("skinpack/", true)) {
                        modelParts[fi] = BundleParts.from(bundle).objects
                    }
                }
                for (info in sf.objects) {
                    val classId = info.classId
                    if (classId !in INTERESTING) continue
                    val tree = sf.typeOf(info)?.typeTree ?: continue
                    // An album can contain several megabytes of skeletons. Copy only
                    // the chosen entry later, when textBytes or audioData is requested.
                    val payload = when (classId) {
                        ClassId.TEXT_ASSET -> "m_Script"
                        ClassId.TEXTURE_2D -> "image data"
                        ClassId.AUDIO_CLIP -> "m_AudioData"
                        else -> null
                    }
                    val v = runCatching { TypeTreeValues.read(tree, info, sf.bigEndian, payload) }.getOrNull() ?: continue
                    val self = ObjectRef(fi, info.pathId)
                    when (classId) {
                        ClassId.TEXTURE_2D -> textures[self] = Tex(self, v.string("m_Name"), v.int("m_Width"), v.int("m_Height"))
                        ClassId.MATERIAL -> {
                            val envs = v.map("m_SavedProperties")?.list("m_TexEnvs").orEmpty()
                            var main: ObjectRef? = null
                            var alpha: ObjectRef? = null
                            for (item in envs) {
                                @Suppress("UNCHECKED_CAST")
                                val pair = item as? Map<String, Any?> ?: continue
                                val key = pair.string("first")
                                val tex = ref(pair.map("second")?.map("m_Texture"))
                                when (key) {
                                    "_MainTex" -> main = tex
                                    "_AlphaTex" -> alpha = tex
                                }
                            }
                            val straight = v.map("m_SavedProperties")?.list("m_Floats").orEmpty().any { item ->
                                @Suppress("UNCHECKED_CAST")
                                val pair = item as? Map<String, Any?>
                                pair?.string("first") == "_StraightAlphaInput" && ((pair["second"] as? Number)?.toFloat() ?: 0f) > 0.5f
                            }
                            materials[self] = Mat(v.string("m_Name"), main, alpha, straight)
                        }
                        ClassId.GAME_OBJECT -> {
                            gameObjects[self] = v.string("m_Name")
                            goComponents[self] = v.list("m_Component").orEmpty().mapNotNull {
                                @Suppress("UNCHECKED_CAST")
                                ref((it as? Map<String, Any?>)?.map("component"))
                            }
                        }
                        ClassId.TEXT_ASSET -> {
                            val size = when (val s = v["m_Script"]) {
                                is ByteRegion -> s.size
                                is UnityString -> s.bytes.size
                                is ByteArray -> s.size
                                else -> 0
                            }
                            textAssets[self] = v.string("m_Name") to size
                        }
                        ClassId.SPRITE -> {
                            val rd = v.map("m_RD")
                            val tr = rd?.map("textureRect")
                            val r = v.map("m_Rect")
                            sprites += Sprite(
                                self, v.string("m_Name"), ref(rd?.map("texture")), ref(rd?.map("alphaTexture")),
                                floatArrayOf(tr.f("x"), tr.f("y"), tr.f("width"), tr.f("height")),
                                floatArrayOf(r.f("x"), r.f("y"), r.f("width"), r.f("height")),
                            )
                        }
                        ClassId.AUDIO_CLIP -> sounds += AudioEntry(
                            v.string("m_Name"), self, v.f("m_Length"), v.int("m_Channels"), v.int("m_Frequency"),
                        )
                        ClassId.MONO_BEHAVIOUR -> when {
                            v.containsKey("skeletonJSON") -> skelAssets[self] = SkelAsset(
                                self, v.string("m_Name"), ref(v.map("skeletonJSON")),
                                v.list("atlasAssets").orEmpty().mapNotNull { @Suppress("UNCHECKED_CAST") ref(it as? Map<String, Any?>) },
                                v.f("scale").takeIf { it > 0f } ?: 0.01f,
                            )
                            v.containsKey("atlasFile") && v.containsKey("materials") -> atlasAssets[self] = AtlasAsset(
                                ref(v.map("atlasFile")),
                                v.list("materials").orEmpty().mapNotNull { @Suppress("UNCHECKED_CAST") ref(it as? Map<String, Any?>) },
                            )
                            v.containsKey("skeletonDataAsset") -> ref(v.map("skeletonDataAsset"))?.let { asset ->
                                val animation = v.string("_animationName").ifEmpty { null }
                                // The first component wins; later ones (copies on helper objects) keep it.
                                if (asset !in shownBy) {
                                    shownBy[asset] = ref(v.map("m_GameObject")) to animation
                                    componentOf[asset] = self
                                }
                            }
                            v.containsKey("_cameraSize") -> ref(v.map("_skeleton"))?.let { skeleton ->
                                val max = v.map("_maxSize")
                                @Suppress("UNCHECKED_CAST")
                                val adjust = v.list("_adjustes")?.firstOrNull() as? Map<String, Any?>
                                val w = max.f("x").takeIf { it > 0f } ?: 2048f
                                val h = max.f("y").takeIf { it > 0f } ?: 2048f
                                cameras += Camera(
                                    v.f("_cameraSize"), w, h,
                                    adjust?.map("size").f("x").takeIf { it > 0f } ?: w,
                                    adjust?.map("offset").f("x"), adjust?.map("offset").f("y"), skeleton,
                                )
                            }
                            v.containsKey("spriteGroups") -> v.list("spriteGroups").orEmpty().forEach {
                                @Suppress("UNCHECKED_CAST")
                                (it as? Map<String, Any?>)?.let { group -> faceGroups += group; faceGroupFile += fi }
                            }
                            // Older portraits store their one group directly on the component.
                            v.containsKey("sprites") && v.containsKey("FacePos") && v.containsKey("FaceSize") -> {
                                faceGroups += v
                                faceGroupFile += fi
                            }
                        }
                    }
                }
            }

            // ---- Spine ----------------------------------------------------------------------
            val spineTextures = HashSet<ObjectRef>()
            val usedTexts = HashSet<ObjectRef>()
            val spines = ArrayList<SpineEntry>()
            // A skeleton's internal name can differ from its outfit (Liskarm).
            // Only trust a unique prefab of the right role in the same serialized file.
            fun modelOwner(skel: ObjectRef, role: SpineRole): String? {
                val parts = modelParts[skel.file] ?: return null
                val kind = when (role) {
                    SpineRole.BASE -> BundleParts.BASE
                    SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE -> BundleParts.BATTLE
                    else -> return null
                }
                return parts.entries.singleOrNull { (key, ids) ->
                    key.startsWith("$kind:") && skel.pathId in ids
                }?.key?.substringAfter(':')
            }
            for (asset in skelAssets.values) {
                val skel = asset.skel?.takeIf { it in textAssets } ?: continue
                val atlasAsset = asset.atlases.firstNotNullOfOrNull { atlasAssets[it] } ?: continue
                val atlas = atlasAsset.atlas?.takeIf { it in textAssets } ?: continue
                val pages = atlasAsset.materials.map { m ->
                    val mat = materials[m] ?: return@map null
                    val main = mat.main ?: return@map null
                    // Skeleton shaders take premultiplied colours unless told otherwise.
                    TexturePair(main, mat.alpha, premultiplied = !mat.straight)
                }
                pages.forEach { p -> p?.let { spineTextures += it.color; it.alpha?.let(spineTextures::add) } }
                usedTexts += skel
                usedTexts += atlas
                val name = asset.name.removeSuffix("_SkeletonData").ifEmpty { textAssets[skel]!!.first.substringBeforeLast('.') }
                val (holder, animation) = shownBy[asset.ref] ?: (null to null)
                val camera = componentOf[asset.ref]?.let { c -> cameras.firstOrNull { it.skeleton == c } }
                val view = if (camera != null && holder != null) viewOf(files, camera, asset.scale, goComponents[holder].orEmpty()) else null
                val role = roleOf(name, holder?.let { gameObjects[it] }, abName)
                spines += SpineEntry(name, role, skel, atlas, pages, animation, view, modelOwner(skel, role))
            }
            // Bundles without Spine components (or made by tools that drop them): pair by name.
            val skelTexts = textAssets.filter { (ref, t) -> ref !in usedTexts && t.first.endsWith(".skel", true) }
            val atlasTexts = textAssets.filter { (ref, t) -> ref !in usedTexts && t.first.endsWith(".atlas", true) }
            val freeAtlases = atlasTexts.keys.toMutableList()
            for ((skelRef, t) in skelTexts) {
                val base = t.first.substringBeforeLast('.')
                val atlasRef = freeAtlases.firstOrNull { atlasTexts[it]!!.first.substringBeforeLast('.') == base } ?: continue
                freeAtlases -= atlasRef
                // Page textures are matched later, by the page names in the atlas text.
                val role = roleOf(base, null, abName)
                spines += SpineEntry(base, role, skelRef, atlasRef, emptyList(), null, prefabSubject = modelOwner(skelRef, role))
                usedTexts += skelRef
                usedTexts += atlasRef
            }

            // ---- pictures -------------------------------------------------------------------
            val alphaOf = HashMap<ObjectRef, ObjectRef>()
            val isAlpha = HashSet<ObjectRef>()
            val illustration = HashSet<ObjectRef>()
            val materialAlphas = HashMap<ObjectRef, MutableSet<ObjectRef>>()
            for (mat in materials.values) {
                val main = mat.main ?: continue
                mat.alpha?.let { materialAlphas.getOrPut(main) { HashSet() } += it; isAlpha += it }
                if (mat.name.startsWith("illust_", true)) illustration += main
            }
            for ((main, masks) in materialAlphas) masks.singleOrNull()?.let { alphaOf[main] = it }
            // Reserve Sprite masks too, even when their names differ from the colour texture.
            // The per-Sprite reference below takes precedence over texture-level fallbacks.
            val spriteAlphaColors = HashSet<ObjectRef>()
            val spriteAlphas = HashMap<ObjectRef, ObjectRef>()
            for (sprite in sprites) {
                val main = sprite.texture ?: continue
                val alpha = sprite.alpha ?: continue
                spriteAlphaColors += main
                spriteAlphas[sprite.ref] = alpha
                isAlpha += alpha
            }
            // A portrait can share one face mask named just `alpha`; only the group links it.
            val spriteByRef = sprites.associateBy { it.ref }
            for ((gi, group) in faceGroups.withIndex()) {
                val fi = faceGroupFile[gi]
                for (item in group.list("sprites").orEmpty()) {
                    @Suppress("UNCHECKED_CAST")
                    val member = item as? Map<String, Any?> ?: continue
                    val sprite = member.map("sprite") ?: continue
                    val alpha = member.map("alphaTex") ?: continue
                    if (sprite.int("m_FileID") != 0 || alpha.int("m_FileID") != 0 || alpha.long("m_PathID") == 0L) continue
                    val spriteRef = ObjectRef(fi, sprite.long("m_PathID"))
                    val main = spriteByRef[spriteRef]?.texture ?: continue
                    val mask = ObjectRef(fi, alpha.long("m_PathID"))
                    if (mask !in textures) continue
                    spriteAlphas[spriteRef] = mask
                    spriteAlphaColors += main
                    isAlpha += mask
                }
            }
            val byName = textures.values.groupBy { it.name.lowercase() }
            for (tex in textures.values) {
                if (tex.ref in materialAlphas || tex.ref in spriteAlphaColors || tex.ref in isAlpha) continue
                // Both sides must be unambiguous; two equal-sized colour textures must not
                // claim one mask according to the order in which Unity serialized them.
                val colors = byName[tex.name.lowercase()].orEmpty().filter { it.ref !in isAlpha && it.width == tex.width && it.height == tex.height }
                if (colors.size != 1) continue
                val name = tex.name.lowercase()
                val named = byName[name + "[alpha]"].orEmpty() + byName[name + "_alpha"].orEmpty() + byName[name + "[alphe]"].orEmpty()
                // Artwork and its battle atlas can have the same name. Never borrow a mask
                // already bound to another material, or guess across different texture sizes.
                val alpha = named.singleOrNull { it.ref !in isAlpha && it.width == tex.width && it.height == tex.height } ?: continue
                alphaOf[tex.ref] = alpha.ref
                isAlpha += alpha.ref
            }
            // Some older packs use the exported Sprite and material names inside
            // the bundle. Match the whole outfit (including "b") after reserving
            // Sprite, atlas and material masks. A legacy mask can be half-size.
            val fallback = HashMap<ObjectRef, ObjectRef>()
            val exported = Regex("""illust_((char_\d+_[a-z0-9]+)_.+)""")
            for (sprite in sprites) {
                val ref = sprite.texture ?: continue
                if (ref in alphaOf || ref in materialAlphas || ref in spriteAlphaColors || ref in spineTextures) continue
                val name = textures[ref]?.name?.lowercase() ?: continue
                val match = exported.matchEntire(name) ?: continue
                if (byName[name]?.size != 1) continue
                val stem = match.groupValues[2] + "__texture_" + match.groupValues[1]
                if (stem in byName) continue
                val named = byName[stem + "[alpha]"].orEmpty() + byName[stem + "_alpha"].orEmpty() + byName[stem + "[alphe]"].orEmpty()
                val mask = named.singleOrNull { it.ref.file == ref.file && it.ref !in isAlpha && it.ref !in spineTextures } ?: continue
                fallback[ref] = mask.ref
                isAlpha += mask.ref
            }
            for (tex in textures.values) if (ALPHA_NAME.containsMatchIn(tex.name)) isAlpha += tex.ref

            val spriteSheets = sprites.groupBy { it.texture }
            val spriteTextureNames = sprites.mapNotNull { textures[it.texture]?.name?.lowercase() }.toSet()
            val materialTextures = materials.values.mapNotNull { it.main }.toSet()
            val animated = spines.any { it.role == SpineRole.DYNAMIC || it.role == SpineRole.ENTRANCE || it.role == SpineRole.PORTRAIT }
            val images = ArrayList<ImageEntry>()
            val spriteImage = HashMap<ObjectRef, ImageEntry>()
            for (tex in textures.values) {
                if (tex.ref in spineTextures || tex.ref in isAlpha) continue
                val pair = TexturePair(tex.ref, alphaOf[tex.ref])
                val onSheet = spriteSheets[tex.ref].orEmpty()
                // A missing Spine component must not promote a same-named material atlas
                // over the texture actually referenced by the artwork Sprite.
                val materialAtlas = onSheet.isEmpty() && tex.ref in materialTextures && tex.name.lowercase() in spriteTextureNames
                // Next to animated artwork the other textures are its particle effects.
                val primary = !materialAtlas && (tex.ref in illustration || (!animated && (maxOf(tex.width, tex.height) >= 512 || onSheet.isNotEmpty())))
                if (onSheet.size > 1) {
                    for (s in onSheet) {
                        val w = s.rect[2].toInt().coerceAtLeast(1)
                        val h = s.rect[3].toInt().coerceAtLeast(1)
                        val top = (tex.height - s.rect[1] - s.rect[3]).toInt().coerceAtLeast(0)
                        val alpha = spriteAlphas[s.ref] ?: pair.alpha
                        val image = ImageEntry(s.name, TexturePair(tex.ref, alpha), w, h, intArrayOf(s.rect[0].toInt(), top, w, h), true)
                        spriteImage[s.ref] = image
                        images += image
                    }
                } else {
                    val sprite = onSheet.firstOrNull()
                    val alpha = sprite?.let { spriteAlphas[it.ref] } ?: pair.alpha
                    val texture = if (alpha == null && tex.ref in fallback) TexturePair(tex.ref, fallback[tex.ref], fallbackAlpha = true)
                        else TexturePair(tex.ref, alpha)
                    val image = ImageEntry(sprite?.name ?: tex.name, texture, tex.width, tex.height, null, primary)
                    sprite?.let { spriteImage[it.ref] = image }
                    images += image
                }
            }
            // `…b` is a smaller copy of an illustration that is also there in full.
            val names = images.map { it.name.lowercase() }.toSet()
            if (!keepCompanions) images.removeAll { it.crop == null && it.name.endsWith("b", true) && it.name.dropLast(1).lowercase() in names }

            // ---- story faces ----------------------------------------------------------------
            val faces = ArrayList<FaceSet>()
            val inFaces = HashSet<ImageEntry>()
            for ((gi, group) in faceGroups.withIndex()) {
                val fi = faceGroupFile[gi]
                val pos = group.map("facePos") ?: group.map("FacePos")
                val size = group.map("faceSize") ?: group.map("FaceSize")
                val overlays = size.f("x") > 0f && size.f("y") > 0f
                val members = group.list("sprites").orEmpty().mapNotNull { item ->
                    @Suppress("UNCHECKED_CAST")
                    val m = item as? Map<String, Any?> ?: return@mapNotNull null
                    val pptr = m.map("sprite") ?: return@mapNotNull null
                    if (pptr.int("m_FileID") != 0) return@mapNotNull null
                    spriteImage[ObjectRef(fi, pptr.long("m_PathID"))]?.let { image ->
                        val name = image.name.substringBefore('$')
                        val wholeBody = !overlays || m.int("isWholeBody") != 0
                        // Whole portraits use several prefixes (`avg_`, `char_`, `avgnew_`).
                        // The explicit expression group, not the prefix, identifies their role.
                        val number = name.substringAfterLast('_').takeIf { it.toIntOrNull() != null }
                        val label = if (wholeBody) number ?: name else name
                        Face(image, wholeBody, label)
                    }
                }
                if (members.size < 2) continue
                // The body is the sprite named after the portrait (`avg_4014_lunacu_1$1`); expressions are
                // numbered, and some of them are whole pictures of the same size as the body.
                val parts = members.filter { !it.wholeBody }
                val body = parts.firstOrNull { it.label.toIntOrNull() == null }
                    ?: parts.maxByOrNull { it.image.width.toLong() * it.image.height }
                    ?: members.first()
                val label = body.image.name.substringAfter('$', "").ifEmpty { (gi + 1).toString() }
                // With no face region every sprite is a complete expression, including the first.
                val expressions = (if (parts.isEmpty()) members else members.filter { it !== body })
                    .sortedBy { it.label.toIntOrNull() ?: Int.MAX_VALUE }
                faces += FaceSet(label, body.image, expressions, pos.f("x"), pos.f("y"), size.f("x"), size.f("y"))
                inFaces += members.map { it.image }
            }
            images.removeAll { it in inFaces }
            images.sortWith(compareByDescending<ImageEntry> { it.primary }.thenByDescending { it.width.toLong() * it.height })

            val texts = textAssets.filter { it.key !in usedTexts }.map { (ref, t) -> TextEntry(t.first, ref, t.second) }
            val contents = BundleContents(files, resources, abName, spines, images, sounds.sortedBy { it.name }, faces, texts, slices = slices)
            return if (spines.any { it.pages.isEmpty() }) contents.withNamedPages(textures.values.map { Triple(it.ref, it.name, it.width to it.height) }, alphaOf) else contents
        }

        /** Fills in page textures of skeletons found by name, from the page names and sizes in their atlas text. */
        private fun BundleContents.withNamedPages(textures: List<Triple<ObjectRef, String, Pair<Int, Int>>>, alphaOf: Map<ObjectRef, ObjectRef>): BundleContents {
            val taken = HashSet<ObjectRef>()
            val filled = spines.map { spine ->
                if (spine.pages.isNotEmpty()) return@map spine
                val text = textBytes(spine.atlas)?.toString(Charsets.UTF_8) ?: return@map spine
                val atlas = runCatching { org.qaqrevival.amr.unity.spine.SpineAtlas.parse(text) }.getOrNull() ?: return@map spine
                val pages = atlas.pages.map { page ->
                    val base = page.name.substringBeforeLast('.')
                    val match = textures.filter { it.second.equals(base, true) && it.first !in taken }
                    val pick = match.firstOrNull { it.third == page.width to page.height } ?: match.firstOrNull()
                    pick?.let { taken += it.first; TexturePair(it.first, alphaOf[it.first], premultiplied = true) }
                }
                SpineEntry(spine.name, spine.role, spine.skel, spine.atlas, pages, spine.defaultAnimation, spine.view)
            }
            val pageRefs = filled.flatMap { s -> s.pages.flatMap { listOfNotNull(it?.color, it?.alpha) } }.toSet()
            return BundleContents(files, resources, assetBundleName, filled, images.filter { it.texture.color !in pageRefs }, sounds, faces, texts, slices = slices)
        }

        /**
         * The camera of animated artwork looks at the origin of the object above the skeleton's;
         * [camera] gives half its height in world units, [scale] world units per skeleton unit.
         */
        private fun viewOf(files: List<SerializedFile>, camera: Camera, scale: Float, components: List<ObjectRef>): FloatArray? {
            if (camera.size <= 0f || scale <= 0f) return null
            var x = 0f
            var y = 0f
            for (c in components) {
                val sf = files.getOrNull(c.file) ?: continue
                val info = sf.objectByPathId(c.pathId) ?: continue
                if (info.classId != ClassId.TRANSFORM) continue
                val position = runCatching { ParsedObject(sf, info).value.map("m_LocalPosition") }.getOrNull() ?: continue
                x = position.f("x")
                y = position.f("y")
                break
            }
            // Skeleton units per pixel of the rendered texture.
            val unit = camera.size * 2 / scale / camera.textureHeight
            // The part of the texture a 1920×1080 screen shows, in texture pixels from its centre (y up).
            val shown = camera.displaySize / camera.textureWidth
            val halfW = minOf(SCREEN_W / shown, camera.textureWidth) / 2
            val halfH = minOf(SCREEN_H / shown, camera.textureHeight) / 2
            val px = (-camera.offsetX / shown).coerceIn(-camera.textureWidth / 2 + halfW, camera.textureWidth / 2 - halfW)
            val py = (-camera.offsetY / shown).coerceIn(-camera.textureHeight / 2 + halfH, camera.textureHeight / 2 - halfH)
            // The camera looks at the skeleton from -x, -y; kept with y pointing down.
            val cx = -x / scale + px * unit
            val cy = y / scale - py * unit
            return floatArrayOf(cx - halfW * unit, cy - halfH * unit, cx + halfW * unit, cy + halfH * unit)
        }

        private fun roleOf(name: String, holder: String?, bundle: String?): SpineRole {
            val n = name.lowercase().removePrefix("sp_")
            val h = holder?.lowercase().orEmpty().removePrefix("sp_")
            val path = bundle?.lowercase().orEmpty()
            return when {
                // The entrance can share the artwork's skeleton name; its object says what it is.
                n.startsWith("dyn_entrance_") || h.startsWith("dyn_entrance_") || (n.startsWith("dyn_") && n.endsWith("_start")) -> SpineRole.ENTRANCE
                n.startsWith("dyn_portrait_") -> SpineRole.PORTRAIT
                n.startsWith("dyn_illust_") || n.startsWith("dyn_") -> SpineRole.DYNAMIC
                n.startsWith("build_") || h.startsWith("build_") -> SpineRole.BASE
                h == "back" || h.startsWith("back_") -> SpineRole.BACK
                h == "front" || h.startsWith("front_") -> SpineRole.FRONT
                n.startsWith("back_") -> SpineRole.BACK
                n.startsWith("front_") -> SpineRole.FRONT
                n.startsWith("char_") && (path.startsWith("chararts/") || path.startsWith("skinpack/") || path.startsWith("charpack/")) -> SpineRole.BATTLE
                else -> SpineRole.OTHER
            }
        }

        private fun Map<String, Any?>?.f(key: String): Float = (this?.get(key) as? Number)?.toFloat() ?: 0f

        private const val SCREEN_W = 1920f
        private const val SCREEN_H = 1080f

        private val INTERESTING = setOf(
            ClassId.TEXTURE_2D, ClassId.MATERIAL, ClassId.GAME_OBJECT, ClassId.TEXT_ASSET, ClassId.SPRITE,
            ClassId.AUDIO_CLIP, ClassId.MONO_BEHAVIOUR,
        )
    }
}
