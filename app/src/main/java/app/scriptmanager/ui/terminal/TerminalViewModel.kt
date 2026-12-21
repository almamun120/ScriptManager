package app.scriptmanager.ui.terminal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.data.execution.LogExporter
import app.scriptmanager.data.execution.LogReader
import app.scriptmanager.data.execution.RunInfo
import app.scriptmanager.data.execution.RunOutput
import app.scriptmanager.data.execution.ScriptEngine
import app.scriptmanager.data.repository.HistoryRepository
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.TerminalFilter
import app.scriptmanager.domain.execution.TerminalText
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.HistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream

/** A terminal session: the current/last run of a profile, or a finished run read from its log file. */
sealed interface SessionKey {
    data class Live(val profileId: String) : SessionKey
    data class Saved(val historyId: Long) : SessionKey
}

data class SessionTab(val key: SessionKey, val title: String, val state: ExecutionState)

data class SessionHeader(
    val title: String,
    val state: ExecutionState,
    val exitCode: Int?,
    val startedAt: Long?,
    val endedAt: Long?
)

data class TerminalUiState(
    val sessions: List<SessionTab> = emptyList(),
    val previous: List<HistoryEntry> = emptyList(),
    val selected: SessionKey? = null,
    val header: SessionHeader? = null,
    val lines: List<LogLine> = emptyList(),
    val filter: TerminalFilter = TerminalFilter(),
    val showTimestamps: Boolean = true,
    val autoScroll: Boolean = true,
    val notice: String? = null,
    val loading: Boolean = false
)

data class CopyText(val text: String, val truncated: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModel(
    private val engine: ScriptEngine,
    private val history: HistoryRepository,
    private val reader: LogReader,
    settings: SettingsRepository
) : ViewModel() {

    private data class Controls(val filter: TerminalFilter, val autoScroll: Boolean, val timestamps: Boolean)
    private data class Source(val lines: List<LogLine> = emptyList(), val notice: String? = null, val loading: Boolean = false)

    private val selected = MutableStateFlow<SessionKey?>(null)
    private val filter = MutableStateFlow(TerminalFilter())
    private val autoScroll = MutableStateFlow(true)

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val liveRuns: Flow<List<RunInfo>> = engine.runs.map { runs ->
        runs.values.sortedWith(
            compareByDescending<RunInfo> { it.state.isActive }.thenByDescending { it.startedAt ?: 0L }
        )
    }

    /** The session the user picked, otherwise the most relevant live one (active first, then the newest). */
    private val effectiveKey: Flow<SessionKey?> = combine(selected, liveRuns) { picked, runs ->
        picked ?: runs.firstOrNull()?.let { SessionKey.Live(it.profileId) }
    }.distinctUntilChanged()

    private val source: Flow<Source> = effectiveKey.flatMapLatest { key ->
        when (key) {
            null -> flowOf(Source())
            is SessionKey.Live -> engine.output(key.profileId).lines.map { lines ->
                Source(
                    lines,
                    if (lines.size >= RunOutput.MAX_SCREEN_LINES) {
                        "Showing the newest ${RunOutput.MAX_SCREEN_LINES} lines. Export gives the complete log."
                    } else null
                )
            }
            is SessionKey.Saved -> flow {
                emit(Source(loading = true))
                val file = history.logFile(key.historyId)
                if (file == null || !file.isFile) {
                    emit(Source(notice = "The log file of this run no longer exists."))
                } else {
                    try {
                        val result = reader.readTail(file, SAVED_MAX_LINES)
                        emit(
                            Source(
                                result.lines,
                                if (result.truncated) "Showing the newest ${result.lines.size} of ${result.totalLines} lines. Export gives the complete log." else null
                            )
                        )
                    } catch (e: IOException) {
                        emit(Source(notice = "Could not read the log: ${e.message}"))
                    }
                }
            }.flowOn(Dispatchers.IO)
        }
    }

    private val controls: Flow<Controls> = combine(
        filter,
        autoScroll,
        settings.settings.map { it.logTimestamps }.distinctUntilChanged()
    ) { f, auto, timestamps -> Controls(f, auto, timestamps) }

    val state: StateFlow<TerminalUiState> = combine(
        liveRuns, history.recent(PREVIOUS_LIMIT), effectiveKey, source, controls
    ) { runs, recent, key, src, ctl ->
        val tabs = runs.map { SessionTab(SessionKey.Live(it.profileId), it.profileName, it.state) }
        val liveHistoryIds = runs.mapNotNull { it.historyId }.toSet()
        val previous = recent.filter { !it.status.isActive && it.logPath != null && it.id !in liveHistoryIds }
        val header = when (key) {
            null -> null
            is SessionKey.Live -> runs.firstOrNull { it.profileId == key.profileId }?.let {
                SessionHeader(it.profileName, it.state, it.exitCode, it.startedAt, it.endedAt)
            }
            is SessionKey.Saved -> recent.firstOrNull { it.id == key.historyId }?.let {
                SessionHeader(it.profileName, it.status, it.exitCode, it.startedAt, it.endedAt)
            }
        }
        TerminalUiState(
            sessions = tabs,
            previous = previous,
            selected = key,
            header = header,
            lines = ctl.filter.apply(src.lines),
            filter = ctl.filter,
            showTimestamps = ctl.timestamps,
            autoScroll = ctl.autoScroll,
            notice = src.notice,
            loading = src.loading
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TerminalUiState())

    fun sendInput(text: String) {
        val key = selected.value as? SessionKey.Live
            ?: engine.runs.value.values.firstOrNull { it.state.isActive }?.let { SessionKey.Live(it.profileId) }
        if (key != null) engine.sendInput(key.profileId, text)
    }

    fun select(key: SessionKey) {
        selected.value = key
        autoScroll.value = true
    }

    fun openSaved(historyId: Long) = select(SessionKey.Saved(historyId))

    fun setQuery(query: String) = filter.update { it.copy(query = query) }
    fun setShowStdout(value: Boolean) = filter.update { it.copy(showStdout = value) }
    fun setShowStderr(value: Boolean) = filter.update { it.copy(showStderr = value) }
    fun setShowSystem(value: Boolean) = filter.update { it.copy(showSystem = value) }
    fun setErrorsOnly(value: Boolean) = filter.update { it.copy(errorsOnly = value) }
    fun setAutoScroll(value: Boolean) { autoScroll.value = value }

    /** Clears the screen of a live session. The log file keeps everything; saved logs are deleted in History. */
    fun clear() {
        when (val key = state.value.selected) {
            is SessionKey.Live -> engine.output(key.profileId).clearScreen()
            is SessionKey.Saved -> _events.tryEmit("Saved logs are deleted from the History screen.")
            null -> Unit
        }
    }

    /** The visible (filtered) lines as text. Over [MAX_COPY_CHARS] only the newest lines are kept. */
    fun copyText(): CopyText {
        val s = state.value
        val parts = ArrayList<String>()
        var size = 0
        var truncated = false
        for (line in s.lines.asReversed()) {
            val text = TerminalText.plain(line, if (s.showTimestamps) TimeFormat.clock(line.timestamp) else null)
            if (size + text.length + 1 > MAX_COPY_CHARS) {
                truncated = true
                break
            }
            parts += text
            size += text.length + 1
        }
        parts.reverse()
        return CopyText(parts.joinToString("\n"), truncated)
    }

    /**
     * Writes the complete log file (not just the screen buffer), with the current filter applied.
     * [open] is called on a background thread and returns the destination stream.
     */
    fun export(open: () -> OutputStream?) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = state.value
            val key = s.selected
            if (key == null) {
                _events.emit("Nothing to export.")
                return@launch
            }
            val file = when (key) {
                is SessionKey.Live -> {
                    engine.output(key.profileId).publish()
                    engine.runs.value[key.profileId]?.historyId?.let { history.logFile(it) }
                }
                is SessionKey.Saved -> history.logFile(key.historyId)
            }
            if (file == null || !file.isFile) {
                _events.emit("There is no log file for this session.")
                return@launch
            }
            try {
                val out = open()
                if (out == null) {
                    _events.emit("Could not open the destination file.")
                    return@launch
                }
                val count = out.use { LogExporter.export(file, it, s.filter, s.showTimestamps) }
                _events.emit("Exported $count line(s).")
            } catch (e: Exception) {
                _events.emit("Export failed: ${e.message}")
            }
        }
    }

    private companion object {
        const val SAVED_MAX_LINES = 20_000
        const val PREVIOUS_LIMIT = 50
        const val MAX_COPY_CHARS = 300_000
    }
}
