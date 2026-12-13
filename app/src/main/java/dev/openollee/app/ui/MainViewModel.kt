package dev.openollee.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.openollee.app.OpenOlleeApp
import dev.openollee.app.ble.DiscoveredWatch
import dev.openollee.app.ble.ProtocolLogEntry
import dev.openollee.app.ble.WatchLiveState
import dev.openollee.app.data.ActivitySampleEntity
import dev.openollee.app.data.LocalNoteEntity
import dev.openollee.app.data.TimerPresetEntity
import dev.openollee.app.data.UserPreferences
import dev.openollee.app.integrations.ChimeMelodyPlayer
import dev.openollee.app.integrations.DataExporter
import dev.openollee.app.integrations.HealthConnectAvailability
import dev.openollee.app.integrations.NativeLocationHelper
import dev.openollee.app.integrations.OpenMeteoClient
import dev.openollee.app.integrations.WeatherSnapshot
import dev.openollee.app.protocol.AlarmCodec
import dev.openollee.app.protocol.RemoteWatchAction
import dev.openollee.app.protocol.TimerStartMode
import dev.openollee.app.protocol.WatchAlarmState
import dev.openollee.app.protocol.WatchConfigState
import dev.openollee.app.protocol.WatchFacesTable
import dev.openollee.app.protocol.WatchTimersState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as OpenOlleeApp
    val ble = app.bleManager
    val prefs = app.preferences
    val healthConnect = app.healthConnect
    private val db = app.database
    private val chimePlayer = ChimeMelodyPlayer()

    val watchState: StateFlow<WatchLiveState> = ble.watchState
    val discoveredWatches: StateFlow<List<DiscoveredWatch>> = ble.discoveredWatches
    val protocolLogs: StateFlow<List<ProtocolLogEntry>> = ble.protocolLogs
    val userPrefs: StateFlow<UserPreferences> = prefs.state

    val activitySamples: StateFlow<List<ActivitySampleEntity>> =
        db.activityDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val timerPresets: StateFlow<List<TimerPresetEntity>> =
        db.timerPresetDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val localNotes: StateFlow<List<LocalNoteEntity>> =
        db.localNoteDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _weather = MutableStateFlow<WeatherSnapshot?>(null)
    val weather: StateFlow<WeatherSnapshot?> = _weather.asStateFlow()

    private val _weatherLoading = MutableStateFlow(false)
    val weatherLoading: StateFlow<Boolean> = _weatherLoading.asStateFlow()

    private val _hcGranted = MutableStateFlow(false)
    val hcGranted: StateFlow<Boolean> = _hcGranted.asStateFlow()

    private val _hcAvailability = MutableStateFlow(HealthConnectAvailability.UNAVAILABLE)
    val hcAvailability: StateFlow<HealthConnectAvailability> = _hcAvailability.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    init {
        refreshHealthConnectStatus()
    }

    fun emitMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    fun refreshHealthConnectStatus() {
        viewModelScope.launch {
            val availability = withContext(Dispatchers.IO) { healthConnect.checkAvailability() }
            _hcAvailability.value = availability
            _hcGranted.value = if (availability == HealthConnectAvailability.AVAILABLE) {
                withContext(Dispatchers.IO) { healthConnect.hasPermissions() }
            } else {
                false
            }
        }
    }

    fun syncToHealthConnect() {
        viewModelScope.launch {
            val result = healthConnect.syncPendingSteps(db.activityDao())
            if (result.error != null) {
                emitMessage(result.error)
            } else if (result.pushedRecords == 0) {
                emitMessage("All step records are already synced to Health Connect")
            } else {
                emitMessage("Synced ${result.totalStepsPushed} steps (${result.pushedRecords} records) to Health Connect")
            }
            refreshHealthConnectStatus()
        }
    }

    fun fetchWeather(pushToNameTag: Boolean = false) {
        val currentPrefs = prefs.current
        if (!currentPrefs.openMeteoEnabled) {
            emitMessage("Open-Meteo is disabled. Enable it in Settings → Privacy to fetch weather.")
            return
        }
        viewModelScope.launch {
            _weatherLoading.value = true
            val coords = NativeLocationHelper.resolve(app, currentPrefs)
            val result = OpenMeteoClient.fetchForecast(coords.latitude, coords.longitude, enabled = true)
            _weatherLoading.value = false
            result.onSuccess { snapshot ->
                _weather.value = snapshot
                if (pushToNameTag && ble.isConnected()) {
                    val tag = snapshot.formatNameTag(currentPrefs.useMetricUnits)
                    ble.writeNameTag(tag)
                    emitMessage("Pushed \"$tag\" to watch Name Tag")
                } else {
                    emitMessage("Updated 5-day forecast (${coords.source})")
                }
            }.onFailure { err ->
                emitMessage("Weather fetch failed: ${err.message}")
            }
        }
    }

    fun saveTimerPreset(name: String, state: WatchTimersState, labels: List<String>) {
        viewModelScope.launch {
            val entity = TimerPresetEntity(
                name = name.ifBlank { "Custom Preset" },
                quickTimerSeconds = state.quickTimerSeconds,
                slotDurationsCsv = state.slotDurationsSeconds.joinToString(","),
                slotLabelsPipe = labels.joinToString("|"),
            )
            db.timerPresetDao().upsert(entity)
            emitMessage("Saved timer preset \"${entity.name}\"")
        }
    }

    fun deleteTimerPreset(id: Long) {
        viewModelScope.launch { db.timerPresetDao().deleteById(id) }
    }

    fun addLocalNote(title: String, content: String, category: String) {
        viewModelScope.launch {
            if (title.isBlank() && content.isBlank()) return@launch
            db.localNoteDao().upsert(
                LocalNoteEntity(
                    title = title.ifBlank { "Note" },
                    content = content,
                    category = category,
                ),
            )
            emitMessage("Saved local $category entry")
        }
    }

    fun deleteLocalNote(id: Long) {
        viewModelScope.launch { db.localNoteDao().deleteById(id) }
    }

    fun exportActivityCsv() {
        viewModelScope.launch {
            val all = db.activityDao().getAll()
            if (all.isEmpty()) {
                emitMessage("No activity samples to export yet")
                return@launch
            }
            val intent = DataExporter.exportActivityCsv(app, all)
            app.startActivity(intent)
        }
    }

    fun exportProtocolLogs() {
        val logs = protocolLogs.value
        if (logs.isEmpty()) {
            emitMessage("Protocol log is empty")
            return
        }
        val intent = DataExporter.exportProtocolLogs(app, logs)
        app.startActivity(intent)
    }

    // Convenience pass-throughs for UI
    fun connectWatch(watch: DiscoveredWatch) = ble.connect(watch.address, watch.name)
    fun pushAlarm(state: WatchAlarmState) {
        ble.writeAlarm(state)
        emitMessage("Alarm written to watch")
    }

    fun previewChime(state: WatchAlarmState) {
        if (state.chimeId == AlarmCodec.EVANGELION_CHIME_ID) {
            chimePlayer.playEvangelionIntro()
            emitMessage("Playing Cruel Angel's Thesis on phone (watch buzzer uses built-in Chime #1)")
        } else {
            chimePlayer.stop()
            ble.previewAlarmChime(state)
            emitMessage("Playing chime preview on watch")
        }
    }

    override fun onCleared() {
        chimePlayer.release()
        super.onCleared()
    }

    fun pushTimers(state: WatchTimersState, mode: TimerStartMode) {
        ble.writeTimers(state, mode)
        emitMessage(
            when (mode) {
                TimerStartMode.SAVE -> "Timers saved to watch"
                TimerStartMode.START_SINGLE -> "Started quick timer on watch"
                TimerStartMode.START_INTERVAL -> "Started interval sequence on watch"
            },
        )
    }

    fun pushFaces(table: WatchFacesTable) {
        ble.writeFacesTable(table)
        emitMessage("Watch faces updated")
    }

    fun pushConfig(config: WatchConfigState) {
        ble.writeWatchConfig(config)
        emitMessage("Watch settings updated")
    }

    fun triggerRemote(action: RemoteWatchAction) {
        ble.triggerRemoteAction(action)
        emitMessage("Sent ${action.label}")
    }
}
