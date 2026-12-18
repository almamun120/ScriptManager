package app.scriptmanager.data.binaries

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class ManifestClient(private val requireHttps: Boolean = true) {

    /** Downloads the manifest text (max 1 MB). Throws [IOException] on any network or HTTP problem. */
    suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val connection = Http.open(url, requireHttps, null)
        try {
            val code = connection.responseCode
            if (code == 404) {
                throw DownloadException(
                    "The manifest server answered HTTP 404: no manifest is published at this address yet. " +
                        "Run the \"Native binaries\" workflow in your GitHub repository, or set another manifest URL in Settings."
                )
            }
            if (code != 200) throw DownloadException("The manifest server answered HTTP $code.")
            Http.checkFinalUrl(connection, requireHttps)
            val bytes = connection.inputStream.use { input ->
                val data = input.readNBytesCompat(MAX_BYTES + 1)
                if (data.size > MAX_BYTES) throw DownloadException("The manifest is larger than 1 MB.")
                data
            }
            bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_BYTES = 1024 * 1024
    }
}
