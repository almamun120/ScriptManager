package app.scriptmanager.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val icon: String = "terminal",
    val scriptType: String = "shell",
    val scriptFilename: String = "main.sh",
    /** APP_PRIVATE, APP_EXTERNAL, SAF or ALL_FILES. */
    val workingDirMode: String = "APP_PRIVATE",
    val workingDirPath: String? = null,
    val workingDirUri: String? = null,
    val argsJson: String = "[]",
    val envJson: String = "{}",
    val category: String? = null,
    val enabled: Boolean = true,
    val schemaVersion: Int = 1,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "profile_variables",
    primaryKeys = ["profileId", "name"],
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("profileId")]
)
data class ProfileVariableEntity(
    val profileId: String,
    val name: String,
    val definitionJson: String,
    val orderIndex: Int
)

@Entity(
    tableName = "variable_values",
    primaryKeys = ["profileId", "name"],
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("profileId")]
)
data class VariableValueEntity(
    val profileId: String,
    val name: String,
    val value: String?
)

@Entity(tableName = "binaries")
data class BinaryEntity(
    /** Command name, e.g. "yt-dlp". */
    @PrimaryKey val name: String,
    val status: String = "NOT_INSTALLED",
    val activeVersion: String? = null,
    val latestVersion: String? = null,
    val lastCheckedAt: Long? = null,
    val lastError: String? = null
)

@Entity(
    tableName = "binary_versions",
    foreignKeys = [
        ForeignKey(
            entity = BinaryEntity::class,
            parentColumns = ["name"],
            childColumns = ["binaryName"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("binaryName")]
)
data class BinaryVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val binaryName: String,
    val version: String,
    val abi: String,
    val sha256: String?,
    val installedPath: String,
    val installedAt: Long
)

/** Intentionally has no foreign key: history must survive profile deletion. */
@Entity(tableName = "execution_history", indices = [Index("startedAt")])
data class ExecutionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String,
    val profileName: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val status: String,
    val exitCode: Int? = null,
    val logPath: String? = null
)

@Entity(tableName = "app_settings")
data class AppSettingEntity(
    @PrimaryKey val settingKey: String,
    val settingValue: String
)
