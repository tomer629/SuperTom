package com.tomer629.supertom

import com.google.gson.JsonParser
import com.tomer629.supertom.update.*
import java.io.ByteArrayOutputStream
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class UpdateTest {
    @get:Rule val folder = TemporaryFolder()

    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val url = "https://github.com/tomer629/SuperTom/releases/download/v0.2.1/SuperTom-release.apk"
    private fun release() = JsonParser.parseString("""
        {"tag_name":"v0.2.1", "body":"Release notes", "draft":false, "prerelease":false,
         "assets":[{"name":"SuperTom-release.apk","browser_download_url":"$url",
                    "state":"uploaded","size":3,"digest":"sha256:$digest"}]}
    """).asJsonObject

    @Test fun onlyOfferNewerPublishedBuilds() {
        val input = release()
        assertNull(parseRelease(input, "0.2.1"))
        assertEquals(url, parseRelease(input, "0.2.0")?.asset)
        input.addProperty("draft", true)
        assertNull(parseRelease(input, "0.2.0"))
        input.addProperty("draft", false)
        input.addProperty("prerelease", true)
        assertNull(parseRelease(input, "0.2.0"))
    }

    @Test fun refuseInvalidMetadata() {
        for ((name, value) in listOf("digest" to "", "digest" to "sha256:abc",
            "browser_download_url" to url.replace("SuperTom/", "SuperTom-Legacy/"),
            "browser_download_url" to "$url.extra", "state" to "open")) {
            val input = release()
            input["assets"].asJsonArray[0].asJsonObject.addProperty(name, value)
            assertFailsWith<UpdateError> { parseRelease(input, "0.2.0") }
        }
    }

    @Test fun unsignedAndDebugFilesCannotBeSelected() {
        for (name in listOf("SuperTom-unsigned.apk", "app-debug.apk")) {
            val input = release()
            input["assets"].asJsonArray[0].asJsonObject.addProperty("name", name)
            assertNull(parseRelease(input, "0.2.0")?.asset)
        }
    }

    @Test fun verifiedDownloadMatchesExactBytes() = runBlocking {
        val metadata = requireNotNull(parseRelease(release(), "0.2.0"))
        val out = ByteArrayOutputStream()
        var progress = 0f
        verifiedCopy(metadata, "abc".byteInputStream(), out) { progress = it }
        assertEquals("abc", out.toString("UTF-8"))
        assertEquals(1f, progress)
    }

    @Test fun rejectChangedTruncatedOrLongDownloads() = runBlocking {
        val metadata = requireNotNull(parseRelease(release(), "0.2.0"))
        for (bytes in listOf("abd", "ab", "abcd")) {
            assertFailsWith<UpdateError> {
                verifiedCopy(metadata, bytes.byteInputStream(), ByteArrayOutputStream()) {}
            }
        }
    }

    @Test fun failedExportsLeavePreviousBackupIntact() = runBlocking {
        val dir = folder.newFolder()
        val previous = dir.resolve("previous.json").apply { writeText("previous") }
        for (partial in listOf("", "{", "{}", """{"schemaVersion":3,"settings":{}}""")) {
            assertFailsWith<UpdateError> { saveUpdateBackup(dir) { it.write(partial) } }
        }
        assertFailsWith<UpdateError> { saveUpdateBackup(dir) { error("Write failed") } }
        assertEquals(listOf(previous), dir.listFiles()!!.toList())
        assertEquals("previous", previous.readText())
    }
}
