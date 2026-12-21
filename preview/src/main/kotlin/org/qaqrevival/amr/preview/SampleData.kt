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
import org.qaqrevival.amr.library.ModState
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

    /** Mods with their pictures written under [dir]: every bundle a mod, grouped into the imports that brought them. */
    fun mods(dir: File): List<LibraryMod> {
        val byId = operators.associateBy { it.id }
        val out = ArrayList<LibraryMod>()
        var index = 0
        fun bundle(logical: String?, size: Long, changed: Int = 6, added: Int = 0) = ModFile(
            path = (logical ?: "unknown_$index.ab").substringAfterLast('/'),
            logical = logical,
            size = size,
            sha1 = "sha${index}_${logical.hashCode()}",
            delta = if (logical == null) null else List(changed) { it.toLong() },
            added = added,
            origin = "mod/${(logical ?: "unknown.ab").substringAfterLast('/')}",
        )
        fun add(
            name: String,
            batch: String,
            age: Long,
            files: List<ModFile>,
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
            val story = files.any { it.logical?.startsWith("avg/") == true }
            val names = (0 until previews).map { if (story) "story-${label.hashCode()}-$it.jpg" else "p$it.jpg" }
            names.forEachIndexed { n, file ->
                writePicture(File(dir, "$id/previews/$file"), label, index * 3 + n, wide = story || (index + n) % 4 == 3)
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
                    tags = ContentTypes.of(files),
                    files = files,
                    previews = names,
                    warnings = warnings,
                    batch = batch,
                ),
                ModState(enabled = enabled, priority = index),
            )
            index++
        }

        // A pack: one import, one name, a mod per bundle.
        val pack = "制冰机合集"
        featured.take(9).mapNotNull { byId[it] }.forEachIndexed { i, op ->
            add(pack, "pack", DAY / 3, listOf(bundle("chararts/${op.id}.ab", 6_100_000L + i * 212_000, 3)), listOf(op.id), enabled = i % 4 == 0, label = op.name, author = "制冰机")
            if (i % 3 != 2) {
                add(pack, "pack", DAY / 3, listOf(bundle("skinpack/${op.id}.ab", 18_400_000L + i * 731_000, 9)), listOf(op.id), enabled = i % 3 == 0, label = op.name, author = "制冰机")
            }
            val outfit = op.skins.firstOrNull { !it.isDefault }
            if (outfit != null && i % 2 == 0) {
                add(
                    pack, "pack", DAY / 3,
                    listOf(bundle("arts/dynchars/${outfit.id.replace('@', '_')}.ab", 9_200_000L, 4, 2)),
                    listOf(op.id), listOf(outfit.id), label = op.name, author = "制冰机",
                    warnings = if (i == 4) listOf(ModWarning(ModWarning.NO_CHANGE, "${op.id}.ab")) else emptyList(),
                )
            }
            if (i < 3) add(pack, "pack", DAY / 3, listOf(bundle("audio/sound_beta_2/voice_cn/${op.id}.ab", 2_300_000L, 40)), listOf(op.id), previews = 0, enabled = i == 0, author = "制冰机")
        }
        add(pack, "pack", DAY / 3, listOf(bundle("arts/charavatars/avatar_hub.ab", 12_000_000L, 31)), previews = 1, label = "头像", author = "制冰机")
        add(pack, "pack", DAY / 3, listOf(bundle("arts/ui/hometheme/common.ab", 22_000_000L, 5)), enabled = true, label = "深海", author = "制冰机")

        // An outfit redraw: two bundles, so two mods under one name.
        byId["char_002_amiya"]?.let { op ->
            val outfit = op.skins.firstOrNull { !it.isDefault }
            val name = "阿米娅${outfit?.let { "「${it.name}」" }.orEmpty()}重绘"
            add(name, "amiya", 2 * DAY, listOf(bundle("skinpack/${op.id}.ab", 17_900_000L, 7)), listOf(op.id), enabled = true, label = op.name, author = "夜航船",
                description = "替换皮肤立绘与动态立绘，小人未改动。\n使用前请先在游戏内下载该皮肤的资源。", previews = 2)
            if (outfit != null) {
                add(name, "amiya", 2 * DAY, listOf(bundle("arts/dynchars/${outfit.id.replace('@', '_')}.ab", 8_800_000L, 4, 2)), listOf(op.id), listOf(outfit.id), enabled = true, label = op.name, author = "夜航船")
            }
        }
        // Loose files, each its own import.
        featured.drop(9).take(4).mapNotNull { byId[it] }.forEachIndexed { i, op ->
            add("${op.name} 精二立绘 高清重制", "single$i", (4 + i) * DAY, listOf(bundle("chararts/${op.id}.ab", 6_100_000L + i * 212_000, 3)), listOf(op.id), enabled = i == 1, label = op.name, author = authors[i % authors.size], source = "${op.id}.ab")
        }
        add(
            "Windows 版干员立绘包（平台不符）", "pc", 9 * DAY, listOf(bundle("chararts/char_103_angel.ab", 7_700_000L, 3)), listOfNotNull(byId["char_103_angel"]?.id),
            warnings = listOf(ModWarning(ModWarning.PLATFORM, "char_103_angel.ab", "Windows")), label = "PC",
        )
        // From before imports were recorded: several bundles in one mod, no import to belong to.
        // Two portraits of one NPC switched on at once, to show how stacking is flagged.
        add("NPC 083 立绘重绘", "npc", 5 * DAY, listOf(bundle("avg/characters/avg_npc_083.ab", 1_300_000L, 2)), enabled = true, label = "NPC", author = "鱼丸")
        add("NPC 083 换色版", "npc2", 6 * DAY, listOf(bundle("avg/characters/avg_npc_083.ab", 1_250_000L, 2)), enabled = true, label = "NPC")
        add("NPC 012 高清", "npc3", 7 * DAY, listOf(bundle("avg/characters/avg_npc_012_1.ab", 900_000L, 2)), label = "NPC")
        add("剧情立绘重绘", "portrait", DAY, listOf(bundle("avg/characters/avg_1013_spchen_1.ab", 1_250_000L)), listOf("char_1013_chen2"), label = "陈")
        add("剧情立绘重绘", "portrait", DAY, listOf(bundle("avg/characters/avg_1012_skadisp_1.ab", 1_300_000L)), listOf("char_1012_skadi2"), label = "浊心")
        add("凯尔希 剧情立绘", "kalts-story", DAY, listOf(bundle("avg/characters/avg_003_kalts_1.ab", 1_300_000L)), listOf("char_003_kalts"), label = "凯尔希")
        add("多索雷斯假日 高清化", "cg", DAY, listOf(bundle("avg/imgs/avg_img_20_0.ab", 8_500_000L)), label = "假日")
        add("未许之地 高清化", "cg", DAY, listOf(bundle("avg/imgs/asp_68_0.ab", 6_800_000L)), label = "未许")
        for (n in listOf(2, 17, 18, 19, 20)) {
            add("黑流树海 高清化", "rogue", DAY, listOf(bundle("avg/images/pic_rogue_6_${n}.ab", 4_100_000L)), enabled = n < 19, label = "CG $n")
        }
        add("unknown_pack_2024", "unknown", 14 * DAY, listOf(bundle(null, 1_200_000L)), previews = 0, warnings = listOf(ModWarning(ModWarning.UNRESOLVED, "unknown_pack.ab")))
        return out.sortedByDescending { it.info.importedAt }
    }

    /** What the game would hold for the enabled [mods]. */
    fun applied(mods: List<LibraryMod>, except: Set<String> = emptySet()): AppliedState {
        val layers = LinkedHashMap<String, MutableList<Pair<LibraryMod, ModFile>>>()
        for (mod in mods.filter { it.enabled && it.id !in except }.sortedBy { it.state.priority }) {
            for (file in mod.info.files) file.logical?.let { layers.getOrPut(it) { ArrayList() } += mod to file }
        }
        val bundles = layers.entries.associate { (logical, list) ->
            val parts = list.flatMap { it.first.state.parts.orEmpty() }
            val conflict = list.size > 1 && (list.any { it.first.state.parts == null } || parts.distinct().size < parts.size)
            logical.lowercase() to AppliedBundle(
                logical = logical,
                physical = logical.replace('/', '_'),
                originalMd5 = "md5",
                originalSize = list.first().second.size - 400_000,
                outputMd5 = "out",
                outputSize = list.maxOf { it.second.size },
                layers = list.map { it.first.layerKey(it.second) },
                versionId = VERSION,
                appliedAt = now,
                conflicts = if (conflict) listOf("对象 -7421893355210 同时被 ${list.joinToString("、") { it.first.info.name }} 修改，生效：${list.last().first.info.name}") else emptyList(),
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
