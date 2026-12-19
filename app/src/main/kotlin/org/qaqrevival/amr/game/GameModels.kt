package org.qaqrevival.amr.game

import androidx.annotation.StringRes
import org.qaqrevival.amr.R

/** Installed Arknights clients this app knows. */
enum class GameServer(val packageName: String, @StringRes val label: Int, @StringRes val shortLabel: Int) {
    OFFICIAL("com.hypergryph.arknights", R.string.server_official, R.string.server_official_short),
    BILIBILI("com.hypergryph.arknights.bilibili", R.string.server_bilibili, R.string.server_bilibili_short),
    GLOBAL("com.YoStarEN.Arknights", R.string.server_global, R.string.server_global_short),
    JAPAN("com.YoStarJP.Arknights", R.string.server_japan, R.string.server_japan_short),
    KOREA("com.YoStarKR.Arknights", R.string.server_korea, R.string.server_korea_short),
    TAIWAN("tw.txwy.and.arknights", R.string.server_taiwan, R.string.server_taiwan_short),
    ;

    companion object {
        fun of(packageName: String?): GameServer? = entries.firstOrNull { it.packageName == packageName }
    }
}

data class InstalledGame(
    val server: GameServer,
    val versionName: String,
    val versionCode: Long,
    val apkPath: String,
    val lastUpdated: Long,
)

data class GameStatus(
    val installed: List<InstalledGame> = emptyList(),
    val server: GameServer? = null,
    val versionId: String? = null,
    val bundleCount: Int = 0,
    val running: Boolean = false,
    val error: String? = null,
) {
    val game: InstalledGame? get() = installed.firstOrNull { it.server == server }
}
