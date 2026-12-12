package app.scriptmanager

import app.scriptmanager.data.binaries.DownloadException
import app.scriptmanager.data.binaries.Downloader
import app.scriptmanager.data.binaries.Hashing
import com.sun.net.httpserver.HttpServer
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
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Random

class DownloaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val data = ByteArray(300_000).also { Random(42).nextBytes(it) }
    private val rangeHeaders = mutableListOf<String?>()
    private var server: HttpServer? = null

    @After
    fun stopServer() {
        server?.stop(0)
    }

    private fun serve(supportRange: Boolean = true, declaredLength: Int = data.size, body: ByteArray = data): String {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/file") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            synchronized(rangeHeaders) { rangeHeaders += range }
            if (range != null && supportRange) {
                val start = range.removePrefix("bytes=").removeSuffix("-").toLong()
                if (start >= body.size) {
                    exchange.sendResponseHeaders(416, -1)
                    exchange.close()
                    return@createContext
                }
                exchange.responseHeaders.add("Content-Range", "bytes $start-${body.size - 1}/${body.size}")
                exchange.sendResponseHeaders(206, (body.size - start))
                exchange.responseBody.use { it.write(body, start.toInt(), body.size - start.toInt()) }
            } else {
                exchange.sendResponseHeaders(200, declaredLength.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        http.start()
        server = http
        return "http://127.0.0.1:${http.address.port}/file"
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
