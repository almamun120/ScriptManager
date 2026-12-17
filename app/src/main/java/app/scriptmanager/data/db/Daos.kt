package app.scriptmanager.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings")
    fun observeAll(): Flow<List<AppSettingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AppSettingEntity)

    @Query("DELETE FROM app_settings WHERE settingKey = :key")
    suspend fun delete(key: String)
}

@Dao
abstract class ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY updatedAt DESC")
    abstract fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE id = :id")
    abstract suspend fun getById(id: String): ProfileEntity?

    @Query("SELECT COUNT(*) FROM profiles WHERE id = :id")
    abstract suspend fun countById(id: String): Int

    @Query("SELECT * FROM profile_variables WHERE profileId = :id ORDER BY orderIndex")
    abstract suspend fun getVariables(id: String): List<ProfileVariableEntity>

    @Query("DELETE FROM profiles WHERE id = :id")
    abstract suspend fun deleteById(id: String)

    @Query("UPDATE profiles SET enabled = :enabled, updatedAt = :now WHERE id = :id")
    abstract suspend fun setEnabled(id: String, enabled: Boolean, now: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIgnore(entity: ProfileEntity): Long

    @Update
    abstract suspend fun update(entity: ProfileEntity)

    @Query("DELETE FROM profile_variables WHERE profileId = :id")
    abstract suspend fun deleteVariables(id: String)

    @Insert
    abstract suspend fun insertVariables(variables: List<ProfileVariableEntity>)

    @Query("SELECT * FROM variable_values WHERE profileId = :id")
    abstract suspend fun getValues(id: String): List<VariableValueEntity>

    @Query("DELETE FROM variable_values WHERE profileId = :id")
    abstract suspend fun deleteValues(id: String)

    @Insert
    abstract suspend fun insertValues(values: List<VariableValueEntity>)

    @Transaction
    open suspend fun replaceValues(id: String, values: List<VariableValueEntity>) {
        deleteValues(id)
        if (values.isNotEmpty()) insertValues(values)
    }

    /**
     * Inserts or updates the profile and replaces its variable definitions atomically.
     * A plain REPLACE insert is avoided on purpose: it would delete the row first and
     * cascade-delete the stored variable values.
     */
    @Transaction
    open suspend fun save(entity: ProfileEntity, variables: List<ProfileVariableEntity>) {
        if (insertIgnore(entity) == -1L) update(entity)
        deleteVariables(entity.id)
        if (variables.isNotEmpty()) insertVariables(variables)
    }
}

@Dao
abstract class BinaryDao {
    @Query("SELECT * FROM binaries")
    abstract fun observeAll(): Flow<List<BinaryEntity>>

    @Query("SELECT * FROM binary_versions")
    abstract fun observeVersions(): Flow<List<BinaryVersionEntity>>

    @Query("SELECT * FROM binaries WHERE name = :name")
    abstract suspend fun get(name: String): BinaryEntity?

    @Query("SELECT * FROM binaries")
    abstract suspend fun getAll(): List<BinaryEntity>

    @Query("SELECT * FROM binary_versions")
    abstract suspend fun getAllVersions(): List<BinaryVersionEntity>

    @Query("SELECT * FROM binary_versions WHERE binaryName = :name")
    abstract suspend fun getVersions(name: String): List<BinaryVersionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIfAbsent(entity: BinaryEntity): Long

    @Update
    abstract suspend fun update(entity: BinaryEntity)

    @Query("UPDATE binaries SET latestVersion = :latest, lastCheckedAt = :checkedAt WHERE name = :name")
    abstract suspend fun updateLatest(name: String, latest: String?, checkedAt: Long)

    @Query("UPDATE binaries SET status = :status, lastError = :error WHERE name = :name")
    abstract suspend fun updateStatus(name: String, status: String, error: String?)

    @Query("UPDATE binaries SET lastError = :error WHERE name = :name")
    abstract suspend fun updateError(name: String, error: String?)

    @Query("DELETE FROM binary_versions WHERE binaryName = :name")
    abstract suspend fun deleteVersions(name: String)

    @Insert
    abstract suspend fun insertVersion(version: BinaryVersionEntity)

    /**
     * Saves the binary row and replaces its installed-version row in one transaction.
     * REPLACE is avoided because it would cascade-delete child rows.
     */
    @Transaction
    open suspend fun saveInstall(entity: BinaryEntity, version: BinaryVersionEntity?) {
        if (insertIfAbsent(entity) == -1L) update(entity)
        deleteVersions(entity.name)
        if (version != null) insertVersion(version)
    }
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM execution_history ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<ExecutionHistoryEntity>>

    @Query("SELECT * FROM execution_history ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ExecutionHistoryEntity>>

    @Query("SELECT COUNT(*) FROM execution_history WHERE status IN ('STARTING','RUNNING','PAUSED','STOPPING')")
    fun observeActiveCount(): Flow<Int>

    @Query(
        "SELECT COUNT(*) FROM execution_history " +
            "WHERE profileId = :profileId AND status IN ('STARTING','RUNNING','PAUSED','STOPPING')"
    )
    suspend fun activeCountFor(profileId: String): Int

    @Query("SELECT * FROM execution_history WHERE status IN ('STARTING','RUNNING','PAUSED','STOPPING')")
    suspend fun getActive(): List<ExecutionHistoryEntity>

    @Query("SELECT * FROM execution_history WHERE id = :id")
    suspend fun getById(id: Long): ExecutionHistoryEntity?

    @Query("SELECT * FROM execution_history WHERE status NOT IN ('STARTING','RUNNING','PAUSED','STOPPING')")
    suspend fun getFinished(): List<ExecutionHistoryEntity>

    @Query("DELETE FROM execution_history WHERE id = :id AND status NOT IN ('STARTING','RUNNING','PAUSED','STOPPING')")
    suspend fun deleteFinishedById(id: Long): Int

    @Query("DELETE FROM execution_history WHERE status NOT IN ('STARTING','RUNNING','PAUSED','STOPPING')")
    suspend fun deleteFinished(): Int

    @Insert
    suspend fun insert(entity: ExecutionHistoryEntity): Long

    @Update
    suspend fun update(entity: ExecutionHistoryEntity)
}
