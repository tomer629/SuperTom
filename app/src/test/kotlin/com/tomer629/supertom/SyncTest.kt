package com.tomer629.supertom

import com.tomer629.supertom.sync.*
import com.tomer629.supertom.update.newer
import kotlinx.coroutines.runBlocking
import kotlin.test.*

internal class MemoryVault : Credentials {
    private val entries = mutableMapOf<String,String?>()
    override fun read(name: String) = entries[name]
    override fun write(name: String, value: String?) { entries[name] = value }
}

class SyncTest {
    @Test fun rawJwtIsTrimmedAndReusedForOneDay() = runBlocking {
        var now = 0L
        var posts = 0
        val client = Garmin(MemoryVault(), Transport { path, method, header ->
            if (method == "POST") {
                assertTrue(path.endsWith("/personal-api-key/token"))
                assertEquals("ApiKey sample", header)
                posts++
                Response(200, " header.part.signature\n")
            } else {
                assertEquals("Bearer header.part.signature", header)
                Response(200, "{}")
            }
        }) { now }
        client.configure("sample")
        client.get("/daily")
        now = 86399999
        client.get("/daily")
        assertEquals(1, posts)
        now++
        client.get("/daily")
        assertEquals(2, posts)
    }

    @Test fun unauthorizedForcesExactlyOneRefresh() = runBlocking {
        var count = 0
        val client = Garmin(MemoryVault(), Transport { _, method, header ->
            when {
                method == "POST" -> Response(200, "header.${++count}.signature")
                header == "Bearer header.1.signature" -> Response(401, "")
                else -> Response(200, """{"totalSteps":42}""")
            }
        })
        client.configure("sample")
        assertEquals(42, client.get("/daily")["totalSteps"].asInt)
        assertEquals(2, count)
    }

    @Test fun rejectJsonAndRepeatedUnauthorized() = runBlocking {
        for (body in listOf("""{"access_token":"a.b.c"}""", "a.b.c")) {
            var posts = 0
            val client = Garmin(MemoryVault(), Transport { _, method, _ ->
                if (method == "POST") { posts++; Response(200, body) } else Response(401, "")
            })
            client.configure("sample")
            assertFailsWith<GarminError> { client.get("/daily") }
            assertEquals(if (body.startsWith("{")) 1 else 2, posts)
        }
    }

    @Test fun compareStableReleaseTagsNumerically() {
        assertTrue(newer("v0.10.0", "0.9.9"))
        assertTrue(newer("1.0.0", "0.99.1"))
        assertFalse(newer("v0.2.0","0.2.0"))
        assertFalse(newer("v0.1.9","0.2.0"))
        assertFalse(newer("v1.0.0-beta","0.2.0"))
        assertFalse(newer("latest","0.2.0"))
    }
}
