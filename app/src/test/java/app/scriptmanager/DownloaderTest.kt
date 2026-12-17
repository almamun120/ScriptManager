package app.scriptmanager

import app.scriptmanager.data.binaries.DownloadException
import app.scriptmanager.data.binaries.Downloader
import app.scriptmanager.data.binaries.Hashing
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Random
import kotlin.concurrent.thread

class DownloaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val data = ByteArray(300_000).also { Random(42).nextBytes(it) }
    private val rangeHeaders = mutableListOf<String?>()
    private var server: MiniServer? = null

    @After
    fun stopServer() {
        server?.close()
    }

    private fun serve(supportRange: Boolean = true, declaredLength: Int = data.size, body: ByteArray = data): String {
        val mini = MiniServer { range ->
            synchronized(rangeHeaders) { rangeHeaders += range }
            if (range != null && supportRange) {
                val start = range.removePrefix("bytes=").removeSuffix("-").toLong()
                if (start >= body.size) {
                    MiniResponse(416, emptyMap(), 0, ByteArray(0))
                } else {
                    MiniResponse(
                        206,
                        mapOf("Content-Range" to "bytes $start-${body.size - 1}/${body.size}"),
                        body.size - start,
                        body.copyOfRange(start.toInt(), body.size)
                    )
                }
            } else {
                MiniResponse(200, emptyMap(), declaredLength.toLong(), body)
            }
        }
        server = mini
        return "http://127.0.0.1:${mini.port}/file"
    }

    private val plain = Downloader(requireHttps = false)

    @Test
    fun downloadsAFileAndReportsProgress() = runBlocking {
        val target = temp.newFile("a.part").also { it.delete() }
        var last: Downloader.Progress? = null
        plain.download(serve(), target, data.size.toLong(), 10_000_000) { last = it }
        assertArrayEquals(data, target.readBytes())
        assertEquals(data.size.toLong(), last!!.bytesDone)
        assertEquals(data.size.toLong(), last!!.totalBytes)
    }

    @Test
    fun resumesWithARangeRequest() = runBlocking {
        val target = temp.newFile("b.part")
        target.writeBytes(data.copyOf(1000))
        plain.download(serve(), target, data.size.toLong(), 10_000_000) {}
        assertArrayEquals(data, target.readBytes())
        assertEquals("bytes=1000-", rangeHeaders.single())
    }

    @Test
    fun restartsWhenTheServerIgnoresRange() = runBlocking {
        val target = temp.newFile("c.part")
        target.writeBytes(ByteArray(1000) { 'x'.code.toByte() })
        plain.download(serve(supportRange = false), target, data.size.toLong(), 10_000_000) {}
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun restartsWhenTheSavedPartIsLongerThanTheFile() = runBlocking {
        val target = temp.newFile("d.part")
        target.writeBytes(ByteArray(data.size + 5_000))
        plain.download(serve(), target, null, 10_000_000) {}
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun rejectsASizeThatDiffersFromTheManifest() = runBlocking {
        val target = temp.newFile("e.part").also { it.delete() }
        try {
            plain.download(serve(), target, data.size + 1L, 10_000_000) {}
            fail("Expected DownloadException")
        } catch (e: DownloadException) {
            assertTrue(e.message!!.contains("manifest"))
        }
    }

    @Test
    fun rejectsFilesAboveTheMaximum() = runBlocking {
        val target = temp.newFile("f.part").also { it.delete() }
        try {
            plain.download(serve(), target, null, 1_000) {}
            fail("Expected DownloadException")
        } catch (e: DownloadException) {
            assertFalse(target.exists() && target.length() > 1_000 + 70_000)
        }
    }

    @Test
    fun detectsAnEarlyEndAndKeepsThePartForResuming() = runBlocking {
        val target = temp.newFile("g.part").also { it.delete() }
        val short = data.copyOf(100_000)
        try {
            plain.download(serve(supportRange = false, declaredLength = data.size, body = short), target, null, 10_000_000) {}
            fail("Expected an IOException")
        } catch (e: IOException) {
            assertTrue(target.length() in 1..short.size.toLong())
        }
    }

    @Test
    fun refusesPlainHttpByDefault() = runBlocking {
        val target = temp.newFile("h.part").also { it.delete() }
        try {
            Downloader().download("http://127.0.0.1:1/file", target, null, 1_000) {}
            fail("Expected DownloadException")
        } catch (e: DownloadException) {
            assertTrue(e.message!!.contains("https"))
        }
    }

    @Test
    fun sha256MatchesTheJdkDigest() {
        val file = temp.newFile("i.bin")
        file.writeBytes(data)
        val expected = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertEquals(expected, Hashing.sha256(file))
    }
}

private class MiniResponse(val status: Int, val headers: Map<String, String>, val declaredLength: Long, val body: ByteArray)

/**
 * A tiny HTTP/1.1 server on a plain socket. The JDK's com.sun.net.httpserver is not visible to
 * Android unit tests (they compile against android.jar), so the test brings its own.
 * It declares Content-Length from [MiniResponse.declaredLength], which may be larger than the body
 * to simulate a connection that ends early.
 */
private class MiniServer(private val handler: (range: String?) -> MiniResponse) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true, name = "mini-http-accept") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true, name = "mini-http-client") { handle(client) }
            }
        }
    }

    private fun handle(client: Socket) {
        try {
            client.use {
                val reader = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                if (reader.readLine() == null) return
                var range: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
                }
                val response = handler(range)
                val reason = when (response.status) {
                    200 -> "OK"
                    206 -> "Partial Content"
                    416 -> "Range Not Satisfiable"
                    else -> "Status"
                }
                val head = StringBuilder("HTTP/1.1 ${response.status} $reason\r\n")
                response.headers.forEach { (name, value) -> head.append("$name: $value\r\n") }
                head.append("Content-Length: ${response.declaredLength}\r\n")
                head.append("Connection: close\r\n\r\n")
                val out = it.getOutputStream()
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                out.write(response.body)
                out.flush()
            }
        } catch (e: IOException) {
            // the client went away; nothing to do in a test server
        }
    }

    override fun close() {
        socket.close()
    }
}
