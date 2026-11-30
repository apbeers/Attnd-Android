package com.arcu.attnd.unit

import com.arcu.attnd.data.api.ApiCall
import com.arcu.attnd.data.api.AttndApi
import com.arcu.attnd.data.api.AuthTokenProvider
import com.arcu.attnd.data.api.DeviceRequest
import com.arcu.attnd.data.api.JoinRequest
import com.arcu.attnd.data.api.UsageEntryDto
import com.arcu.attnd.data.api.UsageRequest
import com.arcu.attnd.data.net.ApiException
import com.arcu.attnd.data.net.HttpClient
import com.arcu.attnd.data.net.HttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The HTTP layer against a scripted fake server: auth retry, conditional GET, JSON bodies. */
class AttndApiClientTest {

    private class Request(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

    private class FakeHttp(vararg responses: HttpResponse) : HttpClient {
        val requests = mutableListOf<Request>()
        private val queue = ArrayDeque(responses.toList())
        override suspend fun execute(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
            requests += Request(method, url, headers, body)
            return queue.removeFirst()
        }
    }

    private class FakeTokens(private val fresh: String?) : AuthTokenProvider {
        var reauthCount = 0
        override suspend fun token() = "old-token"
        override suspend fun reauthenticate(): String? {
            reauthCount++
            return fresh
        }
    }

    private fun response(code: Int, body: String? = null, headers: Map<String, List<String>> = emptyMap()) =
        HttpResponse(code, body, headers)

    private val okStatus = """{"status": "ok", "content_version": 15, "extra": true}"""

    @Test
    fun unauthorized_reattestsAndRetriesOnce() = runTest {
        val http = FakeHttp(response(401), response(200, okStatus))
        val tokens = FakeTokens(fresh = "new-token")
        val api = AttndApi(tokens, "https://example.test/api/v2/", http)

        val status = api.join(1, JoinRequest(deviceId = "dev-1"))

        assertEquals("ok", status.status)
        assertEquals(1, tokens.reauthCount)
        assertEquals(listOf("Bearer old-token", "Bearer new-token"), http.requests.map { it.headers["Authorization"] })
    }

    @Test
    fun unauthorized_withoutFreshToken_givesUp() = runTest {
        val http = FakeHttp(response(401))
        val api = AttndApi(FakeTokens(fresh = null), "https://example.test/api/v2/", http)
        try {
            api.lookup("FWFM2026")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
        assertEquals(1, http.requests.size)
    }

    @Test
    fun secondUnauthorized_isNotRetriedAgain() = runTest {
        val http = FakeHttp(response(401), response(401))
        val api = AttndApi(FakeTokens(fresh = "new-token"), "https://example.test/api/v2/", http)
        try {
            api.lookup("x")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
        assertEquals(2, http.requests.size)
    }

    @Test
    fun bundle_sendsConditionalHeaders_andHandles304() = runTest {
        val http = FakeHttp(
            response(200, """{"event": {"id": 1}}""", mapOf("etag" to listOf("\"v15\""))),
            response(304),
        )
        val api = AttndApi(FakeTokens(null), "https://example.test/api/v2/", http)

        val first = api.bundle(1, etag = null, deviceId = "dev-1")
        assertEquals(200, first.code)
        assertEquals("\"v15\"", first.etag)
        assertFalse(http.requests[0].headers.containsKey("If-None-Match"))
        assertEquals("dev-1", http.requests[0].headers["X-Device-Id"])
        // API-024 / API-027: the layout catalogue this build draws (phase 5b).
        assertEquals("2", http.requests[0].headers["X-Attnd-Sections"])
        assertEquals("https://example.test/api/v2/events/1/bundle/", http.requests[0].url)

        val second = api.bundle(1, etag = first.etag, deviceId = "dev-1")
        assertEquals(304, second.code)
        assertNull(second.json)
        assertEquals("\"v15\"", http.requests[1].headers["If-None-Match"])
    }

    @Test
    fun requests_encodeQueryAndJsonBodies() = runTest {
        val http = FakeHttp(
            response(200, """{"event": {"id": 2, "name": "Expo"}}"""),
            response(200, okStatus),
            response(200, """{"count": 0, "results": []}"""),
        )
        val api = AttndApi(FakeTokens(null), "https://example.test/api/v2/", http)

        assertEquals(2, api.lookup("Food & Music").event?.id)
        assertEquals("https://example.test/api/v2/events/lookup/?q=Food+%26+Music", http.requests[0].url)

        api.registerDevice(DeviceRequest(deviceId = "dev-1", subscribed = true))
        val body = http.requests[1].body!!
        assertEquals("POST", http.requests[1].method)
        assertTrue(body, body.contains("\"device_id\":\"dev-1\""))
        assertTrue(body, body.contains("\"platform\":\"android\""))
        assertTrue(body, body.contains("\"subscribed\":true"))
        assertFalse("null optionals are omitted: $body", body.contains("push_token"))

        assertTrue(api.nearbyEvents(32.75, -97.33).results!!.isEmpty())
        assertEquals("https://example.test/api/v2/events/nearby/?lat=32.75&lng=-97.33", http.requests[2].url)
    }

    @Test
    fun errorStatus_throwsApiException() = runTest {
        val api = AttndApi(FakeTokens(null), "https://example.test/api/v2/", FakeHttp(response(404, """{"detail": "nope"}""")))
        try {
            api.lookup("missing")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(404, e.code)
        }
    }

    // ── API-005: usage counts ───────────────────────────────────────────────

    @Test
    fun sendUsage_postsToEventUsageWithAuth_andNoDeviceId() = runTest {
        val http = FakeHttp(response(200, """{"status": "ok", "accepted": 1, "new": true}"""))
        val api = AttndApi(FakeTokens(fresh = null), "https://example.test/api/v2/", http)

        val result = api.sendUsage(9, UsageRequest(events = listOf(UsageEntryDto(name = "app_open", at = "2026-11-14T16:00:00Z"))))

        assertEquals("ok", result.status)
        assertEquals(1, result.accepted)
        val request = http.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://example.test/api/v2/events/9/usage/", request.url)
        assertEquals("Bearer old-token", request.headers["Authorization"])
        assertFalse(request.headers.containsKey("X-Device-Id"))
        val body = request.body!!
        assertTrue(body, body.contains("\"platform\":\"android\""))
        assertTrue(body, body.contains("\"name\":\"app_open\""))
        assertFalse(body, body.contains("device"))
    }

    // ── API-003: app status / retired API versions ─────────────────────────

    @Test
    fun appStatus_isUnauthenticatedAndOutsideTheVersionedPath() = runTest {
        val http = FakeHttp(response(200, """{"update": "required", "update_url": "https://play.google.com/x", "new": 1}"""))
        val api = AttndApi(FakeTokens(fresh = null), "https://example.test/api/v2/", http)

        val status = api.appStatus("2.0.5")

        assertEquals("required", status.update)
        val request = http.requests.single()
        assertEquals("https://example.test/api/app-status/?platform=android&version=2.0.5&api=2", request.url)
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun goneOrUpgradeRequired_flagsUpdateRequired() = runTest {
        val http = FakeHttp(response(410, """{"error": "update_required"}"""))
        val api = AttndApi(FakeTokens(fresh = null), "https://example.test/api/v2/", http)
        assertFalse(api.updateRequired.value)
        try {
            api.lookup("CODE")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(410, e.code)
        }
        assertTrue(api.updateRequired.value)
    }

    // ── Logging spec §2: request ids, debug sessions, timings ───────────────

    @Test
    fun everyRequest_hasItsOwnRequestId_andTheDebugCodeWhenSet() = runTest {
        val http = FakeHttp(response(200, okStatus), response(401), response(200, okStatus))
        val api = AttndApi(FakeTokens(fresh = "new-token"), "https://example.test/api/v2/", http)
        api.join(1, JoinRequest(deviceId = "dev-1"))
        api.diagSession = { "D-7K3QX" }
        api.leave(1, com.arcu.attnd.data.api.LeaveRequest("dev-1"))

        val ids = http.requests.map { it.headers["X-Request-Id"] }
        assertEquals(3, ids.toSet().size)
        // 32 lower-case hex, as iOS (a UUID's hex).
        ids.forEach { assertTrue("$it", it != null && Regex("^[0-9a-f]{32}$").matches(it)) }
        assertNull(http.requests[0].headers["X-Diag-Session"])
        assertEquals(listOf("D-7K3QX", "D-7K3QX"), http.requests.drop(1).map { it.headers["X-Diag-Session"] })
    }

    @Test
    fun callListener_getsPathTemplatesStatusesAndFailures() = runTest {
        val http = object : HttpClient {
            var calls = 0
            override suspend fun execute(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
                calls++
                if (calls == 2) throw java.net.SocketTimeoutException("slow")
                return HttpResponse(304, null, emptyMap())
            }
        }
        val api = AttndApi(FakeTokens(fresh = null), "https://example.test/api/v2/", http)
        val calls = mutableListOf<ApiCall>()
        api.callListener = { calls += it }
        api.bundle(12, "\"v1\"", "dev-1")
        try {
            api.bundle(12, null, "dev-1")
            fail("expected a timeout")
        } catch (_: java.net.SocketTimeoutException) {
        }
        // Relative to the API root, as iOS logs it.
        assertEquals(listOf("events/{id}/bundle/", "events/{id}/bundle/"), calls.map { it.path })
        assertEquals(listOf(1, 1), calls.map { it.attempt })
        assertEquals(304, calls[0].status)
        assertTrue(calls[0].isBundle)
        assertNull(calls[1].status)
        assertTrue(calls[1].timedOut)
    }
}
