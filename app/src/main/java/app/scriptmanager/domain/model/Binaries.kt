package app.scriptmanager.domain.model

enum class BinaryId(
    val commandName: String,
    val displayName: String,
    val supportedInitially: Boolean,
    val note: String? = null,
    /** Arguments that make the tool print its version and exit. */
    val versionArgs: List<String> = listOf("--version"),
    private val requiresCommand: String? = null,
    /** True for runtimes that exist only because another tool needs them. */
    val isDependency: Boolean = false
) {
    YT_DLP("yt-dlp", "yt-dlp", true, requiresCommand = "python3"),
    FFMPEG("ffmpeg", "FFmpeg", true, versionArgs = listOf("-version")),
    FFPROBE("ffprobe", "FFprobe", true, versionArgs = listOf("-version")),
    FFPLAY(
        "ffplay", "FFplay", false,
        "Unsupported: FFplay needs SDL display/audio integration that is not available in this version.",
        versionArgs = listOf("-version")
    ),
    ARIA2C("aria2c", "aria2c", true),
    PYTHON3("python3", "Python runtime", true, "Required by yt-dlp.", isDependency = true),
    BUSYBOX(
        "busybox", "BusyBox shell", true,
        "Optional. Scripts run with BusyBox ash when it is installed, otherwise with the Android system shell.",
        versionArgs = listOf("--help"), isDependency = true
    );

    /** The binary that must be installed before this one works (yt-dlp runs on Python). */
    val requires: BinaryId?
        get() = requiresCommand?.let { name -> entries.firstOrNull { it.commandName == name } }

    companion object {
        fun fromCommand(name: String): BinaryId? = entries.firstOrNull { it.commandName == name }
    }
}

enum class BinaryStatus {
    NOT_INSTALLED, PREPARING, DOWNLOADING, VERIFYING, EXTRACTING, TESTING, INSTALLED, FAILED, UNSUPPORTED;

    companion object {
        fun fromName(name: String): BinaryStatus? = entries.firstOrNull { it.name == name }
    }
}

data class BinarySummary(
    val id: BinaryId,
    val status: BinaryStatus,
    /** Version detected by running the installed binary. */
    val version: String?,
    val latestVersion: String?,
    /** Version of the installed package as listed in the manifest. */
    val installedPackageVersion: String? = null,
    val updateAvailable: Boolean = false,
    val lastError: String? = null,
    val lastCheckedAt: Long? = null
)

data class ProfileSummary(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val category: String?,
    val workingDirMode: WorkingDirMode,
    val createdAt: Long,
    val updatedAt: Long
)

data class HistoryEntry(
    val id: Long,
    val profileName: String,
    val startedAt: Long,
    val endedAt: Long?,
    val status: ExecutionState,
    val exitCode: Int?,
    val profileId: String = "",
    val logPath: String? = null
)
