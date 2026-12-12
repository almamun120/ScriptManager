package app.scriptmanager.data.binaries

import java.io.File
import java.io.IOException

/**
 * Every installed binary gets a tiny launcher script in the PATH directory:
 *
 *   #!/system/bin/sh
 *   exec '/abs/path/to/binary' "$@"
 *
 * This keeps PATH stable across versions and lets a script-style binary (the yt-dlp zipapp)
 * run through its runner (Python) without a custom shebang.
 */
object ShimWriter {
    const val DEFAULT_SHELL = "/system/bin/sh"

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun content(command: List<String>, shell: String = DEFAULT_SHELL): String =
        "#!$shell\nexec " + command.joinToString(" ") { quote(it) } + " \"\$@\"\n"

    /** Writes the launcher under a temporary name so it can be tested before it replaces the old one. */
    @Throws(IOException::class)
    fun writeTemp(dir: File, name: String, command: List<String>, shell: String = DEFAULT_SHELL): File {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.path}")
        val file = File(dir, ".new-$name")
        file.writeText(content(command, shell))
        if (!file.setExecutable(true, false)) throw IOException("Cannot mark the launcher as executable.")
        return file
    }

    @Throws(IOException::class)
    fun commit(temp: File, dir: File, name: String) {
        val target = File(dir, name)
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) throw IOException("Cannot install the launcher for $name.")
        }
    }
}
