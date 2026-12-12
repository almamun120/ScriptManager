package app.scriptmanager.domain.model

enum class ExecutionState {
    IDLE, STARTING, RUNNING, PAUSED, STOPPING, COMPLETED, FAILED, STOPPED;

    val isActive: Boolean
        get() = this == STARTING || this == RUNNING || this == PAUSED || this == STOPPING

    companion object {
        fun fromName(name: String): ExecutionState? = entries.firstOrNull { it.name == name }
    }
}
