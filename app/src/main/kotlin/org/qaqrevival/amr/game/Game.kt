package org.qaqrevival.amr.game

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.annotation.StringRes
import org.qaqrevival.amr.R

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
