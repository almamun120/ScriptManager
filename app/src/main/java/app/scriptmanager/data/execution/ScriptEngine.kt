package app.scriptmanager.data.execution

import app.scriptmanager.core.storage.AppPaths
import app.scriptmanager.core.storage.WorkingDirectoryResolver
import app.scriptmanager.data.db.ExecutionHistoryEntity
import app.scriptmanager.data.db.HistoryDao
import app.scriptmanager.data.files.ScriptStore
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.domain.execution.ExecutionStateMachine
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.SecretMasker
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.profile.ProfileRules
import app.scriptmanager.domain.script.CommandTemplate
import app.scriptmanager.domain.variables.ControlType
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.StageDirection
import app.scriptmanager.domain.variables.VariableDef
import app.scriptmanager.domain.variables.VariableParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** What the UI shows for one profile. */
data class RunInfo(
    val profileId: String,
    val profileName: String,
    val state: ExecutionState,
    val pid: Int? = null,
    val historyId: Long? = null,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val exitCode: Int? = null,
    val message: String? = null
)

/**
 * Runs profiles: PLAY starts a new process, PUSH pauses/resumes it, END stops it.
 * Every state shown comes from a real process: pause and resume are verified through /proc,
 * and a run is only reported as finished after the process has actually exited.
 */
class ScriptEngine(
    private val paths: AppPaths,
    private val repository: ProfileRepository,
    private val historyDao: HistoryDao,
    private val scriptStore: ScriptStore,
    private val resolver: WorkingDirectoryResolver,
    private val runtime: ScriptRuntime,
    private val staging: SafStaging,
    private val controller: ProcessController,
    private val serviceController: ServiceController,
    private val scope: CoroutineScope,
    private val inheritedEnvironment: () -> Map<String, String> = { System.getenv() },
    private val clock: () -> Long = System::currentTimeMillis
) {
    private class StartFailure(message: String) : Exception(message)

    private class StagedFolder(val dir: File, val treeUri: String)

    private class Session(val profileId: String) {
        @Volatile var name: String = profileId
        @Volatile var state: ExecutionState = ExecutionState.STARTING
        @Volatile var process: TermuxProcess? = null
        @Volatile var stopRequested = false
        @Volatile var history: ExecutionHistoryEntity? = null
        @Volatile var startedAt: Long? = null
        @Volatile var endedAt: Long? = null
        @Volatile var exitCode: Int? = null
        @Volatile var message: String? = null
        val controlBusy = AtomicBoolean(false)
    }

    private val lock = Any()
    private val sessions = HashMap<String, Session>()
    private val outputs = ConcurrentHashMap<String, RunOutput>()
    private val secretMemory = ConcurrentHashMap<String, Map<String, String>>()
    private var lastServiceCount = 0

    private val _runs = MutableStateFlow<Map<String, RunInfo>>(emptyMap())
    val runs: StateFlow<Map<String, RunInfo>> = _runs.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun output(profileId: String): RunOutput = outputs.getOrPut(profileId) { RunOutput() }

    fun stateOf(profileId: String): ExecutionState = _runs.value[profileId]?.state ?: ExecutionState.IDLE

    /** Marks runs that were active when the app process died as failed; nothing can still be running. */
    fun initialize() {
        scope.launch(Dispatchers.IO) {
            val now = clock()
            historyDao.getActive().forEach { row ->
                historyDao.update(row.copy(status = ExecutionState.FAILED.name, endedAt = row.endedAt ?: now))
            }
        }
    }

    // ------------------------------------------------------------------ PLAY

    /**
     * Starts the profile. [values] are the current form values (including secrets, which are never stored);
     * without them the saved values are used.
     */
    fun play(profileId: String, values: Map<String, String>? = null) {
        val session: Session
        synchronized(lock) {
            val current = sessions[profileId]?.state ?: ExecutionState.IDLE
            if (!ExecutionStateMachine.canPlay(current)) {
                _events.tryEmit("This profile is already running.")
                return
            }
            session = Session(profileId)
            sessions[profileId] = session
        }
        publish(session)
        updateService()
        scope.launch(Dispatchers.IO) { runSession(session, values) }
    }

    private suspend fun runSession(s: Session, overrideValues: Map<String, String>?) {
        var runDir: File? = null
        val stagedFolders = mutableListOf<StagedFolder>()
        var ticker: Job? = null
        val output = output(s.profileId)
        var syncSafWorkDir: String? = null
        var workDir: File? = null
        output.reset(null) // a failure before the log file exists must not show the previous run's lines
        try {
            val profile = repository.load(s.profileId) ?: throw StartFailure("The profile no longer exists.")
            s.name = profile.name
            if (!profile.enabled) throw StartFailure("The profile is disabled.")
            val parsed = VariableParser.parse(profile.variables)
            if (parsed.hasErrors) throw StartFailure("Fix the variable definitions in the editor first.")
            val defs = parsed.defs

            var values = FormEngine.initialValues(defs, repository.loadValues(s.profileId))
            secretMemory[s.profileId]?.let { values = values + it }
            if (overrideValues != null) {
                values = values + overrideValues.filterKeys { it in values.keys }
                secretMemory[s.profileId] = defs.filter { it.isSecret && it.control.producesValue }
                    .mapNotNull { def -> values[def.name]?.let { def.name to it } }.toMap()
            }
            val errors = FormEngine.validateForRun(defs, values)
            if (errors.isNotEmpty()) {
                val labels = defs.associate { it.name to it.label }
                throw StartFailure("Check the inputs: " + errors.joinToString("; ") { "${labels[it.name]}: ${it.message}" })
            }

            val dirCheck = resolver.validate(profile.id, profile.workingDir)
            if (!dirCheck.ok) throw StartFailure(dirCheck.message)
            workDir = dirCheck.directory ?: throw StartFailure("The working directory is not available.")
            if (!workDir.isDirectory && !workDir.mkdirs()) throw StartFailure("Cannot create the working directory ${workDir.path}.")
            var changeDir = ""
            if (profile.workingDir.mode == WorkingDirMode.SAF) {
                val path = profile.workingDir.safUri?.let { SharedPath.of(it) }
                    ?: throw StartFailure("Termux cannot use this working folder. Choose it again from Internal storage.")
                changeDir = "cd '" + path.replace("'", "'\\''") + "' || exit 1\n"
            }

            val script = scriptStore.scriptPath(profile.id, profile.scriptFilename)
            if (!script.isFile) throw StartFailure("The script file is missing.")
            if (s.stopRequested) throw StartFailure("Stopped before it started.")

            runDir = File(paths.runsDir, "${profile.id}-${clock()}").also { it.mkdirs() }
            val homeDir = paths.profileHome(profile.id).also { it.mkdirs() }
            val formEnv = FormEngine.toEnvironment(defs, values).toMutableMap()
            for (def in defs) {
                if (def.control != ControlType.FILE_PICKER && def.control != ControlType.FOLDER_PICKER) continue
                val value = formEnv[FormEngine.ENV_PREFIX + def.name] ?: continue
                if (!value.startsWith("content://")) continue
                formEnv[FormEngine.ENV_PREFIX + def.name] = SharedPath.of(value)
                    ?: throw StartFailure("${def.label}: choose the file again from Internal storage, not from Recent or Downloads.")
            }
            val environment = ExecutionEnvironment.build(
                inherited = inheritedEnvironment(),
                profileEnv = profile.env,
                formEnv = formEnv,
                profileId = profile.id,
                workDir = workDir,
                homeDir = homeDir,
                runDir = runDir,
                binDir = paths.binShimDir
            )
            val masker = SecretMasker(FormEngine.secretValues(defs, values))

            val startedAt = clock()
            val historyId = historyDao.insert(
                ExecutionHistoryEntity(
                    profileId = profile.id, profileName = profile.name,
                    startedAt = startedAt, status = ExecutionState.STARTING.name
                )
            )
            val logFile = File(paths.logsDir, "run-$historyId.log")
            val history = ExecutionHistoryEntity(
                id = historyId, profileId = profile.id, profileName = profile.name,
                startedAt = startedAt, status = ExecutionState.STARTING.name, logPath = logFile.absolutePath
            )
            historyDao.update(history)
            s.history = history
            s.startedAt = startedAt
            output.reset(logFile)
            system(output, "Starting ${profile.name} with Termux bash")

            val process = try {
                TermuxProcess.start(changeDir + extraScripts(script) + CommandTemplate.apply(script.readText(), defs.map { it.name }.toSet(), FormEngine.ENV_PREFIX), profile.args, profile.env + formEnv, masker) { output.append(it) }
            } catch (e: IOException) {
                updateHistory(s, ExecutionState.FAILED, exitCode = null, ended = true)
                throw StartFailure("Could not start the script: ${e.message}")
            }
            s.process = process
            transition(s, ExecutionState.RUNNING, onlyFrom = ExecutionState.STARTING)
            s.message = null
            updateHistory(s, s.state)
            publish(s)
            system(output, "Process ${process.pid} started in Termux")
            ticker = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(100)
                    output.publish()
                }
            }
            if (s.stopRequested) process.terminate()

            val exitCode = process.awaitExit()
            ticker?.cancel()
            system(output, "Process exited with code $exitCode")

            val needsCopy = stagedFolders.isNotEmpty() || syncSafWorkDir != null
            if (needsCopy) {
                synchronized(lock) { if (ExecutionStateMachine.canTransition(s.state, ExecutionState.STOPPING)) s.state = ExecutionState.STOPPING }
                s.message = "Copying results…"
                publish(s)
                copyResults(output, stagedFolders, syncSafWorkDir, workDir, startedAt)
            }
            finish(s, ExecutionStateMachine.finalState(s.stopRequested, exitCode), exitCode)
        } catch (e: StartFailure) {
            system(output, e.message ?: "Failed to start.")
            val state = if (s.stopRequested) ExecutionState.STOPPED else ExecutionState.FAILED
            finish(s, state, null, e.message)
            _events.tryEmit("${s.name}: ${e.message}")
        } catch (e: Exception) {
            system(output, "Unexpected error: ${e.message}")
            finish(s, ExecutionState.FAILED, null, "Unexpected error: ${e.message}")
            _events.tryEmit("${s.name}: unexpected error: ${e.message}")
        } finally {
            ticker?.cancel()
            output.close()
            runDir?.deleteRecursively()
        }
    }

    /** Shell lines that recreate the profile's other script files in Termux, under $SCRIPTS. */
    private fun extraScripts(main: File): String {
        val files = main.parentFile?.listFiles().orEmpty().filter {
            it.isFile && it.name != main.name && !it.name.startsWith(".") && it.name != "s.sh" &&
                ProfileRules.FILENAME_REGEX.matches(it.name)
        }
        if (files.sumOf { it.length() } > 100_000) throw StartFailure("The extra scripts are too large (limit 100 KB).")
        return "export SCRIPTS=\"\$(dirname \"\$0\")\"\n" + files.joinToString("") { file ->
            val end = "SM_END_" + java.util.UUID.randomUUID().toString().replace("-", "")
            val body = file.readText().removeSuffix("\n")
            "cat > \"\$SCRIPTS\"/'" + file.name.replace("'", "'\\''") + "' <<'$end'\n$body\n$end\n"
        }
    }

    private fun stageVariables(
        defs: List<VariableDef>,
        values: Map<String, String>,
        runDir: File,
        formEnv: MutableMap<String, String>,
        staged: MutableList<StagedFolder>
    ) {
        val states = FormEngine.evaluate(defs, values)
        for (def in defs) {
            if (states[def.name]?.visible != true) continue
            val value = values[def.name].orEmpty()
            if (!value.startsWith("content://")) continue
            when (def.control) {
                ControlType.FILE_PICKER -> {
                    val local = staging.copyFileIn(value, File(runDir, "inputs/${def.name}"), MAX_STAGED_FILE_BYTES)
                    formEnv[FormEngine.ENV_PREFIX + def.name] = local.absolutePath
                }
                ControlType.FOLDER_PICKER -> {
                    val dir = File(runDir, "folders/${def.name}").also { it.mkdirs() }
                    if (def.stageDirection != StageDirection.OUT) {
                        staging.copyTreeIn(value, dir, MAX_STAGED_FILES, MAX_STAGED_TREE_BYTES)
                    }
                    formEnv[FormEngine.ENV_PREFIX + def.name] = dir.absolutePath
                    if (def.stageDirection != StageDirection.IN) staged += StagedFolder(dir, value)
                }
                else -> Unit
            }
        }
    }

    private fun copyResults(
        output: RunOutput,
        folders: List<StagedFolder>,
        safWorkDir: String?,
        workDir: File?,
        startedAt: Long
    ) {
        val since = startedAt - 2_000
        folders.forEach { folder ->
            val result = staging.syncTreeOut(folder.dir, folder.treeUri, since)
            system(output, "Copied ${result.copied} file(s) to the chosen folder" + if (result.failed > 0) " (${result.failed} failed)" else "")
        }
        if (safWorkDir != null && workDir != null) {
            val result = staging.syncTreeOut(workDir, safWorkDir, since)
            system(output, "Copied ${result.copied} file(s) to the working folder" + if (result.failed > 0) " (${result.failed} failed)" else "")
        }
    }

    // ------------------------------------------------------------------ PUSH

    /** Pause when RUNNING, resume when PAUSED. The state only changes after the OS confirmed it. */
    fun push(profileId: String) {
        val s = synchronized(lock) { sessions[profileId] }
        if (s == null || !ExecutionStateMachine.canPush(s.state)) {
            _events.tryEmit("PUSH works only while a script is running or paused.")
            return
        }
        if (!s.controlBusy.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val process = s.process
                if (process == null) {
                    _events.tryEmit("The process has not started yet.")
                    return@launch
                }
                val pausing = s.state == ExecutionState.RUNNING
                val result = if (pausing) process.suspend() else process.resume()
                if (result.ok) {
                    val target = if (pausing) ExecutionState.PAUSED else ExecutionState.RUNNING
                    val changed = transition(s, target, onlyFrom = if (pausing) ExecutionState.RUNNING else ExecutionState.PAUSED)
                    if (changed) {
                        updateHistory(s, target)
                        system(output(profileId), if (pausing) "Paused (SIGSTOP)" else "Resumed (SIGCONT)")
                        publish(s)
                    }
                } else {
                    if (pausing) process.resume() // never leave the script half stopped
                    _events.tryEmit("${s.name}: ${result.message}")
                }
            } finally {
                s.controlBusy.set(false)
            }
        }
    }

    /** Sends one line to the running script's standard input. */
    fun sendInput(profileId: String, text: String) {
        val s = synchronized(lock) { sessions[profileId] }
        val process = s?.process
        if (process == null || s.state != ExecutionState.RUNNING) {
            _events.tryEmit("Input works only while a script is running.")
            return
        }
        scope.launch(Dispatchers.IO) {
            val result = process.input(text.replace("\n", " "))
            if (result.ok) system(output(profileId), "Input sent")
            else _events.tryEmit("${s.name}: ${result.message}")
        }
    }

    // ------------------------------------------------------------------- END

    /** Stops the process and its children. After END the script cannot be resumed; PLAY starts a new run. */
    fun end(profileId: String) {
        val s = synchronized(lock) { sessions[profileId] }
        if (s == null) {
            _events.tryEmit("Nothing is running.")
            return
        }
        val accepted = synchronized(lock) {
            if (ExecutionStateMachine.canEnd(s.state)) {
                s.stopRequested = true
                s.state = ExecutionState.STOPPING
                true
            } else false
        }
        if (!accepted) {
            _events.tryEmit("END works only while a script is active.")
            return
        }
        publish(s)
        scope.launch(Dispatchers.IO) {
            val process = s.process ?: return@launch // runSession notices stopRequested
            system(output(profileId), "Stopping…")
            val result = process.terminate()
            if (!result.ok) _events.tryEmit("${s.name}: ${result.message}")
        }
    }

    // -------------------------------------------------------------- internals

    private fun transition(s: Session, to: ExecutionState, onlyFrom: ExecutionState): Boolean =
        synchronized(lock) {
            if (s.state == onlyFrom && ExecutionStateMachine.canTransition(s.state, to)) {
                s.state = to
                true
            } else false
        }

    private suspend fun updateHistory(s: Session, state: ExecutionState, exitCode: Int? = null, ended: Boolean = false) {
        val row = s.history ?: return
        val updated = row.copy(
            status = state.name,
            exitCode = exitCode ?: row.exitCode,
            endedAt = if (ended) clock() else row.endedAt
        )
        s.history = updated
        historyDao.update(updated)
    }

    private suspend fun finish(s: Session, state: ExecutionState, exitCode: Int?, message: String? = null) {
        synchronized(lock) { s.state = state }
        s.exitCode = exitCode
        s.endedAt = clock()
        s.message = message
        s.process = null
        updateHistory(s, state, exitCode, ended = true)
        publish(s)
        updateService()
    }

    private fun system(output: RunOutput, text: String) {
        output.append(LogLine(clock(), LogStream.SYSTEM, text))
    }

    private fun publish(s: Session) {
        val info = RunInfo(
            profileId = s.profileId, profileName = s.name, state = s.state, pid = s.process?.pid,
            historyId = s.history?.id, startedAt = s.startedAt, endedAt = s.endedAt,
            exitCode = s.exitCode, message = s.message
        )
        _runs.update { it + (s.profileId to info) }
    }

    private fun updateService() {
        val count: Int
        synchronized(lock) {
            count = sessions.values.count { it.state.isActive }
            if (count == lastServiceCount) return
            lastServiceCount = count
        }
        serviceController.update(count)
    }

    private companion object {
        const val MAX_STAGED_FILE_BYTES = 512L * 1024 * 1024
        const val MAX_STAGED_TREE_BYTES = 512L * 1024 * 1024
        const val MAX_STAGED_FILES = 2_000
    }
}
