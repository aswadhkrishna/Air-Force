package com.airforce.boost.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.DiagnosticReport
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.LogLevel
import com.airforce.boost.model.RadioStatus
import com.airforce.boost.model.TelemetrySnapshot
import com.airforce.boost.shell.CommandExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.airForceDataStore: DataStore<Preferences> by preferencesDataStore(name = "air_force_prefs")

class AirForceRepository(
    private val context: Context,
    val executor: CommandExecutor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _config = MutableStateFlow(BoostConfig())
    val config: StateFlow<BoostConfig> = _config.asStateFlow()

    private val _boostActive = MutableStateFlow(false)
    val boostActive: StateFlow<Boolean> = _boostActive.asStateFlow()

    private val _radioOffActive = MutableStateFlow(false)
    val radioOffActive: StateFlow<Boolean> = _radioOffActive.asStateFlow()

    private val _radioStatus = MutableStateFlow(RadioStatus())
    val radioStatus: StateFlow<RadioStatus> = _radioStatus.asStateFlow()

    private val _telemetry = MutableStateFlow(TelemetrySnapshot())
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private val _sessionHistory = MutableStateFlow<List<TelemetrySnapshot>>(emptyList())
    val sessionHistory: StateFlow<List<TelemetrySnapshot>> = _sessionHistory.asStateFlow()

    private val _diagnosticReport = MutableStateFlow<DiagnosticReport?>(null)
    val diagnosticReport: StateFlow<DiagnosticReport?> = _diagnosticReport.asStateFlow()

    private val _isWatching = MutableStateFlow(false)
    val isWatching: StateFlow<Boolean> = _isWatching.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private var watchJob: Job? = null

    init {
        scope.launch {
            context.airForceDataStore.data.map { prefs ->
                BoostConfig(
                    targetPackage = prefs[Keys.TARGET_PACKAGE] ?: "com.krafton.bgmilite",
                    targetActivity = prefs[Keys.TARGET_ACTIVITY] ?: "com.epicgames.ue4.SplashActivity",
                    refreshRateHz = prefs[Keys.REFRESH_RATE] ?: 60f,
                    downscaleFactor = prefs[Keys.DOWNSCALE] ?: 0.65f,
                    targetFps = prefs[Keys.TARGET_FPS] ?: 60,
                    lockRefreshRate = prefs[Keys.LOCK_REFRESH_RATE] ?: true,
                    gameModeDownscale = prefs[Keys.GAME_MODE_DOWNSCALE] ?: true,
                    zeroLatencyTouch = prefs[Keys.ZERO_LATENCY_TOUCH] ?: true,
                    networkDnsFix = prefs[Keys.NETWORK_DNS_FIX] ?: true,
                    blockHeadsUp = prefs[Keys.BLOCK_HEADS_UP] ?: true,
                    btAudioOptimize = prefs[Keys.BT_AUDIO_OPTIMIZE] ?: true,
                    dozeWhitelist = prefs[Keys.DOZE_WHITELIST] ?: true,
                    surfaceFlingerTweaks = prefs[Keys.SURFACE_FLINGER] ?: true,
                    freezeCpuHogs = prefs[Keys.FREEZE_CPU_HOGS] ?: true,
                    audioHalFix = prefs[Keys.AUDIO_HAL_FIX] ?: true,
                    ramCleanup = prefs[Keys.RAM_CLEANUP] ?: true,
                    autoRadioOffOnBoost = prefs[Keys.AUTO_RADIO_OFF] ?: true,
                    coolDownBatterySaver = prefs[Keys.COOLDOWN_BATTERY_SAVER] ?: true
                )
            }.collect { loaded ->
                _config.value = loaded
            }
        }
    }

    suspend fun updateConfig(transform: (BoostConfig) -> BoostConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        context.airForceDataStore.edit { prefs ->
            prefs[Keys.TARGET_PACKAGE] = updated.targetPackage
            prefs[Keys.TARGET_ACTIVITY] = updated.targetActivity
            prefs[Keys.REFRESH_RATE] = updated.refreshRateHz
            prefs[Keys.DOWNSCALE] = updated.downscaleFactor
            prefs[Keys.TARGET_FPS] = updated.targetFps
            prefs[Keys.LOCK_REFRESH_RATE] = updated.lockRefreshRate
            prefs[Keys.GAME_MODE_DOWNSCALE] = updated.gameModeDownscale
            prefs[Keys.ZERO_LATENCY_TOUCH] = updated.zeroLatencyTouch
            prefs[Keys.NETWORK_DNS_FIX] = updated.networkDnsFix
            prefs[Keys.BLOCK_HEADS_UP] = updated.blockHeadsUp
            prefs[Keys.BT_AUDIO_OPTIMIZE] = updated.btAudioOptimize
            prefs[Keys.DOZE_WHITELIST] = updated.dozeWhitelist
            prefs[Keys.SURFACE_FLINGER] = updated.surfaceFlingerTweaks
            prefs[Keys.FREEZE_CPU_HOGS] = updated.freezeCpuHogs
            prefs[Keys.AUDIO_HAL_FIX] = updated.audioHalFix
            prefs[Keys.RAM_CLEANUP] = updated.ramCleanup
            prefs[Keys.AUTO_RADIO_OFF] = updated.autoRadioOffOnBoost
            prefs[Keys.COOLDOWN_BATTERY_SAVER] = updated.coolDownBatterySaver
        }
    }

    suspend fun activateBoost(launchGame: Boolean) {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            val priv = executor.privilegeState.value
            val isRoot = priv.activeBackend == ExecutionBackend.ROOT || priv.rootAvailable
            val cfg = _config.value
            executor.log("BOOST", LogLevel.INFO, "Activating Air-Force Pro Gaming Suite (${priv.activeBackend.label})...")

            if (!priv.isPrivileged) {
                executor.log(
                    "BOOST",
                    LogLevel.WARN,
                    "Running without Shizuku/Root — system settings tweaks require Shizuku permission."
                )
            }

            val steps = CommandScripts.buildBoostOnSteps(cfg, isRoot)
            for (step in steps) {
                executor.log("BOOST", LogLevel.INFO, "[+] ${step.label}")
                executor.exec(step.command, logTag = "CMD")
            }

            if (launchGame) {
                executor.log("LAUNCH", LogLevel.INFO, "Launching ${cfg.targetPackage}...")
                val launchedViaIntent = launchGameViaAndroid(cfg.targetPackage)
                if (!launchedViaIntent) {
                    executor.exec(CommandScripts.buildLaunchGameCommand(cfg), logTag = "LAUNCH")
                }
            }

            if (cfg.autoRadioOffOnBoost) {
                activateRadioOffInternal()
            }

            _boostActive.value = true
            executor.log("BOOST", LogLevel.SUCCESS, "BOOST & THERMAL OPTIMIZER ACTIVATED!")
            refreshTelemetrySnapshot()
        } finally {
            _isBusy.value = false
        }
    }

    suspend fun deactivateBoost() {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            val priv = executor.privilegeState.value
            val isRoot = priv.activeBackend == ExecutionBackend.ROOT || priv.rootAvailable
            val cfg = _config.value
            executor.log("COOL-DOWN", LogLevel.INFO, "Restoring standard mode & triggering rapid thermal cool-down...")

            if (cfg.autoRadioOffOnBoost || _radioOffActive.value) {
                restoreRadioOffInternal()
            }

            val steps = CommandScripts.buildBoostOffSteps(cfg, isRoot)
            for (step in steps) {
                executor.log("COOL-DOWN", LogLevel.INFO, "[+] ${step.label}")
                executor.exec(step.command, logTag = "CMD")
            }

            _boostActive.value = false
            val snap = refreshTelemetrySnapshot()
            executor.log(
                "COOL-DOWN",
                LogLevel.SUCCESS,
                "Cool-Down active — CPU: ${snap.cpuTempC ?: "N/A"}°C | Skin: ${snap.skinTempC ?: "N/A"}°C"
            )
        } finally {
            _isBusy.value = false
        }
    }

    suspend fun activateRadioOff() {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            activateRadioOffInternal()
            refreshRadioStatus()
        } finally {
            _isBusy.value = false
        }
    }

    private suspend fun activateRadioOffInternal() {
        executor.log("RADIO-OFF", LogLevel.INFO, "Activating RadioOff Clean Signal Mode...")
        val currentRadio = refreshRadioStatus()
        val steps = CommandScripts.buildRadioOffOnSteps(currentRadio.btConnected)
        for (step in steps) {
            executor.log("RADIO-OFF", LogLevel.INFO, "[+] ${step.label}")
            executor.exec(step.command, logTag = "CMD")
        }
        _radioOffActive.value = true
        executor.log("RADIO-OFF", LogLevel.SUCCESS, "RadioOff ACTIVATED — Mobile Data ON, Radio Noise Eliminated!")
    }

    suspend fun restoreRadioOff() {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            restoreRadioOffInternal()
            refreshRadioStatus()
        } finally {
            _isBusy.value = false
        }
    }

    private suspend fun restoreRadioOffInternal() {
        executor.log("RADIO-OFF", LogLevel.INFO, "Restoring Normal Radio Mode...")
        val steps = CommandScripts.buildRadioOffOffSteps()
        for (step in steps) {
            executor.log("RADIO-OFF", LogLevel.INFO, "[+] ${step.label}")
            executor.exec(step.command, logTag = "CMD")
        }
        _radioOffActive.value = false
        executor.log("RADIO-OFF", LogLevel.SUCCESS, "All radio settings restored!")
    }

    suspend fun refreshRadioStatus(): RadioStatus {
        val wifi = executor.exec("settings get global wifi_on").stdout
        val bt = executor.exec("settings get global bluetooth_on").stdout
        val data = executor.exec("settings get global mobile_data").stdout
        val loc = executor.exec("settings get secure location_mode").stdout
        val audio = executor.exec("dumpsys audio 2>/dev/null").stdout
        val btMgr = executor.exec("dumpsys bluetooth_manager 2>/dev/null").stdout

        val parsed = CommandScripts.parseRadioStatus(wifi, bt, data, loc, audio, btMgr)
        _radioStatus.value = parsed
        return parsed
    }

    suspend fun resetJankCounter() {
        val pkg = CommandScripts.sanitizeIdentifier(_config.value.targetPackage, "com.krafton.bgmilite")
        executor.exec("dumpsys gfxinfo $pkg reset", logTag = "DIAG")
        executor.log("DIAG", LogLevel.SUCCESS, "Jank counter reset for $pkg")
    }

    suspend fun refreshTelemetrySnapshot(): TelemetrySnapshot {
        val pkg = CommandScripts.sanitizeIdentifier(_config.value.targetPackage, "com.krafton.bgmilite")
        val now = timeFormat.format(Date())

        val thermalOut = executor.exec("dumpsys thermalservice 2>/dev/null").stdout
        val batteryOut = executor.exec("dumpsys battery 2>/dev/null").stdout
        val meminfoOut = executor.exec("cat /proc/meminfo 2>/dev/null").stdout
        val gameMemOut = executor.exec("dumpsys meminfo $pkg 2>/dev/null").stdout
        val gameModeOut = executor.exec("cmd game list-modes $pkg 2>/dev/null").stdout
        val gfxOut = executor.exec("dumpsys gfxinfo $pkg 2>/dev/null").stdout
        val freqsOut = executor.exec("cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq 2>/dev/null").stdout
        val maxFreqOut = executor.exec("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq 2>/dev/null").stdout
        val gpuLoadOut = executor.exec("cat /sys/class/devfreq/13000000.mali/load 2>/dev/null || cat /sys/kernel/gpu/gpu_busy 2>/dev/null").stdout
        val gpuFreqOut = executor.exec("cat /sys/class/devfreq/13000000.mali/cur_freq 2>/dev/null").stdout
        val pingOut = executor.exec("ping -c 2 -W 1 bgmi.krafton.com 2>/dev/null || ping -c 2 -W 1 8.8.8.8 2>/dev/null").stdout
        val topOut = executor.exec("top -bn1 2>/dev/null | head -n 20").stdout
        val wakeOut = executor.exec("dumpsys power 2>/dev/null | grep -E 'PARTIAL_WAKE_LOCK.*HELD' | head -5").stdout
        val btOnOut = executor.exec("settings get global bluetooth_on 2>/dev/null").stdout
        val audioOut = executor.exec("dumpsys audio 2>/dev/null").stdout
        val btMgrOut = executor.exec("dumpsys bluetooth_manager 2>/dev/null").stdout

        // Local Android fallbacks so Battery & Thermal Level always show even without Shizuku
        val fallbackBattery = readLocalBattery()
        val batteryLevel = CommandScripts.parseBatteryLevel(batteryOut).let {
            if (it >= 0) it else fallbackBattery.first
        }
        val batteryTemp = CommandScripts.parseBatteryTemp(batteryOut) ?: fallbackBattery.second
        val cpuTemp = CommandScripts.parseThermalTemperature(thermalOut, "CPU")
        val skinTemp = CommandScripts.parseThermalTemperature(thermalOut, "SKIN")
        val thermalLevel = CommandScripts.parseThermalLevel(thermalOut).let {
            if (it >= 0) it else readLocalThermalStatus()
        }
        val (cpuFreqs, cpuMax, cpuThrottled) = CommandScripts.parseCpuFreqs(freqsOut, maxFreqOut)
        val (totalFrames, jankyFrames, slowPair) = CommandScripts.parseGfxInfo(gfxOut)
        val (_, btLabel, audioRoute) = CommandScripts.parseAudioAndBluetooth(btOnOut, audioOut, btMgrOut)

        val snapshot = TelemetrySnapshot(
            timestamp = now,
            batteryLevel = batteryLevel,
            batteryTempC = batteryTemp,
            cpuTempC = cpuTemp,
            skinTempC = skinTemp,
            thermalLevel = thermalLevel,
            thermalLabel = CommandScripts.thermalLabelForLevel(thermalLevel),
            cpuFreqsKhz = cpuFreqs,
            cpuMaxFreqKhz = cpuMax,
            cpuThrottled = cpuThrottled,
            gpuLoad = gpuLoadOut.trim().ifEmpty { "N/A" },
            gpuFreq = gpuFreqOut.trim().ifEmpty { "N/A" },
            freeRamMb = CommandScripts.parseAvailableRamMb(meminfoOut),
            gamePssKb = CommandScripts.parseGamePssKb(gameMemOut),
            pingMs = CommandScripts.parsePingAvgMs(pingOut),
            totalFrames = totalFrames,
            jankyFrames = jankyFrames,
            slowUiFrames = slowPair.first,
            slowBitmaps = slowPair.second,
            btDeviceLabel = btLabel,
            audioOutput = audioRoute,
            gameMode = CommandScripts.parseGameMode(gameModeOut),
            topCpuHogs = CommandScripts.parseTopCpuHogs(topOut, pkg),
            activeWakelocks = wakeOut.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(5)
        )

        _telemetry.value = snapshot
        if (_isWatching.value) {
            _sessionHistory.value = (_sessionHistory.value + snapshot).takeLast(180)
        }
        return snapshot
    }

    fun startDiagnosticWatch() {
        if (_isWatching.value) return
        _sessionHistory.value = emptyList()
        _diagnosticReport.value = null
        _isWatching.value = true
        watchJob = scope.launch {
            resetJankCounter()
            executor.log("DIAG", LogLevel.INFO, "Live Diagnostic Watch started (5s interval)")
            while (isActive && _isWatching.value) {
                refreshTelemetrySnapshot()
                delay(5000L)
            }
        }
    }

    fun stopDiagnosticWatchAndAnalyze() {
        _isWatching.value = false
        watchJob?.cancel()
        watchJob = null
        val history = _sessionHistory.value.ifEmpty { listOf(_telemetry.value) }
        val report = CommandScripts.analyzeSession(history)
        _diagnosticReport.value = report
        executor.log("DIAG", LogLevel.SUCCESS, "Diagnostic report generated (${report.totalSnapshots} snapshots)")
    }

    fun generateReportFromCurrent() {
        val history = _sessionHistory.value.ifEmpty { listOf(_telemetry.value) }
        _diagnosticReport.value = CommandScripts.analyzeSession(history)
    }

    fun dismissReport() {
        _diagnosticReport.value = null
    }

    private fun launchGameViaAndroid(packageName: String): Boolean {
        return runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun readLocalBattery(): Pair<Int, Float?> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1 to null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val tempC = if (tempTenths > 0) tempTenths / 10f else null
        return pct to tempC
    }

    private fun readLocalThermalStatus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return -1
        return runCatching { pm.currentThermalStatus }.getOrDefault(-1)
    }

    private object Keys {
        val TARGET_PACKAGE = stringPreferencesKey("target_package")
        val TARGET_ACTIVITY = stringPreferencesKey("target_activity")
        val REFRESH_RATE = floatPreferencesKey("refresh_rate")
        val DOWNSCALE = floatPreferencesKey("downscale")
        val TARGET_FPS = intPreferencesKey("target_fps")
        val LOCK_REFRESH_RATE = booleanPreferencesKey("lock_refresh_rate")
        val GAME_MODE_DOWNSCALE = booleanPreferencesKey("game_mode_downscale")
        val ZERO_LATENCY_TOUCH = booleanPreferencesKey("zero_latency_touch")
        val NETWORK_DNS_FIX = booleanPreferencesKey("network_dns_fix")
        val BLOCK_HEADS_UP = booleanPreferencesKey("block_heads_up")
        val BT_AUDIO_OPTIMIZE = booleanPreferencesKey("bt_audio_optimize")
        val DOZE_WHITELIST = booleanPreferencesKey("doze_whitelist")
        val SURFACE_FLINGER = booleanPreferencesKey("surface_flinger")
        val FREEZE_CPU_HOGS = booleanPreferencesKey("freeze_cpu_hogs")
        val AUDIO_HAL_FIX = booleanPreferencesKey("audio_hal_fix")
        val RAM_CLEANUP = booleanPreferencesKey("ram_cleanup")
        val AUTO_RADIO_OFF = booleanPreferencesKey("auto_radio_off")
        val COOLDOWN_BATTERY_SAVER = booleanPreferencesKey("cooldown_battery_saver")
    }
}
