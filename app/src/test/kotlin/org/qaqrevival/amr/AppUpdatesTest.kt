package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.core.AppRelease
import org.qaqrevival.amr.core.AppUpdates
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

class AppUpdatesTest {
    private val repo = BuildConfig.REPOSITORY
    private val api = "https://api.github.com/repositories/1503324944/releases/latest"
    private val releases = "https://github.com/$repo/releases"
    private val tag = "$releases/tag/v2.0.1"
    private val apk = "$releases/download/v2.0.1/AMR-2.0.1.apk"
    private val json = """{"tag_name":"v2.0.1","html_url":"$tag","body":"notes","assets":[{"name":"AMR-2.0.1.apk","browser_download_url":"$apk"}]}"""
    private val meta = """<meta name="octolytics-dimension-repository_id" content="1503324944" />"""

    private fun URL.reply(status: Int, body: String = "", vararg headers: Pair<String, String>) =
        object : HttpURLConnection(this) {
            override fun getResponseCode(): Int {
                assertFalse(instanceFollowRedirects)
                assertEquals(if (url.host == "github.com" && url.path.endsWith("/latest")) "HEAD" else "GET", requestMethod)
                return status
            }
            override fun getHeaderField(name: String) = headers.firstOrNull { it.first == name }?.second
            override fun getInputStream() = body.byteInputStream()
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy() = false
        }

    @Test fun usesApiNotesAndOnlyTheOfficialApk() = runBlocking {
        for (url in listOf(apk, "https://other.test/AMR-2.0.1.apk")) {
            val updates = AppUpdates {
                assertEquals(api, it.toString())
                it.reply(200, json.replace(apk, url))
            }
            assertEquals(AppRelease("2.0.1", "notes", tag, apk.takeIf { it == url }), updates.check().getOrThrow())
        }
    }

    @Test fun fallsBackOnHttpNetworkAndPayloadFailures() = runBlocking {
        val failures = listOf<(URL) -> HttpURLConnection>(
            { it.reply(404) }, { it.reply(503) }, { throw SocketTimeoutException() },
            { it.reply(200, "<html>blocked</html>") }, { it.reply(200, "[]") }, { it.reply(200, "{}") },
            { it.reply(200, """{"tag_name":"v2.0.1-rc1"}""") },
            { it.reply(200, """{"tag_name":"v3.0.0","prerelease":true}""") },
        )
        for (fail in failures) {
            val calls = mutableListOf<String>()
            val updates = AppUpdates {
                calls += it.toString()
                when (it.toString()) {
                    api -> fail(it)
                    tag -> it.reply(200, meta)
                    else -> it.reply(302, "", "Location" to "/$repo/releases/tag/v2.0.1")
                }
            }
            assertEquals(AppRelease("2.0.1", "", tag, apk), updates.check().getOrThrow())
            assertEquals(listOf(api, "$releases/latest", tag), calls)
        }
    }

    @Test fun skipsLimitedApiAndKeepsNotesOnlyForTheSameVersion() = runBlocking {
        var time = 100_000_000L
        var calls = 0
        var location = tag
        val updates = AppUpdates({ time }) {
            if (it.toString() == location) it.reply(200, meta)
            else if (it.toString() != api) it.reply(302, "", "Location" to location)
            else if (++calls == 2) it.reply(429, "", "Retry-After" to "120")
            else it.reply(200, json)
        }
        val first = updates.check().getOrThrow()
        time += 60_000
        assertEquals(first, updates.check(force = true).getOrThrow())
        time += 60_000
        location = "$releases/tag/v2.0.2"
        assertEquals("", updates.check(force = true).getOrThrow()!!.notes)
        assertEquals(2, calls)
        time += 60_000
        assertEquals(first, updates.check(force = true).getOrThrow())
        assertEquals(3, calls)
    }

    @Test fun rejectsUntrustedRedirectsAndDoesNotCacheFailures() = runBlocking {
        var location = "https://other.test/$repo/releases/tag/v2.0.1"
        val updates = AppUpdates {
            if (it.toString() == api) it.reply(404) else it.reply(302, "", "Location" to location)
        }
        for (bad in listOf(location, "$tag-rc1", "https://github.com/other/repo/releases/tag/v2.0.1")) {
            location = bad
            assertTrue(updates.check().isFailure)
        }
        location = releases
        assertNull(updates.check().getOrThrow())
    }

    @Test fun followsTheSameRepositoryThroughAnOrganisationRename() = runBlocking {
        val moved = "https://github.com/Mira-Tools/AMR/releases"
        val movedTag = "$moved/tag/v2.0.1"
        val movedApk = "$moved/download/v2.0.1/AMR-2.0.1.apk"
        val fromApi = AppUpdates { it.reply(200, json.replace(releases, moved)) }
        assertEquals(AppRelease("2.0.1", "notes", movedTag, movedApk), fromApi.check().getOrThrow())
        for (oldStatus in listOf(301, 404)) {
            val updates = AppUpdates {
                when (it.toString()) {
                    api -> it.reply(403)
                    "$releases/latest" -> it.reply(oldStatus, "", "Location" to "$moved/latest")
                    "$moved/latest" -> it.reply(302, "", "Location" to movedTag)
                    movedTag -> it.reply(200, meta)
                    else -> error("Unexpected URL $it")
                }
            }
            assertEquals(AppRelease("2.0.1", "", movedTag, movedApk), updates.check().getOrThrow())
        }
    }

    @Test fun ignoresAReusedRepositoryName() = runBlocking {
        val updates = AppUpdates {
            when (it.toString()) {
                api -> it.reply(403)
                "$releases/latest" -> it.reply(302, "", "Location" to tag)
                tag -> it.reply(200, meta.replace("1503324944", "1"))
                else -> it.reply(404)
            }
        }
        assertTrue(updates.check().isFailure)
    }
}
