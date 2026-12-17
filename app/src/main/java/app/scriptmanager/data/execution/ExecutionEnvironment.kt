package app.scriptmanager.data.execution

import java.io.File

/** Builds the environment of a script process. PATH, HOME and TMPDIR are controlled by the app. */
object ExecutionEnvironment {
    const val SYSTEM_PATH = "/system/bin:/system/xbin"

    fun build(
        inherited: Map<String, String>,
        profileEnv: Map<String, String>,
        formEnv: Map<String, String>,
        profileId: String,
        workDir: File,
        homeDir: File,
        runDir: File,
        binDir: File
    ): Map<String, String> {
        val env = LinkedHashMap(inherited)
        profileEnv.forEach { (key, value) -> if (key != "PATH") env[key] = value }
        env.putAll(formEnv)
        env["PATH"] = binDir.absolutePath + ":" + SYSTEM_PATH
        env["HOME"] = homeDir.absolutePath
        env["TMPDIR"] = runDir.absolutePath
        env["PWD"] = workDir.absolutePath
        env["SM_PROFILE_ID"] = profileId
        env["SM_RUN_DIR"] = runDir.absolutePath
        return env
    }
}
