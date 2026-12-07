package com.bigmoe.onedge.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Check for updates" (Settings -> About & updates). The feature was taken from the project owner's fork of BigMoeOnEdge,
 * "BigMoeOnEdge snap". It asks GitHub for the latest release of the app's repository ONCE, when the person taps the
 * button (no background polling), compares it with the installed version and lets the person open the download.
 * See docs/update-check.md.
 */
const val UPDATE_REPO = "hamodexd217/BigMoeOnEdge-plus"
const val LATEST_RELEASE_URL = "https://api.github.com/repos/$UPDATE_REPO/releases/latest"

/** The part of a GitHub release the app needs. [apkUrl] is null when the release has no .apk asset. */
data class ReleaseInfo(
    val tag: String,
    val name: String,
    val pageUrl: String,
    val apkUrl: String?
) {
    /** Where the Download button goes: the APK when there is one, else the release page. */
    val downloadUrl: String get() = apkUrl ?: pageUrl
}

sealed interface UpdateResult {
    data class UpToDate(val installed: String, val latest: String) : UpdateResult
    data class Available(val installed: String, val release: ReleaseInfo) : UpdateResult
    /** The repository has no published release (HTTP 404). */
    data object NoRelease : UpdateResult
    /** GitHub refused the request because the anonymous rate limit is used up (HTTP 403 / 429). */
    data object RateLimited : UpdateResult
    /** No connection, DNS failure or timeout. */
    data object Offline : UpdateResult
    /** Anything else: another HTTP status, or an answer that is not a release. */
    data class Failed(val detail: String) : UpdateResult
}

/** Version numbers like `0.7.1`, `v0.8.0`, `0.7.1-rc1`. Only the dotted numeric part is compared, see [compare]. */
object Versions {
    private class Parsed(val numbers: List<Int>, val preRelease: Boolean)

    private fun parse(text: String): Parsed? {
        var t = text.trim()
        if (t.startsWith("v", ignoreCase = true)) t = t.substring(1)
        if (t.isEmpty()) return null
        val cut = t.indexOfFirst { it == '-' || it == '+' || it == ' ' }
        val core = if (cut >= 0) t.substring(0, cut) else t
        val pre = cut >= 0 && t[cut] == '-'
        val numbers = core.split('.').map { it.toIntOrNull() ?: return null }
        if (numbers.isEmpty()) return null
        return Parsed(numbers, pre)
    }

    /** True when [text] is a version this comparison understands. */
    fun isValid(text: String): Boolean = parse(text) != null

    /**
     * Negative when [a] is older than [b], 0 when equal, positive when newer; missing parts count as 0 (`1.2` == `1.2.0`).
     * With equal numbers a `-suffix` (pre-release) is older than the plain version. Text that is not a version
     * throws IllegalArgumentException; use [isNewer] for untrusted text.
     */
    fun compare(a: String, b: String): Int {
        val pa = parse(a) ?: throw IllegalArgumentException("not a version: $a")
        val pb = parse(b) ?: throw IllegalArgumentException("not a version: $b")
        val n = maxOf(pa.numbers.size, pb.numbers.size)
        for (i in 0 until n) {
            val x = pa.numbers.getOrElse(i) { 0 }
            val y = pb.numbers.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return when {
            pa.preRelease == pb.preRelease -> 0
            pa.preRelease -> -1
            else -> 1
        }
    }

    /** True only when both texts are versions and [latest] is newer than [installed]. */
    fun isNewer(latest: String, installed: String): Boolean =
        isValid(latest) && isValid(installed) && compare(latest, installed) > 0
}

/** Raw answer of the GitHub API call, so the logic is testable without a network. */
data class HttpAnswer(val status: Int, val body: String)

class UpdateChecker(
    private val installedVersionProvider: () -> String,
    private val fetch: (String) -> HttpAnswer = ::httpGetJson,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** Runs the request off the main thread and never throws (except coroutine cancellation). */
    suspend fun check(): UpdateResult = withContext(dispatcher) { checkBlocking() }

    internal fun checkBlocking(): UpdateResult {
        val installed = installedVersionProvider()
        val answer = try {
            fetch(LATEST_RELEASE_URL)
        } catch (e: IOException) {
            return UpdateResult.Offline
        } catch (e: Exception) {
            return UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return when (answer.status) {
            200 -> {
                val release = parseRelease(answer.body)
                    ?: return UpdateResult.Failed("the answer is not a release")
                if (!Versions.isValid(installed)) UpdateResult.Failed("the installed version is unknown")
                else if (Versions.isNewer(release.tag, installed)) UpdateResult.Available(installed, release)
                else if (Versions.isValid(release.tag)) UpdateResult.UpToDate(installed, release.tag.trim().removePrefix("v").removePrefix("V"))
                else UpdateResult.Failed("unrecognised version \"${release.tag}\"")
            }
            404 -> UpdateResult.NoRelease
            403, 429 -> UpdateResult.RateLimited
            else -> UpdateResult.Failed("HTTP ${answer.status}")
        }
    }

    companion object {
        /**
         * Reads `tag_name`, `name`, `html_url` and the first asset whose name ends in `.apk` (its `browser_download_url`)
         * from the JSON of GET /repos/{owner}/{repo}/releases/latest. Null when it is not JSON or has no tag or page.
         * Only https links are accepted: the app opens them in the browser, nothing else.
         */
        fun parseRelease(json: String): ReleaseInfo? {
            val o = try { JSONObject(json) } catch (_: Exception) { return null }
            val tag = o.optString("tag_name").trim()
            val page = o.optString("html_url").trim()
            if (tag.isEmpty() || !page.startsWith("https://")) return null
            var apk: String? = null
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val url = a.optString("browser_download_url").trim()
                    if (a.optString("name").endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) { apk = url; break }
                }
            }
            return ReleaseInfo(tag = tag, name = o.optString("name").trim(), pageUrl = page, apkUrl = apk)
        }
    }
}

/** The real GET (default fetch of UpdateChecker): GitHub JSON, short timeouts, body capped at 512 KB. */
internal fun httpGetJson(url: String): HttpAnswer {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.requestMethod = "GET"
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "BigMoeOnEdgePlus-update-check")
        c.connectTimeout = 8000
        c.readTimeout = 8000
        val status = c.responseCode
        val stream = if (status in 200..299) c.inputStream else c.errorStream
        val body = stream?.bufferedReader()?.use { it.readText().take(512 * 1024) }.orEmpty()
        return HttpAnswer(status, body)
    } finally {
        c.disconnect()
    }
}
