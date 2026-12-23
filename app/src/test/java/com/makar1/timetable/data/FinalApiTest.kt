package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class FinalApiTest {

    private data class CapturedRequest(
        val path: String,
        val headers: Map<String, String>
    )

    private data class StubResponse(
        val status: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap()
    )

    private fun withLocalServer(
        handler: (CapturedRequest) -> StubResponse,
        block: suspend (baseUrl: String) -> Unit
    ) {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val acceptThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                }
                socket.use { clientSocket ->
                    val reader = BufferedReader(InputStreamReader(clientSocket.getInputStream(), Charsets.UTF_8))
                    val requestLine = reader.readLine() ?: return@use
                    val path = requestLine.split(' ').getOrNull(1).orEmpty()
                    val headers = LinkedHashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                    }

                    val resp = handler(CapturedRequest(path, headers))
                    val bodyBytes = resp.body.toByteArray(Charsets.UTF_8)
                    val out = clientSocket.getOutputStream()
                    val headerBlock = buildString {
                        append("HTTP/1.1 ${resp.status} OK\r\n")
                        append("Content-Length: ${bodyBytes.size}\r\n")
                        append("Connection: close\r\n")
                        for ((k, v) in resp.headers) {
                            append("$k: $v\r\n")
                        }
                        append("\r\n")
                    }
                    out.write(headerBlock.toByteArray(Charsets.US_ASCII))
                    out.write(bodyBytes)
                    out.flush()
                }
            }
        }
        try {
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            runBlocking { block(baseUrl) }
        } finally {
            server.close()
            acceptThread.join(2000)
        }
    }

    @Test
    fun `MemoryCookieJar is thread-safe under concurrent reads and writes and returns defensive copies`() {
        val jar = FinalApi.MemoryCookieJar()
        val url = "https://sis.final.edu.tr/std18/Default.aspx".toHttpUrl()
        val pool = Executors.newFixedThreadPool(6)
        val errors = CopyOnWriteArrayList<Throwable>()
        val latch = CountDownLatch(6)

        try {
            for (worker in 0 until 6) {
                pool.submit {
                    try {
                        for (i in 0 until 200) {
                            val cookie = Cookie.Builder()
                                .name("cookie_${i % 10}")
                                .value("v_${worker}_$i")
                                .domain("sis.final.edu.tr")
                                .path("/")
                                .build()
                            jar.saveFromResponse(url, listOf(cookie))
                            val loaded = jar.loadForRequest(url)
                            val names = jar.namesFor(url)
                            for (c in loaded) c.name
                            for (n in names) n.length
                        }
                    } catch (t: Throwable) {
                        errors += t
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue("Concurrent cookie operations timed out", latch.await(15, TimeUnit.SECONDS))
            assertTrue("Unexpected concurrency errors: $errors", errors.isEmpty())

            val snapshotBefore = jar.loadForRequest(url)
            jar.clear()
            assertTrue(jar.loadForRequest(url).isEmpty())
            assertTrue("Previously loaded list must be a defensive copy", snapshotBefore.isNotEmpty())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `switching student on FinalApi clears cookies so previous student session never leaks`() {
        val seenRequests = CopyOnWriteArrayList<CapturedRequest>()
        val validStd18Html = """
            <html><body>
              <table id="PnlDersler_grdDersler_DXMainTable">
                <tr id="PnlDersler_grdDersler_DXDataRow0">
                  <td>2026</td><td>Fall</td><td>Eng</td><td>CS</td>
                  <td>PHYS122</td><td>PHYSICS-II</td><td>2</td><td>1</td>
                  <td>10</td><td>Present</td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()

        withLocalServer(
            handler = { req ->
                seenRequests += req
                val auth = req.headers["authorization"]
                when (req.path) {
                    "/api/ogrenci/" -> StubResponse(
                        status = 200,
                        body = """{"success":true,"data":{"OgrenciNo":"1","AdiSoyadi":"STUDENT"}}""",
                        headers = mapOf("Set-Cookie" to "ASP.NET_SessionId=sess_${auth.hashCode()}; Path=/")
                    )
                    "/std18/Default.aspx" -> StubResponse(200, validStd18Html)
                    else -> StubResponse(404, """{"success":false}""")
                }
            }
        ) { baseUrl ->
            val api = FinalApi(baseUrl = baseUrl, cookieUrl = null)

            // Student A: /api/ogrenci/ sets session cookie, /std18/ receives it
            val snapA = api.fetchAttendance("studentA", "passA")
            assertEquals(1, snapA.items.size)
            val std18A = seenRequests.last { it.path == "/std18/Default.aspx" }
            val studentACookie = std18A.headers["cookie"]
            assertTrue("Student A should send their session cookie", studentACookie?.contains("ASP.NET_SessionId=") == true)

            // Student B: switching student must clear Student A's cookies BEFORE /api/ogrenci/
            api.fetchAttendance("studentB", "passB")
            val ogrenciB = seenRequests.last { it.path == "/api/ogrenci/" }
            assertEquals("Student B's first request must not carry Student A's cookie", null, ogrenciB.headers["cookie"])
            val std18B = seenRequests.last { it.path == "/std18/Default.aspx" }
            assertNotEquals(studentACookie, std18B.headers["cookie"])
        }
    }

    @Test
    fun `fetchAttendance handles null message and reserves authRequiredException for real auth failures`() {
        var ogrenciStatus = 200
        var ogrenciBody = """{"success":false,"message":null}"""
        var std18Status = 200
        var std18Body = "<html><body>Access Denied</body></html>"

        withLocalServer(
            handler = { req ->
                when (req.path) {
                    "/api/ogrenci/" -> StubResponse(ogrenciStatus, ogrenciBody)
                    "/std18/Default.aspx" -> StubResponse(std18Status, std18Body)
                    else -> StubResponse(404, """{"success":false}""")
                }
            }
        ) { baseUrl ->
            val api = FinalApi(baseUrl = baseUrl, cookieUrl = null)

            // 1. HTTP 200 success=false with message:null -> regular ApiException, no literal "null"
            try {
                api.fetchAttendance("2503070080", "secret")
                fail("Expected ApiException")
            } catch (e: ApiException) {
                assertNotEquals(FinalAttendanceParser.CODE_AUTH_REQUIRED, e.code)
                assertFalse("Message must not contain literal null: ${e.message}", e.message.contains("null"))
                assertTrue("Expected fallback message, got: ${e.message}", e.message.contains("не удалось войти в СИС"))
            }

            // 2. HTTP 200 success=false with tuition debt message -> payment required exception
            ogrenciBody = """{"success":false,"message":"Öğretim ücretinizi ödeyiniz."}"""
            try {
                api.fetchAttendance("2503070080", "secret")
                fail("Expected payment ApiException")
            } catch (e: ApiException) {
                assertEquals(FinalGradesParser.CODE_PAYMENT_REQUIRED, e.code)
            }

            // 3. HTTP 500 with message:null -> regular ApiException (not AUTH_REQUIRED), no literal "null"
            ogrenciStatus = 500
            ogrenciBody = """{"success":false,"message":null}"""
            try {
                api.fetchAttendance("2503070080", "secret")
                fail("Expected HTTP 500 ApiException")
            } catch (e: ApiException) {
                assertNotEquals(FinalAttendanceParser.CODE_AUTH_REQUIRED, e.code)
                assertFalse("Message must not contain literal null: ${e.message}", e.message.contains("null"))
                assertEquals(500, e.httpCode)
            }

            // 4. HTTP 401 on /api/ogrenci/ -> AUTH_REQUIRED
            ogrenciStatus = 401
            ogrenciBody = """{"success":false,"message":"Unauthorized"}"""
            try {
                api.fetchAttendance("2503070080", "secret")
                fail("Expected AUTH_REQUIRED ApiException")
            } catch (e: ApiException) {
                assertEquals(FinalAttendanceParser.CODE_AUTH_REQUIRED, e.code)
            }

            // 5. /api/ogrenci/ succeeds, /std18/Default.aspx returns Access Denied -> AUTH_REQUIRED
            ogrenciStatus = 200
            ogrenciBody = """{"success":true,"data":{"OgrenciNo":"2503070080"}}"""
            std18Status = 200
            std18Body = "<html><head><script>window.top.location.reload();</script></head><body>Access Denied</body></html>"
            try {
                api.fetchAttendance("2503070080", "secret")
                fail("Expected AUTH_REQUIRED from std18")
            } catch (e: ApiException) {
                assertEquals(FinalAttendanceParser.CODE_AUTH_REQUIRED, e.code)
            }
        }
    }
}
