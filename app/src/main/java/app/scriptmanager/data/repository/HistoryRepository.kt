package app.scriptmanager.data.repository

import app.scriptmanager.data.db.ExecutionHistoryEntity
import app.scriptmanager.data.db.HistoryDao
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.HistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

class HistoryRepository(private val dao: HistoryDao) {
    val all: Flow<List<HistoryEntry>> = dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun recent(limit: Int): Flow<List<HistoryEntry>> =
        dao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

    val activeCount: Flow<Int> = dao.observeActiveCount()

    /** The log file of a run, or null when the run is unknown or never created a log. */
    suspend fun logFile(historyId: Long): File? = withContext(Dispatchers.IO) {
        dao.getById(historyId)?.logPath?.let(::File)
    }

    /** Deletes a finished run and its log file. Active runs are never deleted. Returns true if a row was removed. */
    suspend fun delete(historyId: Long): Boolean = withContext(Dispatchers.IO) {
        val row = dao.getById(historyId) ?: return@withContext false
        if (ExecutionState.fromName(row.status)?.isActive == true) return@withContext false
        val removed = dao.deleteFinishedById(historyId) > 0
        if (removed) row.logPath?.let { File(it).delete() }
        removed
    }

    /** Deletes every finished run and its log file. Returns how many runs were removed. */
    suspend fun clearFinished(): Int = withContext(Dispatchers.IO) {
        val rows = dao.getFinished()
        val removed = dao.deleteFinished()
        rows.forEach { row -> row.logPath?.let { File(it).delete() } }
        removed
    }

    private fun ExecutionHistoryEntity.toDomain() = HistoryEntry(
        id = id,
        profileName = profileName,
        startedAt = startedAt,
        endedAt = endedAt,
        status = ExecutionState.fromName(status) ?: ExecutionState.FAILED,
        exitCode = exitCode,
        profileId = profileId,
        logPath = logPath
    )
}
