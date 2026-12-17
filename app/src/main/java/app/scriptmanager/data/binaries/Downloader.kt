package app.scriptmanager.data.binaries

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection

/**
 * Resumable HTTP(S) downloader. An interrupted download leaves its ".part" file in place and
 * the next call continues with a Range request. If the server ignores Range the file restarts.
 * The caller verifies the checksum afterwards; this class only checks sizes.
 */
class Downloader(private val requireHttps: Boolean = true) {

    data class Progress(val bytesDone: Long, val totalBytes: Long?, val speedBytesPerSecond: Long)

    private class Opened(val connection: HttpURLConnection, val resumed: Boolean, val total: Long?)

    suspend fun download(
        url: String,
        target: File,
        expectedSize: Long?,
        maxBytes: Long,
        onProgress: (Progress) -> Unit
    ) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        var existing = if (target.isFile) target.length() else 0L
        if (expectedSize != null && existing > expectedSize) {
            target.delete()
            existing = 0L
        }
        if (expectedSize != null && existing == expectedSize) {
            onProgress(Progress(existing, expectedSize, 0))
            return@withContext
        }

        val opened = open(url, existing)
        try {
            val total = opened.total
            if (total != null && total > maxBytes) throw DownloadException("The file is larger than the allowed maximum.")
            if (expectedSize != null && total != null && total != expectedSize) {
                throw DownloadException("The server reports $total bytes but the manifest says $expectedSize.")
            }
            var done = if (opened.resumed) existing else 0L
            var lastReportTime = System.currentTimeMillis()
            var lastReportBytes = done
            onProgress(Progress(done, total ?: expectedSize, 0))

            FileOutputStream(target, opened.resumed).use { output ->
                opened.connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (done > maxBytes) throw DownloadException("The download exceeded the allowed maximum size.")
                        val now = System.currentTimeMillis()
                        if (now - lastReportTime >= 250) {
                            val speed = (done - lastReportBytes) * 1000 / (now - lastReportTime)
                            onProgress(Progress(done, total ?: expectedSize, speed))
                            lastReportTime = now
                            lastReportBytes = done
                        }
                    }
                }
            }
            val expected = total ?: expectedSize
            if (expected != null && done != expected) {
                throw DownloadException("The download ended early ($done of $expected bytes). Try again to resume.")
            }
            onProgress(Progress(done, expected, 0))
        } finally {
            opened.connection.disconnect()
        }
    }

    private fun open(url: String, offset: Long): Opened {
        var connection = Http.open(url, requireHttps, offset.takeIf { it > 0 })
        var code = connection.responseCode
        var effectiveOffset = offset
        if (code == 416 && offset > 0) {
            // The saved part is not valid for this file: start over.
            connection.disconnect()
            connection = Http.open(url, requireHttps, null)
            code = connection.responseCode
            effectiveOffset = 0
        }
        if (code != 200 && code != 206) {
            connection.disconnect()
            throw DownloadException("The server answered HTTP $code.")
        }
        Http.checkFinalUrl(connection, requireHttps)
        if (code == 206 && effectiveOffset > 0) {
            val range = CONTENT_RANGE.find(connection.getHeaderField("Content-Range").orEmpty())
            if (range != null && range.groupValues[1].toLong() == effectiveOffset) {
                // Content-Range is "bytes <start>-<end>/<total>": the total is group 3, group 2 is the last byte.
                return Opened(connection, resumed = true, total = range.groupValues[3].toLongOrNull())
            }
            connection.disconnect()
            throw DownloadException("The server returned an unexpected byte range.")
        }
        return Opened(connection, resumed = false, total = connection.contentLengthLong.takeIf { it >= 0 })
    }

    private companion object {
        val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
    }
}
