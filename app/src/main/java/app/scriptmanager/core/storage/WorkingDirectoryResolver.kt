package app.scriptmanager.core.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.model.WorkingDirSpec
import app.scriptmanager.domain.profile.ProfileRules
import java.io.File

data class DirCheck(val ok: Boolean, val message: String, val directory: File? = null)

/**
 * Checks that a profile's working directory is usable.
 *
 * A SAF tree URI is not a Linux path, so a SAF profile runs in an app-private staging directory
 * (returned in [DirCheck.directory]) and results are synced to the chosen folder by the
 * execution engine in Phase 6. This class only verifies access.
 */
class WorkingDirectoryResolver(private val context: Context, private val paths: AppPaths) {

    fun validate(profileId: String, spec: WorkingDirSpec): DirCheck {
        if (!ProfileRules.ID_REGEX.matches(profileId)) return DirCheck(false, "Invalid profile ID.")
        val sub = spec.subPath
        if (sub != null && !ProfileRules.isSafeRelativePath(sub)) {
            return DirCheck(false, "Sub folder must be a relative path without '..'.")
        }
        return when (spec.mode) {
            WorkingDirMode.APP_PRIVATE -> checkLocal(paths.profileWorkDir(profileId), sub, "App-private")
            WorkingDirMode.APP_EXTERNAL -> {
                val external = context.getExternalFilesDir("workdirs")
                    ?: return DirCheck(false, "App external storage is not available.")
                if (Environment.getExternalStorageState(external) != Environment.MEDIA_MOUNTED) {
                    return DirCheck(false, "External storage is not mounted.")
                }
                checkLocal(File(external, profileId), sub, "App external")
            }
            WorkingDirMode.SAF -> checkSaf(profileId, spec.safUri)
        }
    }

    private fun checkLocal(base: File, sub: String?, label: String): DirCheck {
        val dir = if (sub == null) base else File(base, sub)
        if (!dir.isDirectory && !dir.mkdirs()) return DirCheck(false, "Cannot create ${dir.path}.")
        if (!dir.canWrite()) return DirCheck(false, "${dir.path} is not writable.")
        return DirCheck(true, "$label directory is ready: ${dir.path}", dir)
    }

    private fun checkSaf(profileId: String, uriString: String?): DirCheck {
        if (uriString.isNullOrBlank()) return DirCheck(false, "No folder selected.")
        val uri = Uri.parse(uriString)
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        if (!granted) return DirCheck(false, "Access to this folder was lost. Choose the folder again.")
        val document = DocumentFile.fromTreeUri(context, uri)
        if (document == null || !document.exists() || !document.isDirectory) {
            return DirCheck(false, "The selected folder no longer exists.")
        }
        if (!document.canWrite()) return DirCheck(false, "The selected folder is not writable.")
        return DirCheck(
            true,
            "Folder '${document.name}' is accessible. Scripts run in an app-private staging directory and results are copied here.",
            paths.profileWorkDir(profileId)
        )
    }
}
