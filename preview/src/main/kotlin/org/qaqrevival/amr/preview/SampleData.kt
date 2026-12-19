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

    val operators: List<Operator> get() = catalog.operators
    val catalogDate: String get() = catalog.generatedAt

    private val featured = listOf(
        "char_002_amiya", "char_103_angel", "char_010_chen", "char_113_cqbw", "char_003_kalts", "char_017_huang",
        "char_172_svrash", "char_180_amgoat", "char_350_surtr", "char_102_texas", "char_140_whitew", "char_263_skadi",
        "char_2014_nian", "char_2015_dusk", "char_249_mlyss", "char_1035_wisdel", "char_358_lisa", "char_391_rosmon",
        "char_129_bluep", "char_1012_skadi2",
    )
    private val authors = listOf("夜航船", "Kuro", "白面鸮的咖啡", "", "Sora_Mods", "鱼丸", "")

    /** Mods with their pictures written under [dir]. */
    fun mods(dir: File): List<LibraryMod> {
        val byId = operators.associateBy { it.id }
        val out = ArrayList<LibraryMod>()
        var index = 0
        fun add(
            name: String,
            characters: List<String> = emptyList(),
            skins: List<String> = emptyList(),
            tags: List<String>,
            files: List<ModFile>,
            previews: Int = 1,
            enabled: Boolean = false,
            warnings: List<ModWarning> = emptyList(),
            description: String = "",
            label: String = name,
        ) {
            val id = "mod%03d".format(index)
            val names = (0 until previews).map { "p$it.jpg" }
            names.forEachIndexed { n, file -> writePicture(File(dir, "$id/previews/$file"), label, index * 3 + n, wide = (index + n) % 4 == 3) }
            out += LibraryMod(
                ModInfo(
                    id = id,
                    name = name,
                    author = authors[index % authors.size],
                    description = description,
                    source = "$name.zip",
                    importedAt = now - index * DAY / 3,
                    characters = characters,
                    skins = skins,
                    tags = tags,
                    files = files,
                    previews = names,
                    warnings = warnings,
                ),
                ModState(enabled = enabled, priority = index),
            )
            index++
        }
        fun bundle(logical: String?, size: Long, changed: Int = 6, added: Int = 0) = ModFile(
            path = (logical ?: "unknown_$index.ab").substringAfterLast('/'),
            logical = logical,
            size = size,
            sha1 = "sha${index}_${logical.hashCode()}",
            delta = if (logical == null) null else List(changed) { it.toLong() },
            added = added,
            origin = "mod/${(logical ?: "unknown.ab").substringAfterLast('/')}",
        )

        featured.mapNotNull { byId[it] }.forEachIndexed { i, op ->
            val outfit = op.skins.filter { !it.isDefault }.getOrNull(i % 3)
            if (outfit != null) {
                add(
                    name = "${op.name}「${outfit.name}」动态立绘重绘",
                    characters = listOf(op.id),
                    skins = listOf(outfit.id),
                    tags = listOf(ContentTypes.SKIN, ContentTypes.DYNAMIC),
                    files = listOf(bundle("skinpack/${op.id}.ab", 18_400_000L + i * 731_000, 9), bundle("arts/dynchars/${op.id}_${outfit.id.substringAfter('@').replace('#', '_')}.ab", 9_200_000L, 4, 2)),
                    previews = 1 + i % 3,
                    enabled = i % 3 == 0,
                    label = op.name,
                    description = if (i == 0) "替换皮肤立绘与动态立绘，小人未改动。\n使用前请先在游戏内下载该皮肤的资源。" else "",
                )
            }
            add(
                name = "${op.name} 精二立绘 高清重制",
                characters = listOf(op.id),
                tags = listOf(ContentTypes.ILLUSTRATION) + if (i % 4 == 0) listOf(ContentTypes.CHIBI) else emptyList(),
                files = listOf(bundle("chararts/${op.id}.ab", 6_100_000L + i * 212_000, 3)),
                previews = if (i % 5 == 4) 0 else 1,
                enabled = i % 4 == 1,
                label = op.name,
                warnings = if (i == 5) listOf(ModWarning(ModWarning.NO_CHANGE, "${op.id}.ab")) else emptyList(),
            )
        }
        byId["char_002_amiya"]?.let { op ->
            add(
                name = "阿米娅 立绘替换（另一版）",
                characters = listOf(op.id),
                tags = listOf(ContentTypes.ILLUSTRATION),
                files = listOf(bundle("chararts/${op.id}.ab", 5_900_000L, 2)),
                enabled = true,
                label = op.name,
            )
        }
        add(
            name = "罗德岛主界面 · 深海主题",
            tags = listOf(ContentTypes.HOME, ContentTypes.UI),
            files = listOf(bundle("arts/ui/homebackground/wrapper/bg_rhodes_day.ab", 22_000_000L, 5), bundle("ui/main_menu.ab", 3_400_000L, 12)),
            previews = 2,
            enabled = true,
            label = "深海",
        )
        add(
            name = "生于黑夜 剧情 CG 高清化",
            tags = listOf(ContentTypes.CG),
            files = List(6) { bundle("avg/imgs/avg_32_${it + 1}.ab", 4_100_000L + it * 90_000, 1) },
            label = "CG",
        )
        add(
            name = "Windows 版干员立绘包（平台不符）",
            characters = listOfNotNull(byId["char_103_angel"]?.id),
            tags = listOf(ContentTypes.ILLUSTRATION),
            files = listOf(bundle("chararts/char_103_angel.ab", 7_700_000L, 3)),
            warnings = listOf(ModWarning(ModWarning.PLATFORM, "char_103_angel.ab", "Windows")),
            label = "PC",
        )
        add(
            name = "unknown_pack_2024",
            tags = listOf(ContentTypes.OTHER),
            files = listOf(bundle(null, 1_200_000L)),
            previews = 0,
            warnings = listOf(ModWarning(ModWarning.UNRESOLVED, "unknown_pack.ab")),
        )
        return out
    }

    /** What the game would hold for the enabled [mods]. */
    fun applied(mods: List<LibraryMod>, except: Set<String> = emptySet()): AppliedState {
        val layers = LinkedHashMap<String, MutableList<Pair<LibraryMod, ModFile>>>()
        for (mod in mods.filter { it.enabled && it.id !in except }.sortedBy { it.state.priority }) {
            for (file in mod.info.files) file.logical?.let { layers.getOrPut(it) { ArrayList() } += mod to file }
        }
        val bundles = layers.entries.associate { (logical, list) ->
            logical.lowercase() to AppliedBundle(
                logical = logical,
                physical = logical.replace('/', '_'),
                originalMd5 = "md5",
                originalSize = list.first().second.size - 400_000,
                outputMd5 = "out",
                outputSize = list.maxOf { it.second.size },
                layers = list.map { "${it.first.id}:${it.second.sha1}" },
                versionId = VERSION,
                appliedAt = now,
                conflicts = if (list.size > 1) listOf("对象 -7421893355210 同时被 ${list.joinToString("、") { it.first.info.name }} 修改，生效：${list.last().first.info.name}") else emptyList(),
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
        LogEntry(now - 9_000_000, "I", "导入 能天使「新约」动态立绘重绘：2 个文件"),
        LogEntry(now - 8_600_000, "I", "应用 MOD：替换 3 个文件"),
        LogEntry(now - 7_200_000, "W", "chararts/char_017_huang.ab：MOD 与当前游戏文件相同，无需替换"),
        LogEntry(now - 3_600_000, "E", "处理 skinpack/char_113_cqbw.ab 失败: 原始文件的备份丢失，请在游戏内「修复资源」后重新启用"),
        LogEntry(now - 1_200_000, "I", "恢复 MOD：替换 5 个文件，1 处冲突"),
        LogEntry(now - 60_000, "I", "干员列表已更新：412 名"),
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
