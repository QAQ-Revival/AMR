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
    private val releases = listOf(BuildConfig.REPOSITORY, "Mira-Tools/AMR", "QAQ-Revival/AMR")
        .distinct().map { "https://github.com/$it/releases" }

    private fun connection(url: String) = open(URL(url)).apply {
        connectTimeout = 7_000
        readTimeout = 8_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", "AMR")
    }

    // During the organisation rename the old latest link can return a 404
    // or redirect to the new latest link. Only request the known GitHub paths.
    private fun fromReleaseLink(allowMissing: Boolean = false): AppRelease? {
        for (base in releases) {
            val page = connection("$base/latest")
            val link = try {
                page.requestMethod = "HEAD"
                val status = page.responseCode
                if (status == 404) continue
                if (status !in setOf(301, 302, 303, 307, 308)) throw IOException("GitHub HTTP $status")
                val location = page.getHeaderField("Location") ?: throw IOException("Missing GitHub release")
                URL(page.url, location).toExternalForm()
            } finally { page.disconnect() }
            if (releases.any { link == "$it/latest" || allowMissing && link == it }) continue
            val owner = releases.firstOrNull { link.startsWith("$it/tag/v") } ?: throw IOException("Unexpected GitHub release")
            val tag = link.removePrefix("$owner/tag/v")
            if (!STABLE.matches(tag)) throw IOException("Unexpected GitHub release")
            if (!belongsToAmr(link)) continue
            val notes = _latest.value?.takeIf { it.version == tag }?.notes.orEmpty()
            return AppRelease(tag, notes, link, "$owner/download/v$tag/AMR-$tag.apk")
        }
        if (allowMissing) return null
        throw IOException("Missing GitHub release")
    }

    // Neither spelling of the organisation should be trusted if a different
    // repository takes the name. The public page exposes its ID in the head.
    private fun belongsToAmr(link: String): Boolean {
        val page = connection(link)
        try {
            if (page.responseCode !in listOf(200, 206)) return false
            val head = ByteArray(64 * 1024)
            var size = 0
            page.inputStream.use { input ->
                while (size < head.size) {
                    val n = input.read(head, size, head.size - size)
                    if (n < 0) break
                    size += n
                }
            }
            return REPOSITORY_META.find(head.decodeToString(0, size))?.groupValues?.get(1) == REPOSITORY_ID
        } finally { page.disconnect() }
    }

    private fun fromApi(): AppRelease? {
        val api = connection("https://api.github.com/repositories/$REPOSITORY_ID/releases/latest")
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
            val page = root["html_url"]?.jsonPrimitive?.contentOrNull ?: throw IOException("Missing release URL")
            val base = releases.firstOrNull { page == "$it/tag/v$tag" } ?: throw IOException("Unexpected release URL")
            val apk = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == "AMR-$tag.apk" }
                ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it == "$base/download/v$tag/AMR-$tag.apk" }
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
        const val REPOSITORY_ID = "1503324944"
        val REPOSITORY_META = Regex("""<meta\s+name="octolytics-dimension-repository_id"\s+content="(\d+)"[^>]*>""")
        val STABLE = Regex("""(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)""")
    }
}
