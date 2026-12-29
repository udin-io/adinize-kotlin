package io.udin.adinize

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class AdinizeClientTest {
    private data class Seen(val method: String, val path: String, val body: String, val userAgent: String? = null)

    // A one-request-at-a-time HTTP server on a plain socket: Android's unit
    // test classpath has no JDK HTTP server.
    private lateinit var server: ServerSocket
    private val seen = mutableListOf<Seen>()
    @Volatile private var answer: Pair<Int, String> = 404 to ""
    private val token = "abcdefghijklmnopqrstuvwxyz234567"
    // The version Gradle publishes, so a release cannot send an older one.
    private val agent = "adinize-android/${System.getProperty("adinize.version")}"
    private val payload = """{"link":"shoes","path":"/product/42","campaign":{"utm_source":"meta"}}"""

    private fun client() = AdinizeClient("Go.Example.com", "http://127.0.0.1:${server.localPort}")

    @Before
    fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val input = s.getInputStream().bufferedReader()
                    val (method, path) = input.readLine().split(" ").let { it[0] to it[1] }
                    var length = 0
                    var agent: String? = null
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) length = line.substringAfter(":").trim().toInt()
                        if (line.lowercase().startsWith("user-agent:")) agent = line.substringAfter(":").trim()
                    }
                    val body = CharArray(length).also { input.read(it, 0, length) }.concatToString()
                    synchronized(seen) { seen += Seen(method, path, body, agent) }
                    val (status, text) = answer
                    val bytes = text.toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 $status X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }
    }

    @After
    fun stop() = server.close()

    @Test
    fun aTappedLinkReadsItsScreenFromTheLinkDomain() {
        answer = 200 to payload
        val link = client().link("https://go.example.com/shoes")

        assertEquals(AdinizeLink("shoes", "/product/42", mapOf("utm_source" to "meta")), link)
        assertEquals(listOf(Seen("GET", "/_adinize/v1/links/shoes", "", agent)), seen)
    }

    @Test
    fun aUrlOnAnotherHostOrPathAsksNothing() {
        val client = client()
        for (url in listOf(
            "https://evil.example/shoes", "http://go.example.com/shoes",
            "https://go.example.com/a/b", "https://go.example.com/_adinize",
        )) {
            assertNull(url, client.link(url))
        }
        assertTrue(seen.isEmpty())
    }

    @Test
    fun anUnknownLinkIsNullAndAnOutageThrows() {
        answer = 404 to ""
        assertNull(client().link("https://go.example.com/nope"))

        answer = 429 to ""
        try {
            client().link("https://go.example.com/nope")
            fail("expected an error")
        } catch (e: AdinizeHttpException) {
            assertEquals(429, e.status)
        }
    }

    @Test
    fun anInstallSendsTheClickTokenWithTheInstallIdAndAFixedAgent() {
        answer = 200 to payload
        val link = client().install("install-1", token, mapOf("os" to "android", "advertiser_tracking_enabled" to true))

        assertEquals("/product/42", link?.path)
        val request = seen.single()
        assertEquals("POST", request.method)
        assertEquals("/_adinize/v1/installs", request.path)
        val body = JSONObject(request.body)
        assertEquals("install-1", body.getString("install_id"))
        assertEquals("android", body.getString("platform"))
        assertEquals(token, body.getString("click"))
        assertEquals(true, body.getJSONObject("app_data").getBoolean("advertiser_tracking_enabled"))
        assertEquals(agent, request.userAgent)
    }

    @Test
    fun aSignUpNamesTheInstallAndCarriesNoProof() {
        answer = 202 to "{}"
        client().event("install-1", "sign_up", null, mapOf("advertiser_tracking_enabled" to false), true)

        val request = seen.single()
        assertEquals("POST", request.method)
        assertEquals("/_adinize/v1/events", request.path)
        val body = JSONObject(request.body)
        assertEquals("install-1", body.getString("install_id"))
        assertEquals("android", body.getString("platform"))
        assertEquals("sign_up", body.getString("event"))
        assertTrue(!body.has("proof"))
        assertEquals(false, body.getJSONObject("app_data").getBoolean("advertiser_tracking_enabled"))
    }

    @Test
    fun aPurchaseSendsGooglePlaysToken() {
        answer = 202 to "{}"
        client().event("install-1", "purchase", "play-token", emptyMap(), true)

        val body = JSONObject(seen.single().body)
        assertEquals("purchase", body.getString("event"))
        assertEquals("play-token", body.getString("proof"))
    }

    @Test
    fun anEventBeforeTheFirstLaunchHasItsAnswerThrowsAndSendsNothing() {
        answer = 202 to "{}"
        try {
            client().event("install-1", "sign_up", null, emptyMap(), false)
            fail("expected an error")
        } catch (e: AdinizeFirstLaunchException) {
            assertTrue(seen.isEmpty())
        }
    }

    @Test
    fun aServerWithoutTheEventCallIsNoErrorAndABusyOneThrows() {
        answer = 404 to ""
        client().event("install-1", "sign_up", null, emptyMap(), true)

        answer = 503 to ""
        try {
            client().event("install-1", "sign_up", null, emptyMap(), true)
            fail("expected an error")
        } catch (e: AdinizeHttpException) {
            assertEquals(503, e.status)
        }
    }

    @Test
    fun theTokenIsReadOnlyFromAnAdinizeReferrer() {
        val client = client()
        assertEquals(token, client.clickToken("adz_click=$token&utm_source=meta&utm_campaign=${"x".repeat(500)}"))
        for (referrer in listOf("", "utm_source=google-play&utm_medium=organic", "adz_click=../x", "adz_click=")) {
            assertNull(referrer, client.clickToken(referrer))
        }
    }

    @Test
    fun theAnswerAboutTrackingIsLeftOutWhenNobodyAsked() {
        assertEquals(mapOf("os" to "android", "os_version" to "15"), appData("15", null))
        assertEquals(false, appData("15", false)["advertiser_tracking_enabled"])
        assertEquals(true, appData("15", true)["advertiser_tracking_enabled"])
    }
}
