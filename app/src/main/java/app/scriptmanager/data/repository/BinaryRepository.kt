package app.scriptmanager.data.repository

import app.scriptmanager.data.db.BinaryDao
import app.scriptmanager.domain.binaries.VersionComparator
import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.BinaryStatus
import app.scriptmanager.domain.model.BinarySummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class BinaryRepository(private val dao: BinaryDao) {

    /** Always returns all known binaries; a missing database row means NOT_INSTALLED. */
    val binaries: Flow<List<BinarySummary>> = combine(dao.observeAll(), dao.observeVersions()) { rows, versions ->
        BinaryId.entries.map { id ->
            val row = rows.firstOrNull { it.name == id.commandName }
            val installedPackageVersion = versions.firstOrNull { it.binaryName == id.commandName }?.version
            val status = when {
                !id.supportedInitially -> BinaryStatus.UNSUPPORTED
                row == null -> BinaryStatus.NOT_INSTALLED
                else -> BinaryStatus.fromName(row.status) ?: BinaryStatus.FAILED
            }
            val latest = row?.latestVersion
            BinarySummary(
                id = id,
                status = status,
                version = row?.activeVersion,
                latestVersion = latest,
                installedPackageVersion = installedPackageVersion,
                updateAvailable = status == BinaryStatus.INSTALLED && latest != null &&
                    installedPackageVersion != null && VersionComparator.compare(latest, installedPackageVersion) > 0,
                lastError = row?.lastError,
                lastCheckedAt = row?.lastCheckedAt
            )
        }
    }
}
