package app.scriptmanager.data.repository

import app.scriptmanager.data.db.ProfileEntity
import app.scriptmanager.data.db.ProfileVariableEntity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.model.WorkingDirSpec
import org.json.JSONArray
import org.json.JSONObject

internal fun ProfileEntity.workingDirSpec(): WorkingDirSpec = WorkingDirSpec(
    mode = WorkingDirMode.entries.firstOrNull { it.name == workingDirMode } ?: WorkingDirMode.APP_PRIVATE,
    subPath = workingDirPath,
    safUri = workingDirUri
)

internal fun ProfileEntity.toSummary(): ProfileSummary = ProfileSummary(
    id = id,
    name = name,
    description = description,
    enabled = enabled,
    category = category,
    workingDirMode = workingDirSpec().mode,
    createdAt = createdAt,
    updatedAt = updatedAt
)

internal fun ProfileEntity.toDefinition(variables: List<RawVariable>, scriptContent: String): ProfileDefinition =
    ProfileDefinition(
        id = id,
        name = name,
        description = description,
        icon = icon,
        scriptType = scriptType,
        scriptFilename = scriptFilename,
        scriptContent = scriptContent,
        workingDir = workingDirSpec(),
        args = runCatching {
            val array = JSONArray(argsJson)
            List(array.length()) { array.optString(it) }
        }.getOrDefault(emptyList()),
        env = runCatching {
            val obj = JSONObject(envJson)
            val map = linkedMapOf<String, String>()
            obj.keys().forEach { key -> map[key] = obj.optString(key) }
            map as Map<String, String>
        }.getOrDefault(emptyMap()),
        category = category,
        enabled = enabled,
        variables = variables,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

internal fun ProfileDefinition.toEntity(): ProfileEntity = ProfileEntity(
    id = id,
    name = name,
    description = description,
    icon = icon,
    scriptType = scriptType,
    scriptFilename = scriptFilename,
    workingDirMode = workingDir.mode.name,
    workingDirPath = workingDir.subPath,
    workingDirUri = workingDir.safUri,
    argsJson = JSONArray(args).toString(),
    envJson = JSONObject(env).toString(),
    category = category,
    enabled = enabled,
    createdAt = createdAt,
    updatedAt = updatedAt
)

internal fun ProfileDefinition.toVariableEntities(): List<ProfileVariableEntity> =
    variables.mapIndexed { index, variable -> ProfileVariableEntity(id, variable.name, variable.json, index) }
