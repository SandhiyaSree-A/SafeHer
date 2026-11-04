package com.safeher.app.ui.admin

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.safeher.app.data.model.SosAlert
import com.safeher.app.data.model.SosHotspot
import com.safeher.app.data.repository.AdminAlertFilter
import com.safeher.app.data.repository.AdminAlertsState
import com.safeher.app.data.repository.AdminRepository
import com.safeher.app.data.repository.AlertActionResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AdminViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AdminRepository()

    private val _alertsState = MutableStateFlow<AdminAlertsState>(AdminAlertsState.Loading)
    val alertsState: StateFlow<AdminAlertsState> = _alertsState.asStateFlow()

    private val _lastKnownAlerts = MutableStateFlow<List<SosAlert>>(emptyList())
    val activeAlerts: StateFlow<List<SosAlert>> = _lastKnownAlerts.asStateFlow()

    private val _currentFilter = MutableStateFlow(AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED)
    val currentFilter: StateFlow<AdminAlertFilter> = _currentFilter.asStateFlow()

    private val _newAlertEvent = MutableSharedFlow<SosAlert>(extraBufferCapacity = 10)
    val newAlertEvent: SharedFlow<SosAlert> = _newAlertEvent.asSharedFlow()

    private val _actionResultEvent = MutableSharedFlow<AlertActionResult>(extraBufferCapacity = 10)
    val actionResultEvent: SharedFlow<AlertActionResult> = _actionResultEvent.asSharedFlow()

    private val _hotspots = MutableStateFlow<List<SosHotspot>>(emptyList())
    val hotspots: StateFlow<List<SosHotspot>> = _hotspots.asStateFlow()

    private val _isActionInProgress = MutableStateFlow(false)
    val isActionInProgress: StateFlow<Boolean> = _isActionInProgress.asStateFlow()

    private var observationJob: Job? = null
    private var hotspotsJob: Job? = null
    private val seenAlertIds = mutableSetOf<String>()

    init {
        startObservingAlerts()
        startObservingHotspots()
    }

    fun setFilter(filter: AdminAlertFilter) {
        if (_currentFilter.value != filter) {
            _currentFilter.value = filter
            startObservingAlerts()
        }
    }

    fun retry() {
        startObservingAlerts()
    }

    private fun startObservingAlerts() {
        observationJob?.cancel()
        observationJob = viewModelScope.launch {
            _alertsState.value = AdminAlertsState.Loading
            repository.getActiveSosAlertsFlow(
                filter = _currentFilter.value,
                onNewActiveAlert = { alert ->
                    if (!seenAlertIds.contains(alert.alertId)) {
                        seenAlertIds.add(alert.alertId)
                        _newAlertEvent.tryEmit(alert)
                    }
                }
            ).collect { state ->
                if (state is AdminAlertsState.Data) {
                    _lastKnownAlerts.value = state.alerts
                    state.alerts.forEach { seenAlertIds.add(it.alertId) }
                }
                _alertsState.value = state
            }
        }
    }

    private fun startObservingHotspots() {
        hotspotsJob?.cancel()
        hotspotsJob = viewModelScope.launch {
            repository.getHotspotsFlow().collect { list ->
                _hotspots.value = list
            }
        }
    }

    fun acknowledgeAlertTransactional(alertId: String, adminUid: String, adminName: String) {
        _isActionInProgress.value = true
        repository.acknowledgeAlertTransactional(alertId, adminUid, adminName) { result ->
            _isActionInProgress.value = false
            _actionResultEvent.tryEmit(result)
        }
    }

    fun resolveAlertTransactional(
        alertId: String,
        adminUid: String,
        resolution: String = SosAlert.RESOLUTION_RESOLVED,
        resolutionNote: String? = null
    ) {
        _isActionInProgress.value = true
        repository.resolveAlertTransactional(alertId, adminUid, resolution, resolutionNote) { result ->
            _isActionInProgress.value = false
            _actionResultEvent.tryEmit(result)
        }
    }

    fun acknowledgeAlert(alertId: String, adminUid: String) {
        acknowledgeAlertTransactional(alertId, adminUid, "Admin")
    }

    fun resolveAlert(alertId: String, resolution: String? = null) {
        resolveAlertTransactional(alertId, "admin", resolution ?: SosAlert.RESOLUTION_RESOLVED, null)
    }

    fun toggleHotspotFalseAlarm(cellId: String, isFalseAlarm: Boolean) {
        repository.setHotspotFalseAlarm(cellId, isFalseAlarm)
    }

    fun cleanup() {
        observationJob?.cancel()
        observationJob = null
        hotspotsJob?.cancel()
        hotspotsJob = null
        _alertsState.value = AdminAlertsState.Loading
    }

    override fun onCleared() {
        super.onCleared()
        cleanup()
    }
}
