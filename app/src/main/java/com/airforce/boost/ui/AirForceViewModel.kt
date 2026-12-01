package com.airforce.boost.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.airforce.boost.engine.AirForceRepository
import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.ExecutionMode
import kotlinx.coroutines.launch

class AirForceViewModel(
    private val repository: AirForceRepository
) : ViewModel() {

    val privilegeState = repository.executor.privilegeState
    val logs = repository.executor.logs
    val config = repository.config
    val boostActive = repository.boostActive
    val radioOffActive = repository.radioOffActive
    val radioStatus = repository.radioStatus
    val telemetry = repository.telemetry
    val sessionHistory = repository.sessionHistory
    val diagnosticReport = repository.diagnosticReport
    val isWatching = repository.isWatching
    val isBusy = repository.isBusy

    init {
        viewModelScope.launch {
            repository.executor.probeRoot()
            repository.refreshTelemetrySnapshot()
            repository.refreshRadioStatus()
        }
    }

    fun refreshPrivileges() {
        repository.executor.refreshPrivilegeState()
        viewModelScope.launch {
            repository.executor.probeRoot()
        }
    }

    fun requestShizukuPermission() {
        repository.executor.requestShizukuPermission()
    }

    fun setExecutionMode(mode: ExecutionMode) {
        repository.executor.setPreferredMode(mode)
    }

    fun activateBoost(launchGame: Boolean) {
        viewModelScope.launch {
            repository.activateBoost(launchGame)
        }
    }

    fun deactivateBoost() {
        viewModelScope.launch {
            repository.deactivateBoost()
        }
    }

    fun activateRadioOff() {
        viewModelScope.launch {
            repository.activateRadioOff()
        }
    }

    fun restoreRadioOff() {
        viewModelScope.launch {
            repository.restoreRadioOff()
        }
    }

    fun refreshRadioStatus() {
        viewModelScope.launch {
            repository.refreshRadioStatus()
        }
    }

    fun refreshTelemetry() {
        viewModelScope.launch {
            repository.refreshTelemetrySnapshot()
        }
    }

    fun toggleDiagnosticWatch() {
        if (isWatching.value) {
            repository.stopDiagnosticWatchAndAnalyze()
        } else {
            repository.startDiagnosticWatch()
        }
    }

    fun resetJankCounter() {
        viewModelScope.launch {
            repository.resetJankCounter()
        }
    }

    fun generateReport() {
        repository.generateReportFromCurrent()
    }

    fun dismissReport() {
        repository.dismissReport()
    }

    fun clearLogs() {
        repository.executor.clearLogs()
    }

    fun updateConfig(transform: (BoostConfig) -> BoostConfig) {
        viewModelScope.launch {
            repository.updateConfig(transform)
        }
    }

    class Factory(private val repository: AirForceRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AirForceViewModel(repository) as T
        }
    }
}
