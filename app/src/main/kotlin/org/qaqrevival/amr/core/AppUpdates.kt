package org.qaqrevival.amr.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.qaqrevival.amr.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

data class AppRelease(val version: String, val notes: String, val pageUrl: String, val apkUrl: String?)

/** Checks GitHub Releases of this app. */
class AppUpdates {
    private val _latest = MutableStateFlow<AppRelease?>(null)
    val latest: StateFlow<AppRelease?> = _latest.asStateFlow()
    private var lastCheck = 0L

    val hasUpdate: Boolean get() = _latest.value?.let { newer(it.version, BuildConfig.VERSION_NAME) } == true

    suspend fun check(force: Boolean = false): Result<AppRelease?> = withContext(Dispatchers.IO) {
        if (!force && System.currentTimeMillis() - lastCheck < 6 * 3600_000L) return@withContext Result.success(_latest.value)
        runCatching {
            val connection = URL("https://api.github.com/repos/${BuildConfig.REPOSITORY}/releases/latest").openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "AMR")
            if (connection.responseCode == 404) return@runCatching null
            val root = AppJson.parseToJsonElement(connection.inputStream.use { it.readBytes().decodeToString() }) as JsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("v")
            val apk = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true }
                ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
            AppRelease(
                tag,
                root["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                root["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/${BuildConfig.REPOSITORY}/releases",
                apk,
            )
        }.onSuccess {
            lastCheck = System.currentTimeMillis()
            _latest.value = it
        }
    }

    companion object {
        /** Numeric comparison of dotted versions; suffixes such as `-debug` are ignored. */
        fun newer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
