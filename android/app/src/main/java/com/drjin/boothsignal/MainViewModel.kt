package com.drjin.boothsignal

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AppRepository(application)
    private val database = BoothDatabase.get(application)
    private val store = SettingsStore(application)
    val events: StateFlow<List<BoothEvent>> = database.events().observeAll(BuildConfig.SOURCE_PAGE_ID)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _settings = MutableStateFlow(store.read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            database.events().deleteDevelopmentTestEvents()
            DownloadCoordinator.reconcile(application)
            StoredDownloadRepair.run(application)
        }
    }

    fun onInitialSetupComplete(fromSetupFlow: Boolean = false) {
        if (fromSetupFlow) {
            store.setAutoDownload(true)
            _settings.update { it.copy(autoDownload = true) }
        }
        RefreshWorker.schedule(getApplication(), store.read())
        refresh()
    }

    fun refresh() {
        if (_refreshing.value) return
        val hadExistingEvents = events.value.isNotEmpty()
        viewModelScope.launch {
            _refreshing.value = true; _error.value = null
            var lastFailure: Throwable? = null
            for (attempt in 0 until 3) {
                val incoming = runCatching { repository.refresh(notify = false) }
                    .onFailure { lastFailure = it }
                    .getOrNull()
                if (incoming != null) lastFailure = null
                val shouldRetry = attempt < 2 && !hadExistingEvents && (incoming == null || incoming == 0)
                if (!shouldRetry) break
                delay(if (attempt == 0) 1_500L else 3_000L)
            }
            _settings.value = store.read()
            lastFailure?.let { _error.value = it.message ?: "Refresh failed" }
            _refreshing.value = false
        }
    }

    fun setNotifications(value: Boolean) { store.setNotifications(value); _settings.update { it.copy(notifications = value) } }
    fun setPeriodic(value: Boolean) { store.setPeriodic(value); _settings.update { it.copy(periodicRefresh = value) }; RefreshWorker.schedule(getApplication(), _settings.value) }
    fun setWifiOnly(value: Boolean) { store.setWifiOnly(value); _settings.update { it.copy(wifiOnly = value) }; RefreshWorker.schedule(getApplication(), _settings.value) }
    fun setAllowedIds(raw: String) {
        val ids = raw.split(',', '\n', ' ', '\t').map(String::trim).filter { it.matches(Regex("[0-9]+")) }.toSet()
        store.setAllowedBoothIds(ids); _settings.update { it.copy(allowedBoothIds = ids) }
    }
    fun setAutoDownload(value: Boolean) {
        store.setAutoDownload(value); _settings.update { it.copy(autoDownload = value) }
        viewModelScope.launch {
            if (value) {
                events.value.filter { it.state() in setOf(LocalState.PENDING, LocalState.RETRY_WAIT) }
                    .forEach { DownloadCoordinator.scheduleIfNeeded(getApplication(), it) }
            } else DownloadCoordinator.cancelQueued(getApplication())
        }
    }
    fun setDownloadWifiOnly(value: Boolean) {
        store.setDownloadWifiOnly(value); _settings.update { it.copy(downloadWifiOnly = value) }
        viewModelScope.launch { DownloadCoordinator.reapplyQueuedConstraints(getApplication()) }
    }
    fun setChargingOnly(value: Boolean) {
        store.setChargingOnly(value); _settings.update { it.copy(chargingOnly = value) }
        viewModelScope.launch { DownloadCoordinator.reapplyQueuedConstraints(getApplication()) }
    }
    fun setSaveLocation(value: String?) { store.setSaveLocation(value); _settings.update { it.copy(saveLocation = value) } }
    fun startDownload(event: BoothEvent) = DownloadCoordinator.schedule(getApplication(), event, force = true)
    fun retryDownload(event: BoothEvent) = DownloadCoordinator.retry(getApplication(), event)
    fun stopDownload(event: BoothEvent) = DownloadCoordinator.stop(getApplication(), event)
    fun skip(event: BoothEvent) = viewModelScope.launch { database.events().setState(event.eventId, LocalState.SKIPPED.name) }
    suspend fun find(id: String): BoothEvent? = database.events().find(id)
    suspend fun markOpened(id: String) = database.events().setState(id, LocalState.OPENED.name)

    fun openExternal(event: BoothEvent, activity: MainActivity) {
        if (!BoothUrlValidator.isAllowed(event.productUrl)) return
        viewModelScope.launch { markOpened(event.eventId) }
        activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(event.productUrl)))
    }
}
