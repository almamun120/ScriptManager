package app.scriptmanager.data.repository

import app.scriptmanager.data.db.ExecutionHistoryEntity
import app.scriptmanager.data.db.HistoryDao
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.HistoryEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class HistoryRepository(private val dao: HistoryDao) {
    val all: Flow<List<HistoryEntry>> = dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun recent(limit: Int): Flow<List<HistoryEntry>> =
        dao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

    val activeCount: Flow<Int> = dao.observeActiveCount()

    private fun ExecutionHistoryEntity.toDomain() = HistoryEntry(
        id = id,
        profileName = profileName,
        startedAt = startedAt,
        endedAt = endedAt,
        status = ExecutionState.fromName(status) ?: ExecutionState.FAILED,
        exitCode = exitCode
    )
}
