package org.qaqrevival.amr.unity

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.audio.AudioDecoder
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.spine.ClippingAttachment
import org.qaqrevival.amr.unity.spine.SkeletonBinary
import org.qaqrevival.amr.unity.spine.SkeletonJson
import org.qaqrevival.amr.unity.spine.SpineAnimator
import org.qaqrevival.amr.unity.spine.SpineAtlas
import org.qaqrevival.amr.unity.spine.SpineMesh
import java.io.File

/**
 * Reads what the viewer shows from real bundles: `-Pamr.bundles=<game AB dir>` scans skins,
 * operators and dynamic artwork; `-Pamr.samples=<dir of .ab>` scans every bundle in a folder.
 * With `-Pamr.dump=<dir>` decoded sounds are written there.
 */
class ViewerContentTest {
    private val root = System.getProperty("amr.bundles")?.let(::File)?.takeIf { it.isDirectory }
    private val samples = System.getProperty("amr.samples")?.let(::File)?.takeIf { it.isDirectory }
    private val dump = System.getProperty("amr.dump")?.let(::File)

    private fun files(): List<File> {
        val list = ArrayList<File>()
        samples?.listFiles()?.filter { it.name.endsWith(".ab") }?.let(list::addAll)
        root?.let { dir ->
            list += File(dir, "arts/dynchars").listFiles().orEmpty().filter { it.name.endsWith(".ab") }
            list += File(dir, "skinpack").listFiles().orEmpty().filter { it.name.endsWith(".ab") }.sortedBy { it.name }.take(25)
            list += File(dir, "chararts").listFiles().orEmpty().filter { it.name.endsWith(".ab") }.sortedBy { it.name }.take(25)
            list += File(dir, "avg/characters").listFiles().orEmpty().filter { it.name.endsWith(".ab") }.take(5)
            list += File(dir, "audio/sound_beta_2").walkTopDown().filter { it.name.endsWith(".ab") }.take(4)
        }
        return list
    }

    @Test
    fun readsOnlyTexturesFromTheRedirectedSummonEffect() {
        val inputs = mapOf("token_10039_ulpia_block" to "btl_pfb_fx_token_2", "token_10055_phatm2_mndclv" to "phatm2")
        assumeTrue(samples != null && (inputs.keys + inputs.values).all { samples.resolve("$it.ab").isFile })
        fun file(id: String) = BundleFile.read(samples!!.resolve("$id.ab").readBytes())
        for ((skin, pack) in inputs) {
            val targets = BundleContents.read(file(skin)).effectTargets()
            assertEquals(1, targets.size)
            val effects = requireNotNull(BundleContents.effectImages(file(pack), targets))
            assertTrue(effects.effectOnly)
            assertEquals(1, effects.images.size)
            assertTrue(effects.texture(effects.images.single().texture.color) != null)
            assertTrue(BundleContents.effectImages(file(pack), setOf("not/present.prefab")) == null)
        }
    }

    @Test
    fun zeroMixKeepsTheForearmAndHandAttachedDuringAttack() {
        val file = samples?.resolve("token_10030_mlyss_wtrman.ab")
        assumeTrue("set -Pamr.samples to the summon bundle directory", file?.isFile == true)
        val contents = BundleContents.read(BundleFile.read(file!!.readBytes()))
        val rig = contents.spines.single { it.name.contains("ambienceSynesthesia#6", ignoreCase = true) }
        val atlas = SpineAtlas.parse(contents.textBytes(rig.atlas)!!.toString(Charsets.UTF_8))
        val data = SkeletonBinary(atlas).read(contents.textBytes(rig.skel)!!)
        val animator = SpineAnimator(data)
        val forearm = animator.skeleton.bones.single { it.data.name == "F_Forearm_L" }
        val hand = animator.skeleton.bones.single { it.data.name == "F_Hand_L" }
        animator.play("Default")
        animator.apply()
        animator.play("A_Attack", loop = false)
        val attack = requireNotNull(animator.current)
        val heights = (0..48).map { frame ->
            animator.seek(attack.duration * frame / 48f)
            animator.apply()
            for (bone in listOf(forearm, hand)) {
                val parent = requireNotNull(bone.parent)
                assertEquals(parent.worldX + parent.a * bone.x + parent.b * bone.y, bone.worldX, 0.001f)
                assertEquals(parent.worldY + parent.c * bone.x + parent.d * bone.y, bone.worldY, 0.001f)
            }
            hand.worldY
        }
        assertTrue(heights.max() - heights.min() > 1f)
    }

    @Test
    fun readsSpinesPicturesAndSounds() {
        assumeTrue("set -Pamr.bundles or -Pamr.samples to run", root != null || samples != null)
        val decoder = AudioDecoder { File("../app/src/main/assets/vorbis_setups.bin").takeIf { it.isFile }?.inputStream() }
        var skeletons = 0
        var failures = 0
        var clipping = 0
        var sounds = 0
        val mesh = SpineMesh()
        for (file in files()) {
            val contents = BundleContents.read(BundleFile.read(file), consume = true)
            val line = StringBuilder("${file.name}: ")
            for (spine in contents.spines) {
                try {
                    val atlas = SpineAtlas.parse(contents.textBytes(spine.atlas)!!.toString(Charsets.UTF_8))
                    val skel = contents.textBytes(spine.skel)!!
                    val data = if (skel.first() == '{'.code.toByte()) SkeletonJson(atlas).read(skel.toString(Charsets.UTF_8)) else SkeletonBinary(atlas).read(skel)
                    data.skins.forEach { skin -> skin.forEach { _, _, a -> if (a is ClippingAttachment) clipping++ } }
                    val animator = SpineAnimator(data)
                    val sizes = IntArray(atlas.pages.size) { 1024 }
                    for (animation in data.animations) {
                        animator.play(animation.name)
                        var t = 0f
                        while (t <= animation.duration + 0.1f) {
                            animator.update(1 / 15f)
                            animator.apply()
                            mesh.build(animator.skeleton, sizes, sizes)
                            t += 1 / 15f
                        }
                        check(mesh.minX.isFinite() && mesh.maxY.isFinite()) { "${spine.name}/${animation.name}: bad bounds" }
                    }
                    skeletons++
                    line.append("${spine.role}:${spine.name}[${data.animations.joinToString(",") { it.name }}] pages=${spine.pages.count { it != null }}/${atlas.pages.size} ")
                } catch (e: Exception) {
                    failures++
                    line.append("FAIL ${spine.name}: $e ")
                }
            }
            line.append("images=${contents.images.size}(${contents.images.count { it.primary }} main) faces=${contents.faces.size} texts=${contents.texts.size}")
            for (sound in contents.sounds.take(3)) {
                val decoded = decoder.decode(contents.audioData(sound.ref)!!)
                if (decoded != null) {
                    sounds++
                    dump?.let { dir ->
                        dir.mkdirs()
                        File(dir, "${file.nameWithoutExtension}_${sound.name}.${decoded.extension}").writeBytes(decoded.bytes)
                    }
                } else {
                    line.append(" sound ${sound.name} not decoded")
                }
            }
            if (contents.sounds.isNotEmpty()) line.append(" sounds=${contents.sounds.size}")
            println(line)
        }
        println("skeletons=$skeletons failures=$failures clipping=$clipping sounds=$sounds")
        assertTrue("$failures skeletons failed", failures == 0)
    }
}
