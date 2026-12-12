package app.scriptmanager.data.binaries

import app.scriptmanager.core.storage.AppPaths
import app.scriptmanager.core.util.ByteFormat
import app.scriptmanager.data.db.BinaryDao
import app.scriptmanager.data.db.BinaryEntity
import app.scriptmanager.data.db.BinaryVersionEntity
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.binaries.BinaryManifest
import app.scriptmanager.domain.binaries.BinarySelection
import app.scriptmanager.domain.binaries.ManifestPackage
import app.scriptmanager.domain.binaries.ManifestParser
import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.BinaryStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Downloads, verifies, installs, tests, updates and removes the managed binaries.
 *
 * Install pipeline: manifest -> pick package for this device's ABI -> download (resumable) ->
 * SHA-256 check -> extract into a staging directory -> move to bin/pkgs/<package>/<version> ->
 * write a launcher into bin/current -> execute `--version` through that launcher -> only then
 * record the binary as INSTALLED. Any failure leaves the previous working install untouched.
 *
 * One install/uninstall/test runs at a time. Operations run in the app scope, so leaving the screen
 * does not cancel them, but Android may stop the process when the app is in the background.
 */
class BinaryManager(
    private val paths: AppPaths,
    private val dao: BinaryDao,
    private val settings: SettingsRepository,
    private val manifestClient: ManifestClient,
    private val downloader: Downloader,
    private val tester: BinaryTester,
    val deviceAbis: List<String>,
    private val defaultManifestUrl: String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis
) {
    enum class Phase { PREPARING, DOWNLOADING, VERIFYING, EXTRACTING, TESTING }

    data class Operation(
        val binary: BinaryId,
        val phase: Phase,
        val bytesDone: Long = 0,
        val totalBytes: Long? = null,
        val speedBytesPerSecond: Long = 0,
        val message: String? = null
    )

    data class RefreshResult(val success: Boolean, val message: String, val retryable: Boolean = false)

    private val _operations = MutableStateFlow<Map<BinaryId, Operation>>(emptyMap())
    val operations: StateFlow<Map<BinaryId, Operation>> = _operations.asStateFlow()

    private val _manifest = MutableStateFlow<BinaryManifest?>(null)
    val manifest: StateFlow<BinaryManifest?> = _manifest.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val jobs = HashMap<BinaryId, Job>()
    private val jobsLock = Any()
    private val workMutex = Mutex()

    // ---------------------------------------------------------------- startup

    fun initialize() {
        scope.launch(Dispatchers.IO) {
            paths.binStagingDir.deleteRecursively() // leftovers of an interrupted install
            paths.binStagingDir.mkdirs()
            loadCachedManifest()
            verifyInstalled()
        }
    }

    private fun loadCachedManifest() {
        val file = paths.manifestCacheFile
        if (!file.isFile) return
        val parsed = runCatching { ManifestParser.parse(file.readText()) }.getOrNull()
        _manifest.value = parsed?.manifest
    }

    /** Marks binaries whose files disappeared (cleared storage, manual deletion) as failed. */
    private suspend fun verifyInstalled() {
        val versions = dao.getAllVersions().groupBy { it.binaryName }
        dao.getAll().filter { it.status == BinaryStatus.INSTALLED.name }.forEach { row ->
            val id = BinaryId.fromCommand(row.name) ?: return@forEach
            val target = versions[row.name]?.firstOrNull()?.installedPath
            if (!File(paths.binShimDir, id.commandName).isFile || target == null || !File(target).isFile) {
                dao.updateStatus(row.name, BinaryStatus.FAILED.name, "The installed files are missing. Reinstall it.")
            }
        }
    }

    // --------------------------------------------------------------- manifest

    private suspend fun effectiveManifestUrl(): String =
        settings.settings.first().binaryManifestUrl.trim().ifBlank { defaultManifestUrl }

    suspend fun refreshManifest(): RefreshResult {
        val url = effectiveManifestUrl()
        if (url.isBlank()) return RefreshResult(false, "No manifest URL is configured. Set one in Settings.")
        _checking.value = true
        try {
            val text = manifestClient.fetch(url)
            val parsed = ManifestParser.parse(text)
            val manifest = parsed.manifest
                ?: return RefreshResult(false, parsed.issues.firstOrNull()?.message ?: "Invalid manifest.")
            withContext(Dispatchers.IO) {
                paths.manifestCacheFile.parentFile?.mkdirs()
                val temp = File(paths.manifestCacheFile.path + ".tmp")
                temp.writeText(text)
                temp.renameTo(paths.manifestCacheFile)
            }
            _manifest.value = manifest
            val now = clock()
            BinaryId.entries.filter { it.supportedInitially }.forEach { id ->
                dao.insertIfAbsent(BinaryEntity(id.commandName))
                dao.updateLatest(id.commandName, BinarySelection.latest(manifest, id, deviceAbis)?.version, now)
            }
            return RefreshResult(true, "Manifest loaded: ${manifest.packages.size} packages.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return RefreshResult(false, "Could not load the manifest: ${e.message}", retryable = true)
        } finally {
            _checking.value = false
        }
    }

    fun checkForUpdates() {
        scope.launch { _events.tryEmit(refreshManifest().message) }
    }

    fun availableVersions(id: BinaryId, manifest: BinaryManifest? = _manifest.value): List<String> =
        manifest?.let { m -> BinarySelection.candidates(m, id, deviceAbis).map { it.version } }.orEmpty()

    // ------------------------------------------------------------- operations

    private fun setOperation(operation: Operation) = _operations.update { it + (operation.binary to operation) }
    private fun clearOperation(id: BinaryId) = _operations.update { it - id }

    private fun launchOperation(id: BinaryId, block: suspend () -> Unit) {
        synchronized(jobsLock) {
            if (jobs[id]?.isActive == true) return
            setOperation(Operation(id, Phase.PREPARING, message = "Waiting for other operations…"))
            jobs[id] = scope.launch {
                try {
                    workMutex.withLock { block() }
                } catch (e: CancellationException) {
                    _events.tryEmit("${id.displayName}: cancelled.")
                    throw e
                } catch (e: InstallException) {
                    recordFailure(id, e.message ?: "Failed.")
                } catch (e: IOException) {
                    recordFailure(id, "Network or storage error: ${e.message}")
                } catch (e: Exception) {
                    recordFailure(id, "Unexpected error: ${e.message}")
                } finally {
                    clearOperation(id)
                }
            }
        }
    }

    fun cancel(id: BinaryId) {
        synchronized(jobsLock) { jobs[id]?.cancel() }
    }

    /** Install the newest version, or [version] when given. [reinstall] discards the unpacked files first. */
    fun startInstall(id: BinaryId, version: String? = null, reinstall: Boolean = false) {
        if (!id.supportedInitially) return
        launchOperation(id) { install(id, version, reinstall, asDependency = false) }
    }

    fun startTest(id: BinaryId) {
        launchOperation(id) {
            setOperation(Operation(id, Phase.TESTING))
            val shim = File(paths.binShimDir, id.commandName)
            if (!shim.isFile) throw InstallException("It is not installed.")
            val result = withContext(Dispatchers.IO) { tester.test(id, shim, paths.tmpDir, listOf(paths.binShimDir)) }
            if (result.ok) {
                val row = dao.get(id.commandName)
                dao.saveInstall(
                    (row ?: BinaryEntity(id.commandName)).copy(
                        status = BinaryStatus.INSTALLED.name,
                        activeVersion = result.detectedVersion,
                        lastError = null
                    ),
                    dao.getVersions(id.commandName).firstOrNull()
                )
                _events.tryEmit("${id.displayName} works (version ${result.detectedVersion}).")
            } else {
                dao.updateStatus(id.commandName, BinaryStatus.FAILED.name, result.error)
                _events.tryEmit("${id.displayName} test failed: ${result.error}")
            }
        }
    }

    fun startUninstall(id: BinaryId) {
        launchOperation(id) {
            val blocker = BinaryId.entries.firstOrNull { other ->
                other.requires == id && dao.get(other.commandName)?.status == BinaryStatus.INSTALLED.name
            }
            if (blocker != null) throw InstallException("Uninstall ${blocker.displayName} first, it needs ${id.displayName}.")
            withContext(Dispatchers.IO) { File(paths.binShimDir, id.commandName).delete() }
            val previous = dao.get(id.commandName)
            dao.saveInstall(
                BinaryEntity(id.commandName, latestVersion = previous?.latestVersion, lastCheckedAt = previous?.lastCheckedAt),
                null
            )
            withContext(Dispatchers.IO) { cleanupPackages() }
            _events.tryEmit("${id.displayName} was uninstalled.")
        }
    }

    // ------------------------------------------------------------ install flow

    private suspend fun isUsable(id: BinaryId): Boolean =
        dao.get(id.commandName)?.status == BinaryStatus.INSTALLED.name && File(paths.binShimDir, id.commandName).isFile

    private suspend fun install(id: BinaryId, requestedVersion: String?, reinstall: Boolean, asDependency: Boolean) {
        try {
            setOperation(Operation(id, Phase.PREPARING))
            val manifest = _manifest.value ?: run {
                val result = refreshManifest()
                if (!result.success) throw InstallException(result.message)
                _manifest.value ?: throw InstallException("No manifest is available.")
            }
            val wanted = requestedVersion
                ?: if (reinstall) dao.getVersions(id.commandName).firstOrNull()?.version else null
            val pkg = (wanted?.let { BinarySelection.forVersion(manifest, id, it, deviceAbis) }
                ?: if (requestedVersion == null) BinarySelection.latest(manifest, id, deviceAbis) else null)
                ?: throw InstallException(
                    "The manifest has no ${id.displayName} package${requestedVersion?.let { " version $it" } ?: ""} " +
                        "for this device (${deviceAbis.joinToString()})."
                )
            val provided = pkg.provides.first { it.binary == id }

            provided.runner?.let { runner ->
                if (!isUsable(runner)) {
                    setOperation(Operation(id, Phase.PREPARING, message = "Installing ${runner.displayName} first…"))
                    install(runner, null, reinstall = false, asDependency = true)
                }
            }

            val packageDir = File(paths.binPackagesDir, pkg.id + File.separator + pkg.version)
            val marker = File(packageDir, VERIFIED_MARKER)
            if (reinstall) withContext(Dispatchers.IO) { packageDir.deleteRecursively() }
            if (!marker.isFile) fetchAndUnpack(id, pkg, packageDir)

            setOperation(Operation(id, Phase.TESTING))
            val executable = File(packageDir, provided.path)
            val command = listOfNotNull(
                provided.runner?.let { File(paths.binShimDir, it.commandName).absolutePath },
                executable.absolutePath
            )
            val temp = ShimWriter.writeTemp(paths.binShimDir, id.commandName, command)
            val result = withContext(Dispatchers.IO) { tester.test(id, temp, paths.tmpDir, listOf(paths.binShimDir)) }
            if (!result.ok) {
                temp.delete()
                withContext(Dispatchers.IO) { cleanupPackages(exceptDir = null) }
                throw InstallException("The execution test failed: ${result.error}")
            }
            ShimWriter.commit(temp, paths.binShimDir, id.commandName)

            val previous = dao.get(id.commandName)
            dao.saveInstall(
                BinaryEntity(
                    name = id.commandName,
                    status = BinaryStatus.INSTALLED.name,
                    activeVersion = result.detectedVersion,
                    latestVersion = BinarySelection.latest(manifest, id, deviceAbis)?.version ?: previous?.latestVersion,
                    lastCheckedAt = previous?.lastCheckedAt,
                    lastError = null
                ),
                BinaryVersionEntity(
                    binaryName = id.commandName,
                    version = pkg.version,
                    abi = pkg.abi,
                    sha256 = pkg.sha256,
                    installedPath = executable.absolutePath,
                    installedAt = clock()
                )
            )
            withContext(Dispatchers.IO) { cleanupPackages() }
            _events.tryEmit("${id.displayName} ${result.detectedVersion} is installed and tested.")
        } finally {
            if (asDependency) clearOperation(id)
        }
    }

    private suspend fun fetchAndUnpack(id: BinaryId, pkg: ManifestPackage, packageDir: File) {
        paths.binDownloadsDir.mkdirs()
        val needed = (pkg.size ?: DEFAULT_PACKAGE_BYTES) * 3
        if (paths.binDownloadsDir.usableSpace < needed) {
            throw InstallException("Not enough free storage: about ${ByteFormat.size(needed)} are needed.")
        }
        val part = File(paths.binDownloadsDir, "${pkg.id}-${pkg.version}-${pkg.abi}.part")

        setOperation(Operation(id, Phase.DOWNLOADING, totalBytes = pkg.size))
        downloader.download(pkg.url, part, pkg.size, ManifestParser.MAX_PACKAGE_BYTES) { progress ->
            setOperation(
                Operation(id, Phase.DOWNLOADING, progress.bytesDone, progress.totalBytes, progress.speedBytesPerSecond)
            )
        }

        // Nothing is unpacked or executed before the checksum matches.
        setOperation(Operation(id, Phase.VERIFYING))
        val actual = withContext(Dispatchers.IO) { Hashing.sha256(part) }
        if (!actual.equals(pkg.sha256, ignoreCase = true)) {
            part.delete()
            throw InstallException("Checksum mismatch: the download does not match the manifest and was discarded.")
        }

        setOperation(Operation(id, Phase.EXTRACTING))
        withContext(Dispatchers.IO) {
            val staging = File(paths.binStagingDir, UUID.randomUUID().toString())
            try {
                ArchiveInstaller.install(pkg, part, staging)
                packageDir.parentFile?.mkdirs()
                packageDir.deleteRecursively()
                if (!staging.renameTo(packageDir)) {
                    staging.copyRecursively(packageDir, overwrite = true)
                    ArchiveInstaller.markExecutables(pkg, packageDir) // a copy does not keep the executable bit
                }
                File(packageDir, VERIFIED_MARKER).writeText(pkg.sha256)
            } finally {
                staging.deleteRecursively()
            }
            part.delete()
        }
    }

    /** Removes package directories that no installed binary points to any more. */
    private suspend fun cleanupPackages(exceptDir: File? = null) {
        val referenced = dao.getAllVersions().map { File(it.installedPath).absolutePath }
        paths.binPackagesDir.listFiles()?.filter { it.isDirectory }?.forEach { packageRoot ->
            packageRoot.listFiles()?.filter { it.isDirectory }?.forEach { versionDir ->
                val prefix = versionDir.absolutePath + File.separator
                if (versionDir != exceptDir && referenced.none { it.startsWith(prefix) }) versionDir.deleteRecursively()
            }
            if (packageRoot.listFiles().isNullOrEmpty()) packageRoot.delete()
        }
    }

    private suspend fun recordFailure(id: BinaryId, message: String) {
        val row = dao.get(id.commandName)
        // A failed update must not break an install that still works.
        val status = if (row?.status == BinaryStatus.INSTALLED.name) BinaryStatus.INSTALLED else BinaryStatus.FAILED
        dao.insertIfAbsent(BinaryEntity(id.commandName))
        dao.updateStatus(id.commandName, status.name, message)
        _events.tryEmit("${id.displayName}: $message")
    }

    private companion object {
        const val VERIFIED_MARKER = ".verified"
        const val DEFAULT_PACKAGE_BYTES = 100L * 1024 * 1024
    }
}
