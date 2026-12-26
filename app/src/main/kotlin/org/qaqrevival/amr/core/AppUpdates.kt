package org.qaqrevival.amr.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.qaqrevival.amr.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub Releases of this app. */
class AppUpdates(
    private val now: () -> Long = System::currentTimeMillis,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val _latest = MutableStateFlow<AppRelease?>(null)
    val latest: StateFlow<AppRelease?> = _latest.asStateFlow()
    private var lastCheck = 0L

    val hasUpdate: Boolean get() = _latest.value?.let { isNewerVersion(it.version, BuildConfig.VERSION_NAME) } == true

    private val lock = Mutex()
    private var retryAfter = 0L
    private val releases = "https://github.com/${BuildConfig.REPOSITORY}/releases"

    private fun connection(url: String) = open(URL(url)).apply {
        connectTimeout = 7_000
        readTimeout = 8_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", "AMR")
    }

    // Read the official latest redirect without following arbitrary links or
    // relying on an API token. Use the same APK name as the release workflow.
    private fun fromReleaseLink(allowMissing: Boolean = false): AppRelease? {
        val page = connection("$releases/latest")
        try {
            page.requestMethod = "HEAD"
            val status = page.responseCode
            if (allowMissing && status == 404) return null
            if (status !in setOf(301, 302, 303, 307, 308)) throw IOException("GitHub HTTP $status")
            val location = page.getHeaderField("Location") ?: throw IOException("Missing GitHub release")
            val link = URL(page.url, location).toExternalForm()
            if (allowMissing && link == releases) return null
            val tag = link.removePrefix("$releases/tag/v")
            if (!link.startsWith("$releases/tag/v") || !STABLE.matches(tag)) throw IOException("Unexpected GitHub release")
            val notes = _latest.value?.takeIf { it.version == tag }?.notes.orEmpty()
            return AppRelease(tag, notes, link, "$releases/download/v$tag/AMR-$tag.apk")
        } finally { page.disconnect() }
    }

    private fun fromApi(): AppRelease? {
        val api = connection("https://api.github.com/repos/${BuildConfig.REPOSITORY}/releases/latest")
        try {
            api.setRequestProperty("Accept", "application/vnd.github+json")
            val status = api.responseCode
            if (status == 404) return null
            if (status == 403 || status == 429) {
                val wait = api.getHeaderField("Retry-After")?.toLongOrNull() ?: 60L
                val reset = api.getHeaderField("X-RateLimit-Reset")?.toLongOrNull() ?: 0L
                retryAfter = maxOf(now() + wait * 1000, reset * 1000)
            }
            if (status != 200) throw IOException("GitHub HTTP $status")
            val root = AppJson.parseToJsonElement(api.inputStream.use { it.readBytes().decodeToString() }).jsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("v")
            require(STABLE.matches(tag))
            require(root["draft"]?.jsonPrimitive?.contentOrNull != "true")
            require(root["prerelease"]?.jsonPrimitive?.contentOrNull != "true")
            val page = "$releases/tag/v$tag"
            val apk = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == "AMR-$tag.apk" }
                ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it == "$releases/download/v$tag/AMR-$tag.apk" }
            return AppRelease(tag, root["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), page, apk)
        } finally { api.disconnect() }
    }

    private fun lookup(time: Long): AppRelease? {
        if (time < retryAfter) return fromReleaseLink()
        val release = try {
            fromApi()
        } catch (_: IOException) {
            return fromReleaseLink()
        } catch (_: IllegalArgumentException) {
            // A proxy may return HTML or a JSON error with HTTP 200.
            return fromReleaseLink()
        }
        // Only treat an API 404 as "no release" if the public page agrees.
        return release ?: fromReleaseLink(allowMissing = true)
    }

    suspend fun check(force: Boolean = false): Result<AppRelease?> = withContext(Dispatchers.IO) {
        lock.withLock {
            val time = now()
            if (time - lastCheck < (if (force) 60_000L else 6 * 3600_000L)) return@withLock Result.success(_latest.value)
            runCatching { lookup(time) }.onSuccess {
                lastCheck = now()
                _latest.value = it
            }
        }
    }

    private companion object {
        val STABLE = Regex("""(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)""")
    }
}
