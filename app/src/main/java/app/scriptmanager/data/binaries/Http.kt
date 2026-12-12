package app.scriptmanager.data.binaries

import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL

class DownloadException(message: String) : IOException(message)

internal object Http {
    fun open(url: String, requireHttps: Boolean, rangeStart: Long?): HttpURLConnection {
        val parsed = try {
            URL(url)
        } catch (e: MalformedURLException) {
            throw DownloadException("Invalid URL: $url")
        }
        if (parsed.protocol != "https" && parsed.protocol != "http") throw DownloadException("Unsupported URL scheme.")
        if (requireHttps && parsed.protocol != "https") throw DownloadException("Only https:// downloads are allowed.")
        val connection = parsed.openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "ScriptManager")
        // Ranges and compression do not mix: always ask for the raw bytes.
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (rangeStart != null && rangeStart > 0) connection.setRequestProperty("Range", "bytes=$rangeStart-")
        return connection
    }

    /** After redirects the final URL must still be https. */
    fun checkFinalUrl(connection: HttpURLConnection, requireHttps: Boolean) {
        if (requireHttps && connection.url.protocol != "https") {
            connection.disconnect()
            throw DownloadException("The server redirected to an insecure (http) address.")
        }
    }
}
