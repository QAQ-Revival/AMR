package org.qaqrevival.amr.preview

import kotlinx.serialization.Serializable
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.awt.Color as AwtColor
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.LogEntry
import org.qaqrevival.amr.engine.AppliedBundle
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModWarning
import org.qaqrevival.amr.privileged.RemoteEntry
import java.io.File

@Serializable
private data class Catalog(val generatedAt: String = "", val operators: List<Operator> = emptyList())

/** A made-up library over the real operator catalog, good enough to judge the screens by. */
object SampleData {
    const val VERSION = "25-12-10-09-32-41-a1b2c3"
    private const val DAY = 86_400_000L
    private val now = 1_797_700_000_000L

    private val catalog: Catalog by lazy {
        val text = SampleData::class.java.getResourceAsStream("/catalog/operators.json")?.use { it.readBytes().decodeToString() }
        text?.let { AppJson.decodeFromString(Catalog.serializer(), it) } ?: Catalog()
    }

    val resources by lazy {
        val text = checkNotNull(SampleData::class.java.getResourceAsStream("/catalog/resources.json")).use { it.readBytes().decodeToString() }
        AppJson.decodeFromString(org.qaqrevival.amr.catalog.ResourceCatalog.serializer(), text)
    }

    val operators: List<Operator> get() = catalog.operators
    val catalogDate: String get() = catalog.generatedAt

    private val featured = listOf(
        "char_002_amiya", "char_103_angel", "char_010_chen", "char_113_cqbw", "char_003_kalts", "char_017_huang",
        "char_172_svrash", "char_180_amgoat", "char_350_surtr", "char_102_texas", "char_140_whitew", "char_263_skadi",
        "char_2014_nian", "char_2015_dusk", "char_249_mlyss", "char_1035_wisdel", "char_358_lisa", "char_391_rosmon",
        "char_129_bluep", "char_1012_skadi2",
    )
    private val authors = listOf("夜航船", "Kuro", "白面鸮的咖啡", "", "Sora_Mods", "鱼丸", "")

    /** Versions with their pictures written under [dir], one per part of each bundle, grouped into the imports that brought them. */
    fun mods(dir: File): List<LibraryMod> {
        val byId = operators.associateBy { it.id }
        val out = ArrayList<LibraryMod>()
        var index = 0
        fun bundle(logical: String?, size: Long, changed: Int = 6, added: Int = 0) = ModFile(
            path = (logical ?: "unknown_$index.ab").substringAfterLast('/'),
            logical = logical,
            size = size,
            sha1 = "sha${index}_${logical.hashCode()}",
            delta = if (logical == null) null else List(changed + added) { it.toLong() },
            origin = "mod/${(logical ?: "unknown.ab").substringAfterLast('/')}",
        )
        fun add(
            name: String,
            batch: String,
            age: Long,
            file: ModFile,
            parts: List<String> = emptyList(),
            characters: List<String> = emptyList(),
            skins: List<String> = emptyList(),
            previews: Int = 1,
            enabled: Boolean = false,
            warnings: List<ModWarning> = emptyList(),
            description: String = "",
            author: String = "",
            label: String = name,
            source: String = "$name.zip",
        ) {
            val id = "mod%03d".format(index)
            val story = file.logical?.startsWith("avg/") == true
            val names = (0 until previews).map { if (story) "story-${label.hashCode()}-$it.jpg" else "p$it.jpg" }
            names.forEachIndexed { n, picture ->
                writePicture(File(dir, "$id/previews/$picture"), label, index * 3 + n, wide = story || (index + n) % 4 == 3)
            }
            out += LibraryMod(
                ModInfo(
                    id = id,
                    name = name,
                    author = author,
                    description = description,
                    source = source,
                    importedAt = now - age - index * 1000L,
                    characters = characters,
                    skins = skins,
                    tags = listOf(ContentTypes.classify(file.logical)),
                    file = file,
                    parts = parts,
                    cut = parts.isNotEmpty() && !story && file.logical?.startsWith("arts/dynchars/") != true,
                    previews = names,
                    warnings = warnings,
                    batch = batch,
                ),
                inUse = enabled,
            )
            index++
        }

        /** A version for each of [parts] of one bundle, as an import cuts it. */
        fun addParts(name: String, batch: String, age: Long, logical: String, size: Long, parts: List<String>, op: Operator, used: Set<Int>, author: String, previews: Int = 0) =
            parts.forEachIndexed { n, part ->
                add(name, batch, age, bundle(logical, size / parts.size, 3 + n), listOf(part), listOf(op.id), previews = previews, enabled = n in used, label = op.name, author = author)
            }
        fun outfit(op: Operator) = op.skins.firstOrNull { !it.isDefault }?.illust?.removePrefix("illust_")

        // A pack: one import, one name, a version per part.
        val pack = "制冰机合集"
        featured.take(9).mapNotNull { byId[it] }.forEachIndexed { i, op ->
            addParts(pack, "pack", DAY / 3, "chararts/${op.id}.ab", 6_100_000L + i * 212_000, listOf("art:${op.id}_2", "battle:${op.id}", "base:${op.id}"), op, if (i % 4 == 0) setOf(0, 1) else emptySet(), "制冰机", previews = 1)
            val stem = outfit(op)
            if (stem != null && i % 3 != 2) addParts(pack, "pack", DAY / 3, "skinpack/${op.id}.ab", 18_400_000L + i * 731_000, listOf("art:$stem", "battle:$stem"), op, if (i % 3 == 0) setOf(0) else emptySet(), "制冰机", previews = 1)
            if (stem != null && i % 2 == 0) {
                add(
                    pack, "pack", DAY / 3, bundle("arts/dynchars/$stem.ab", 9_200_000L, 4, 2), listOf("dynamic:$stem"),
                    listOf(op.id), label = op.name, author = "制冰机",
                    warnings = if (i == 4) listOf(ModWarning(ModWarning.NO_CHANGE, "${op.id}.ab")) else emptyList(),
                )
            }
            if (i < 3) add(pack, "pack", DAY / 3, bundle("audio/sound_beta_2/voice_cn/${op.id}.ab", 2_300_000L, 40), characters = listOf(op.id), previews = 0, enabled = i == 0, author = "制冰机")
        }
        add(pack, "pack", DAY / 3, bundle("arts/charavatars/avatar_hub.ab", 12_000_000L, 31), previews = 1, label = "头像", author = "制冰机")
        add(pack, "pack", DAY / 3, bundle("arts/ui/hometheme/common.ab", 22_000_000L, 5), enabled = true, label = "深海", author = "制冰机")

        // An outfit redraw: its artwork, and the animated one in a file of its own.
        byId["char_002_amiya"]?.let { op ->
            val name = "阿米娅皮肤重绘"
            val stem = outfit(op) ?: return@let
            add(name, "amiya", 2 * DAY, bundle("skinpack/${op.id}.ab", 17_900_000L, 7), listOf("art:$stem"), listOf(op.id), label = op.name, author = "夜航船",
                description = "替换皮肤立绘与动态立绘，小人未改动。\n使用前请先在游戏内下载该皮肤的资源。", previews = 2)
            add(name, "amiya", 2 * DAY, bundle("arts/dynchars/$stem.ab", 8_800_000L, 4, 2), listOf("dynamic:$stem"), listOf(op.id), enabled = true, label = op.name, author = "夜航船")
        }
        // Loose files, each its own import.
        featured.drop(9).take(4).mapNotNull { byId[it] }.forEachIndexed { i, op ->
            add("${op.name} 精二立绘 高清重制", "single$i", (4 + i) * DAY, bundle("chararts/${op.id}.ab", 6_100_000L + i * 212_000, 3), listOf("art:${op.id}_2"), listOf(op.id), enabled = i == 1, label = op.name, author = authors[i % authors.size], source = "${op.id}.ab")
        }
        add(
            "Windows 版干员立绘包（平台不符）", "pc", 9 * DAY, bundle("chararts/char_103_angel.ab", 7_700_000L, 3), listOf("art:char_103_angel_2"), listOf("char_103_angel"),
            warnings = listOf(ModWarning(ModWarning.PLATFORM, "char_103_angel.ab", "Windows")), label = "PC",
        )
        fun story(name: String, batch: String, age: Long, stem: String, size: Long, characters: List<String> = emptyList(), enabled: Boolean = false, label: String, author: String = "") =
            add(name, batch, age, bundle("avg/characters/$stem.ab", size, 2), listOf("story:$stem"), characters, enabled = enabled, label = label, author = author)
        story("NPC 083 立绘重绘", "npc", 5 * DAY, "avg_npc_083", 1_300_000L, enabled = true, label = "NPC", author = "鱼丸")
        story("NPC 083 换色版", "npc2", 6 * DAY, "avg_npc_083", 1_250_000L, label = "NPC")
        story("NPC 012 高清", "npc3", 7 * DAY, "avg_npc_012_1", 900_000L, label = "NPC")
        story("剧情立绘重绘", "portrait", DAY, "avg_1013_spchen_1", 1_250_000L, listOf("char_1013_chen2"), label = "陈")
        story("剧情立绘重绘", "portrait", DAY, "avg_1012_skadisp_1", 1_300_000L, listOf("char_1012_skadi2"), label = "浊心")
        story("凯尔希 剧情立绘", "kalts-story", DAY, "avg_003_kalts_1", 1_300_000L, listOf("char_003_kalts"), label = "凯尔希")
        for ((name, album) in listOf("多索雷斯假日 高清化" to "avg_img_20_0", "未许之地 高清化" to "asp_68_0")) {
            for (picture in resources.textures[album]?.values?.take(3) ?: listOf(album)) {
                add(name, "cg", DAY, bundle("avg/imgs/$album.ab", 2_500_000L), listOf("cg:$picture"), label = picture.takeLast(6))
            }
        }
        for (n in listOf(2, 17, 18, 19, 20)) {
            add("黑流树海 高清化", "rogue", DAY, bundle("avg/images/pic_rogue_6_${n}.ab", 4_100_000L), listOf("cg:pic_rogue_6_$n"), enabled = n < 19, label = "CG $n")
        }
        add("unknown_pack_2024", "unknown", 14 * DAY, bundle(null, 1_200_000L), previews = 0, warnings = listOf(ModWarning(ModWarning.UNRESOLVED, "unknown_pack.ab")))
        return out.sortedByDescending { it.info.importedAt }
    }

    /** What the game would hold for the versions of [mods] in use. */
    fun applied(mods: List<LibraryMod>, except: Set<String> = emptySet()): AppliedState {
        val files = mods.filter { it.inUse && it.id !in except && !it.info.unresolved }.groupBy { it.info.file.logical!! }
        val bundles = files.entries.associate { (logical, list) ->
            logical.lowercase() to AppliedBundle(
                logical = logical,
                physical = logical.replace('/', '_'),
                originalMd5 = "md5",
                originalLocation = if (logical == "chararts/char_002_amiya.ab") org.qaqrevival.amr.engine.OriginalLocation.APK
                    else org.qaqrevival.amr.engine.OriginalLocation.DOWNLOADED,
                originalSize = list.first().info.file.size - 400_000,
                outputMd5 = "out",
                outputSize = list.maxOf { it.info.file.size },
                layers = list.map { it.layerKey },
                versionId = VERSION,
                appliedAt = now,
            )
        }
        return AppliedState("com.hypergryph.arknights", VERSION, 2561, bundles, now)
    }

    val found: List<RemoteEntry> = listOf(
        RemoteEntry("能天使_新约皮肤_v2.zip", "/storage/emulated/0/Download/QQ/能天使_新约皮肤_v2.zip", false, 48_200_000, now - DAY),
        RemoteEntry("skadi2_dyn_illust_超长文件名测试_final_final_v3_修正版.7z", "/storage/emulated/0/Android/data/com.tencent.mobileqq/Tencent/QQfile_recv/skadi2_dyn_illust_超长文件名测试_final_final_v3_修正版.7z", false, 131_000_000, now - 3 * DAY),
        RemoteEntry("char_2014_nian.ab", "/storage/emulated/0/Download/char_2014_nian.ab", false, 6_400_000, now - 5 * DAY),
        RemoteEntry("主界面合集.rar", "/storage/emulated/0/Download/WeiXin/主界面合集.rar", false, 220_000_000, now - 9 * DAY),
    )

    val logs: List<LogEntry> = listOf(
        LogEntry(now - 9_000_000, "I", "导入 MOD · 能天使「新约」\n立绘重绘.zip / chararts/char_103_exusiai.ab", "导入"),
        LogEntry(now - 8_600_000, "I", "已写入 · 令\nchararts/char_2023_ling.ab\n制冰机合集", "应用"),
        LogEntry(now - 7_200_000, "W", "跳过 · 煌\nchararts/char_017_huang.ab 与游戏原版相同", "导入"),
        LogEntry(now - 3_600_000, "E", "处理皮肤失败\nskinpack/char_113_cqbw.ab\n找不到原始备份", "还原"),
        LogEntry(now - 1_200_000, "W", "解压密码错误\n立绘合集 / 皮肤.zip", "解压"),
        LogEntry(now - 60_000, "I", "Shizuku · UID 2000\n127 ms", "授权"),
    )

    /** A stand-in for mod artwork: a tinted gradient with the subject's name. */
    private fun writePicture(file: File, label: String, seed: Int, wide: Boolean) {
        if (file.isFile) return
        val width = if (wide) 1280 else 900
        val height = if (wide) 720 else 1200
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val hue = (seed * 53 % 360) / 360f
        g.paint = GradientPaint(0f, 0f, AwtColor.getHSBColor(hue, 0.42f, 0.96f), width.toFloat(), height.toFloat(), AwtColor.getHSBColor((hue + 0.13f) % 1f, 0.62f, 0.62f))
        g.fillRect(0, 0, width, height)
        g.color = AwtColor(255, 255, 255, 40)
        g.fillOval((width * 0.2f).toInt(), (height * 0.36f - width * 0.3f).toInt(), (width * 0.6f).toInt(), (width * 0.6f).toInt())
        g.fillOval((width * -0.12f).toInt(), (height * 1.05f - width * 0.62f).toInt(), (width * 1.24f).toInt(), (width * 1.24f).toInt())
        g.font = Font("Microsoft YaHei", Font.BOLD, width / 7)
        g.color = AwtColor(255, 255, 255, 235)
        val text = label.take(6)
        g.drawString(text, (width - g.fontMetrics.stringWidth(text)) / 2, (height * 0.82f).toInt())
        g.dispose()
        file.parentFile.mkdirs()
        ImageIO.write(image, "jpg", file)
    }
}
