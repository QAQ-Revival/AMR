package org.qaqrevival.amr.game

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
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

/** Paths of one client on shared storage. */
class GamePaths(
    val server: GameServer,
    val storageRoot: String = "/storage/emulated/${Process.myUid() / 100_000}",
) {
    val dataRoot = "$storageRoot/Android/data/${server.packageName}"
    val filesRoot = "$dataRoot/files"
    val bundles = "$filesRoot/Bundles"
    val hotUpdateList = "$bundles/hot_update_list.json"
    val persistentResList = "$bundles/persistent_res_list.json"

    fun bundle(physical: String): String = "$bundles/${physical.trimStart('/')}"

    /** Inside the APK the shipped bundles live here. */
    val apkBundlePrefix = "assets/AB/Android/"
}

object GameInstalls {
    fun find(context: Context): List<InstalledGame> = GameServer.entries.mapNotNull { find(context, it) }

    fun find(context: Context, server: GameServer): InstalledGame? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(server.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(server.packageName, 0)
        }
        InstalledGame(
            server,
            info.versionName.orEmpty(),
            info.longVersionCode,
            info.applicationInfo?.sourceDir.orEmpty(),
            info.lastUpdateTime,
        )
    }.getOrNull()

    fun launchIntent(context: Context, server: GameServer): Intent? =
        context.packageManager.getLaunchIntentForPackage(server.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
