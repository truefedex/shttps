package com.phlox.simpleserver.screens.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phlox.simpleserver.SHTTPSApp
import com.phlox.simpleserver.ServerLimit
import com.phlox.simpleserver.utils.ServerLogsCollector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LogsState(
    val logs: List<ServerLogsCollector.LogEntry> = emptyList(),
    val filteredLogs: List<ServerLogsCollector.LogEntry> = emptyList(),
    val filter: String = "",
    val selectedEntry: ServerLogsCollector.LogEntry? = null,
    val isPaused: Boolean = false,
    val isSwitchedOff: Boolean = false,
)

class LogsViewModel : ViewModel(), ServerLogsCollector.Listener {
    private val _uiState = MutableStateFlow(LogsState())
    val uiState: StateFlow<LogsState> = _uiState.asStateFlow()

    @Volatile
    private var collector: ServerLogsCollector? = null
    private val changes = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch(Dispatchers.Default) {
            for (change in changes) {
                showCurrentLogs()
                //under load once per interval, instead of filtering the whole log for every request
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    fun initialize(shttpsApp: SHTTPSApp) {
        attach(shttpsApp.logsCollector, shttpsApp.config.getLimit(ServerLimit.LOG_ENTRIES) == 0)
    }

    internal fun attach(collector: ServerLogsCollector, switchedOff: Boolean) {
        this.collector = collector
        _uiState.update { it.copy(isSwitchedOff = switchedOff) }
        showCurrentLogs()
        collector.listener = this
    }

    /**
     * Always what the collector has rather than a list kept beside it, which would grow for as
     * long as this screen is open. The selected entry stays even when the log has dropped it.
     */
    private fun showCurrentLogs() {
        val collector = this.collector ?: return
        _uiState.update {
            if (it.isPaused) {
                it
            } else {
                //read in here: an update that lost to clearLogs() is repeated and must not bring back
                //what it had read before
                val logs = collector.snapshot()
                it.copy(logs = logs, filteredLogs = filterLogs(logs, it.filter))
            }
        }
    }

    fun selectEntry(entry: ServerLogsCollector.LogEntry?) {
        _uiState.update { it.copy(selectedEntry = entry) }
    }

    fun setFilter(filter: String) {
        _uiState.update {
            val filteredLogs = filterLogs(it.logs, filter)
            it.copy(
                filter = filter,
                filteredLogs = filteredLogs,
                selectedEntry = it.selectedEntry?.takeIf { selected -> filteredLogs.contains(selected) },
            )
        }
    }

    private fun filterLogs(logs: List<ServerLogsCollector.LogEntry>, filter: String): List<ServerLogsCollector.LogEntry> {
        if (filter.isEmpty()) {
            return logs
        }

        val lowerFilter = filter.lowercase()
        return logs.filter { logEntry ->
            val method = logEntry.method?.lowercase().orEmpty()
            val path = logEntry.path?.lowercase().orEmpty()
            val host = logEntry.hostAddress?.lowercase().orEmpty()
            val phraseMatch = logEntry.responsePhrase?.lowercase()?.contains(lowerFilter) == true
            val codeMatch = logEntry.responseCode.toString().contains(lowerFilter)
            method.contains(lowerFilter) ||
                path.contains(lowerFilter) ||
                host.contains(lowerFilter) ||
                phraseMatch ||
                codeMatch
        }
    }

    override fun onLogEntry(entry: ServerLogsCollector.LogEntry, replaced: ServerLogsCollector.LogEntry?) {
        if (replaced != null) {
            _uiState.update { if (it.selectedEntry === replaced) it.copy(selectedEntry = entry) else it }
        }
        changes.trySend(Unit)
    }

    fun togglePause() {
        _uiState.update { it.copy(isPaused = !it.isPaused) }
        showCurrentLogs()
    }

    fun clearLogs() {
        val collector = this.collector ?: return
        collector.clear()
        _uiState.update { it.copy(logs = emptyList(), filteredLogs = emptyList(), selectedEntry = null) }
    }

    override fun onCleared() {
        super.onCleared()
        collector?.listener = null
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 100L
    }
}
