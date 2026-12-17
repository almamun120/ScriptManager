package app.scriptmanager.domain.binaries

import app.scriptmanager.domain.model.BinaryId

/** Orders dotted version strings: 7.1.1 > 7.1, 2025.01.02 > 2024.12.06, 1.0 > 1.0rc1. */
object VersionComparator : Comparator<String> {
    private val TOKEN = Regex("\\d+|[A-Za-z]+")

    override fun compare(a: String, b: String): Int {
        val x = TOKEN.findAll(a).map { it.value }.toList()
        val y = TOKEN.findAll(b).map { it.value }.toList()
        val common = minOf(x.size, y.size)
        for (i in 0 until common) {
            val c = compareToken(x[i], y[i])
            if (c != 0) return c
        }
        return when {
            x.size == y.size -> 0
            x.size > y.size -> if (x[common][0].isDigit()) 1 else -1 // extra number = newer, extra word = pre-release
            else -> if (y[common][0].isDigit()) -1 else 1
        }
    }

    private fun compareToken(a: String, b: String): Int {
        val aNumber = a[0].isDigit()
        val bNumber = b[0].isDigit()
        return when {
            aNumber && bNumber -> {
                val x = a.trimStart('0')
                val y = b.trimStart('0')
                if (x.length != y.length) x.length.compareTo(y.length) else x.compareTo(y)
            }
            aNumber -> 1
            bNumber -> -1
            else -> a.compareTo(b)
        }
    }
}

object BinarySelection {
    val SUPPORTED_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

    /** Lower is better. ABI specific packages beat "any"; earlier device ABIs beat later ones. */
    private fun rank(abi: String, deviceAbis: List<String>): Int? = when {
        abi == "any" -> Int.MAX_VALUE
        abi in SUPPORTED_ABIS -> deviceAbis.indexOf(abi).takeIf { it >= 0 }
        else -> null
    }

    /** One best package per version that provides [id] and runs on this device, newest first. */
    fun candidates(manifest: BinaryManifest, id: BinaryId, deviceAbis: List<String>): List<ManifestPackage> =
        manifest.packages
            .filter { pkg -> pkg.provides.any { it.binary == id } }
            .mapNotNull { pkg -> rank(pkg.abi, deviceAbis)?.let { pkg to it } }
            .groupBy { it.first.version }
            .map { (_, group) -> group.minBy { it.second }.first }
            .sortedWith { a, b -> VersionComparator.compare(b.version, a.version) }

    fun latest(manifest: BinaryManifest, id: BinaryId, deviceAbis: List<String>): ManifestPackage? =
        candidates(manifest, id, deviceAbis).firstOrNull()

    fun forVersion(manifest: BinaryManifest, id: BinaryId, version: String, deviceAbis: List<String>): ManifestPackage? =
        candidates(manifest, id, deviceAbis).firstOrNull { it.version == version }
}

/** Extracts the version number from the output of `<tool> --version`. */
object VersionOutputParser {
    fun parse(id: BinaryId, output: String): String? {
        val text = output.trim()
        if (text.isEmpty()) return null
        return when (id) {
            BinaryId.YT_DLP ->
                Regex("^(\\d{4}\\.\\d{2}\\.\\d{2}(?:\\.\\d+)?)", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
            BinaryId.FFMPEG, BinaryId.FFPROBE, BinaryId.FFPLAY -> {
                val match = Regex("${id.commandName} version (\\S+)").find(text)?.groupValues?.get(1) ?: return null
                if (Regex("^n\\d").containsMatchIn(match)) match.substring(1) else match
            }
            BinaryId.ARIA2C -> Regex("aria2 version (\\S+)").find(text)?.groupValues?.get(1)
            BinaryId.PYTHON3 -> Regex("Python (\\d+\\.\\d+\\.\\d+\\S*)").find(text)?.groupValues?.get(1)
            BinaryId.BUSYBOX -> Regex("BusyBox v(\\S+)").find(text)?.groupValues?.get(1)
        }
    }
}
