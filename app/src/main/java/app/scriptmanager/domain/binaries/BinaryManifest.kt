package app.scriptmanager.domain.binaries

import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.profile.ProfileRules
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class PackageFormat(val json: String) {
    /** A ZIP archive that is extracted into the package directory. */
    ZIP("zip"),

    /** A single file saved as-is under the (flat) path of the one binary it provides. */
    RAW("raw")
}

data class ManifestBinary(
    val binary: BinaryId,
    /** Path of the executable (or script/archive file) inside the package. */
    val path: String,
    /** Binary that must run this file, e.g. python3 for the yt-dlp zipapp. */
    val runner: BinaryId?
)

data class ManifestPackage(
    val id: String,
    val version: String,
    /** arm64-v8a, armeabi-v7a, x86_64 or "any" for platform independent files. */
    val abi: String,
    val url: String,
    val sha256: String,
    val size: Long?,
    val format: PackageFormat,
    val provides: List<ManifestBinary>,
    /** Extra files that must be marked executable. */
    val executables: List<String>
)

data class BinaryManifest(
    val schemaVersion: Int,
    val generatedAt: String?,
    val packages: List<ManifestPackage>
)

/**
 * Binary manifest, schema version 1 (see docs/BINARY_PACKAGES.md).
 * Invalid packages are skipped with a warning so that one bad entry cannot hide the others.
 */
object ManifestParser {
    const val SCHEMA_VERSION = 1
    const val MAX_PACKAGE_BYTES = 2L * 1024 * 1024 * 1024
    val ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "any")

    private val PACKAGE_ID = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")
    private val VERSION = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]{0,39}$")
    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")

    data class Result(val manifest: BinaryManifest?, val issues: List<ValidationIssue>) {
        val hasErrors: Boolean get() = manifest == null
    }

    fun parse(text: String): Result {
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return fatal("The manifest is not valid JSON: ${e.message}")
        }
        if (!root.has("schema_version")) return fatal("The manifest has no schema_version.")
        val version = root.optInt("schema_version", -1)
        if (version != SCHEMA_VERSION) {
            return fatal("Unsupported manifest schema_version ${root.opt("schema_version")} (this app supports $SCHEMA_VERSION).")
        }
        val array = root.optJSONArray("packages") ?: return fatal("The manifest has no \"packages\" array.")
        val issues = mutableListOf<ValidationIssue>()
        val packages = mutableListOf<ManifestPackage>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            if (obj == null) {
                issues += warning("Package ${i + 1} is not an object and was skipped.")
                continue
            }
            parsePackage(obj, i, issues)?.let { packages += it }
        }
        return Result(
            BinaryManifest(version, root.optString("generated_at", "").ifEmpty { null }, packages),
            issues
        )
    }

    private fun fatal(message: String) =
        Result(null, listOf(ValidationIssue(IssueSeverity.ERROR, "manifest", message)))

    private fun warning(message: String) = ValidationIssue(IssueSeverity.WARNING, "manifest", message)

    private fun parsePackage(obj: JSONObject, index: Int, issues: MutableList<ValidationIssue>): ManifestPackage? {
        val label = obj.optString("id", "#${index + 1}")
        fun skip(reason: String): ManifestPackage? {
            issues += warning("Package '$label' was skipped: $reason")
            return null
        }

        val id = obj.optString("id", "")
        if (!PACKAGE_ID.matches(id)) return skip("invalid id.")
        val version = obj.optString("version", "")
        if (!VERSION.matches(version)) return skip("invalid version.")
        val abi = obj.optString("abi", "")
        if (abi !in ABIS) return skip("unsupported abi '$abi'.")
        val url = obj.optString("url", "")
        if (!url.startsWith("https://") || url.length < 12) return skip("the download URL must start with https://.")
        val sha = obj.optString("sha256", "")
        if (!SHA256.matches(sha)) return skip("sha256 must be 64 hexadecimal characters.")
        val size = if (obj.has("size") && !obj.isNull("size")) (obj.opt("size") as? Number)?.toLong() else null
        if (obj.has("size") && !obj.isNull("size") && (size == null || size <= 0 || size > MAX_PACKAGE_BYTES)) {
            return skip("invalid size.")
        }
        val format = PackageFormat.entries.firstOrNull { it.json == obj.optString("format", "") }
            ?: return skip("unknown format (use zip or raw).")

        val providesArray = obj.optJSONArray("provides")
        if (providesArray == null || providesArray.length() == 0) return skip("it provides no binaries.")
        val provides = mutableListOf<ManifestBinary>()
        for (i in 0 until providesArray.length()) {
            val entry = providesArray.optJSONObject(i) ?: return skip("provides[$i] is not an object.")
            val binary = BinaryId.fromCommand(entry.optString("binary", ""))
            if (binary == null) {
                issues += warning("Package '$id': unknown binary '${entry.optString("binary", "")}' ignored.")
                continue
            }
            val path = entry.optString("path", "")
            if (!ProfileRules.isSafeRelativePath(path)) return skip("unsafe path for ${binary.commandName}.")
            val runnerName = entry.optString("runner", "")
            val runner = if (runnerName.isEmpty()) null else BinaryId.fromCommand(runnerName)
            if (runnerName.isNotEmpty() && runner == null) return skip("unknown runner '$runnerName'.")
            if (runner != binary.requires) {
                return skip("runner for ${binary.commandName} must be ${binary.requires?.commandName ?: "empty"}.")
            }
            provides += ManifestBinary(binary, path, runner)
        }
        if (provides.isEmpty()) return skip("it provides no known binaries.")
        if (format == PackageFormat.RAW && (provides.size != 1 || provides.single().path.contains('/'))) {
            return skip("a raw package must provide exactly one binary with a flat file name.")
        }
        val executables = mutableListOf<String>()
        val executablesArray: JSONArray? = obj.optJSONArray("executables")
        if (executablesArray != null) {
            for (i in 0 until executablesArray.length()) {
                val path = executablesArray.optString(i, "")
                if (!ProfileRules.isSafeRelativePath(path)) return skip("unsafe path in executables.")
                executables += path
            }
        }
        return ManifestPackage(id, version, abi, url, sha.lowercase(), size, format, provides, executables)
    }
}
