package app.scriptmanager.data.execution

import java.net.URLDecoder

/** The real shared storage path behind a picker URI, or null when the picker did not give one. */
object SharedPath {
    fun of(uri: String): String? {
        val encoded = uri.substringAfterLast('/').replace("+", "%2B")
        val id = URLDecoder.decode(encoded, "UTF-8")
        if (uri.startsWith("content://com.android.providers.downloads.documents/")) {
            return when {
                id.startsWith("raw:") -> id.removePrefix("raw:")
                id == "downloads" -> "/storage/emulated/0/Download"
                else -> null
            }
        }
        if (!uri.startsWith("content://com.android.externalstorage.documents/") || ':' !in id) return null
        val volume = id.substringBefore(':')
        val root = when (volume) {
            "primary" -> "/storage/emulated/0"
            "home" -> "/storage/emulated/0/Documents"
            else -> "/storage/$volume"
        }
        val path = id.substringAfter(':')
        return if (path.isEmpty()) root else "$root/$path"
    }
}
