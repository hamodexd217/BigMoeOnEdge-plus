package com.bigmoe.onedge.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** "Check for updates" (taken from the owner's fork "BigMoeOnEdge snap"): version comparison, release parsing, outcomes. */
class UpdateCheckerTest {

    private fun releaseJson(tag: String, assets: String = "[]", page: String = "https://github.com/hamodexd217/BigMoeOnEdge-plus/releases/tag/$tag") =
        """{"tag_name":"$tag","name":"Release $tag","html_url":"$page","assets":$assets}"""

    private fun checker(installed: String, answer: () -> HttpAnswer) =
        UpdateChecker({ installed }, { answer() }, Dispatchers.Unconfined)

    // ---------------------------------------------------------------- versions

    @Test
    fun versionsCompareNumericallyNotAsText() {
        assertTrue(Versions.compare("0.10.0", "0.9.9") > 0)
        assertTrue(Versions.compare("0.7.1", "0.7.2") < 0)
        assertEquals(0, Versions.compare("0.7.1", "0.7.1"))
        assertTrue(Versions.compare("1.0", "0.99.99") > 0)
    }

    @Test
    fun aLeadingVAndMissingPartsAreIgnored() {
        assertEquals(0, Versions.compare("v0.7.1", "0.7.1"))
        assertEquals(0, Versions.compare("V1.2", "1.2.0"))
        assertTrue(Versions.compare("1.2.1", "1.2") > 0)
    }

    @Test
    fun aPreReleaseIsOlderThanItsRelease() {
        assertTrue(Versions.compare("0.7.2-rc1", "0.7.2") < 0)
        assertTrue(Versions.compare("0.7.2", "0.7.2-rc1") > 0)
        assertEquals(0, Versions.compare("0.7.2-rc1", "0.7.2-rc2"))
        assertTrue("a higher number wins over the suffix", Versions.compare("0.7.3-rc1", "0.7.2") > 0)
        assertTrue(Versions.compare("0.7.1", "0.7.1-llama-upgrade") > 0)
    }

    @Test
    fun textThatIsNotAVersionIsNeverNewer() {
        assertFalse(Versions.isValid("latest"))
        assertFalse(Versions.isValid(""))
        assertFalse(Versions.isValid("1.x.0"))
        assertFalse(Versions.isNewer("nightly", "0.7.1"))
        assertFalse(Versions.isNewer("0.8.0", "unknown"))
        assertTrue(Versions.isNewer("0.8.0", "0.7.1"))
        assertFalse(Versions.isNewer("0.7.1", "0.7.1"))
        assertFalse(Versions.isNewer("0.7.0", "0.7.1"))
    }

    // ---------------------------------------------------------------- release JSON

    @Test
    fun parsesTagPageAndTheFirstApkAsset() {
        val assets = """[
            {"name":"notes.txt","browser_download_url":"https://github.com/x/notes.txt"},
            {"name":"BigMoeOnEdge-plus-0.8.0.apk","browser_download_url":"https://github.com/x/app.apk"},
            {"name":"other.apk","browser_download_url":"https://github.com/x/other.apk"}]"""
        val r = UpdateChecker.parseRelease(releaseJson("v0.8.0", assets))!!
        assertEquals("v0.8.0", r.tag)
        assertEquals("Release v0.8.0", r.name)
        assertEquals("https://github.com/x/app.apk", r.apkUrl)
        assertEquals("https://github.com/x/app.apk", r.downloadUrl)
    }

    @Test
    fun withoutAnApkTheDownloadIsTheReleasePage() {
        val r = UpdateChecker.parseRelease(releaseJson("v0.8.0"))!!
        assertNull(r.apkUrl)
        assertEquals(r.pageUrl, r.downloadUrl)
    }

    @Test
    fun onlyHttpsLinksAreAccepted() {
        assertNull(UpdateChecker.parseRelease(releaseJson("v0.8.0", page = "http://example.com/x")))
        val assets = """[{"name":"a.apk","browser_download_url":"http://example.com/a.apk"}]"""
        assertNull("an http asset is ignored, the page stays", UpdateChecker.parseRelease(releaseJson("v0.8.0", assets))!!.apkUrl)
        val file = """[{"name":"a.apk","browser_download_url":"file:///sdcard/a.apk"}]"""
        assertNull(UpdateChecker.parseRelease(releaseJson("v0.8.0", file))!!.apkUrl)
    }

    @Test
    fun anAnswerThatIsNotAReleaseIsRejected() {
        assertNull(UpdateChecker.parseRelease("not json"))
        assertNull(UpdateChecker.parseRelease("{}"))
        assertNull(UpdateChecker.parseRelease("""{"tag_name":"","html_url":"https://x"}"""))
        assertNull(UpdateChecker.parseRelease("""{"tag_name":"v1"}"""))
    }

    // ---------------------------------------------------------------- outcomes

    @Test
    fun newerReleaseIsAnUpdateWithItsDownload() = runBlocking {
        val assets = """[{"name":"app.apk","browser_download_url":"https://github.com/x/app.apk"}]"""
        val r = checker("0.7.1") { HttpAnswer(200, releaseJson("v0.8.0", assets)) }.check()
        r as UpdateResult.Available
        assertEquals("0.7.1", r.installed)
        assertEquals("v0.8.0", r.release.tag)
        assertEquals("https://github.com/x/app.apk", r.release.downloadUrl)
    }

    @Test
    fun sameVersionIsUpToDate() = runBlocking {
        val r = checker("0.7.1") { HttpAnswer(200, releaseJson("v0.7.1")) }.check()
        assertEquals(UpdateResult.UpToDate("0.7.1", "0.7.1"), r)
    }

    @Test
    fun anOlderReleaseIsNotOffered() = runBlocking {
        val r = checker("0.7.1") { HttpAnswer(200, releaseJson("v0.6.0")) }.check()
        assertTrue(r is UpdateResult.UpToDate)
    }

    @Test
    fun noPublishedReleaseIs404() = runBlocking {
        assertEquals(UpdateResult.NoRelease, checker("0.7.1") { HttpAnswer(404, "{}") }.check())
    }

    @Test
    fun rateLimitIs403Or429() = runBlocking {
        assertEquals(UpdateResult.RateLimited, checker("0.7.1") { HttpAnswer(403, "{}") }.check())
        assertEquals(UpdateResult.RateLimited, checker("0.7.1") { HttpAnswer(429, "{}") }.check())
    }

    @Test
    fun networkProblemsAreOfflineAndNeverThrow() = runBlocking {
        assertEquals(UpdateResult.Offline, checker("0.7.1") { throw UnknownHostException("api.github.com") }.check())
        assertEquals(UpdateResult.Offline, checker("0.7.1") { throw SocketTimeoutException() }.check())
        assertEquals(UpdateResult.Offline, checker("0.7.1") { throw IOException("reset") }.check())
    }

    @Test
    fun otherFailuresCarryAShortReason() = runBlocking {
        val server = checker("0.7.1") { HttpAnswer(500, "oops") }.check()
        assertEquals(UpdateResult.Failed("HTTP 500"), server)
        val junk = checker("0.7.1") { HttpAnswer(200, "<html>") }.check()
        assertTrue(junk is UpdateResult.Failed)
        val odd = checker("0.7.1") { HttpAnswer(200, releaseJson("nightly")) }.check()
        assertTrue(odd is UpdateResult.Failed)
        val boom = checker("0.7.1") { throw IllegalStateException("bad") }.check()
        assertEquals(UpdateResult.Failed("bad"), boom)
    }

    @Test
    fun anUnreadableInstalledVersionIsNeverReportedAsAnUpdate() = runBlocking {
        val r = checker("") { HttpAnswer(200, releaseJson("v0.8.0")) }.check()
        assertEquals(UpdateResult.Failed("the installed version is unknown"), r)
    }

    @Test
    fun theRepositoryIsTheOwnersAndTheCallIsOneGet() {
        assertEquals("hamodexd217/BigMoeOnEdge-plus", UPDATE_REPO)
        assertEquals("https://api.github.com/repos/hamodexd217/BigMoeOnEdge-plus/releases/latest", LATEST_RELEASE_URL)
        var calls = 0
        runBlocking { checker("0.7.1") { calls++; HttpAnswer(200, releaseJson("v0.7.1")) }.check() }
        assertEquals(1, calls)
    }
}
