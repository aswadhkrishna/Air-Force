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
import com.airforce.boost.model.OperationStatus
import com.airforce.boost.model.RadioStatus
import com.airforce.boost.model.ShellResult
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

    private val _operationStatus = MutableStateFlow<OperationStatus?>(null)
    val operationStatus: StateFlow<OperationStatus?> = _operationStatus.asStateFlow()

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

    fun dismissOperationStatus() {
        _operationStatus.value = null
    }

    private suspend fun executeStepsCollectErrors(
        tag: String,
        steps: List<CommandStep>
    ): Pair<Int, List<String>> {
        var succeeded = 0
        val failures = mutableListOf<String>()
        for (step in steps) {
            executor.log(tag, LogLevel.INFO, "[+] ${step.label}")
            val res = executor.exec(step.command, logTag = "CMD")
            if (res.isSuccess) {
                succeeded++
            } else {
                val err = res.combinedOutput.lines().firstOrNull { it.isNotBlank() }
                    ?: "Exit code ${res.exitCode}"
                failures += "${step.label}: $err"
                executor.log(tag, LogLevel.ERROR, "[FAIL] ${step.label} -> $err")
            }
        }
        return succeeded to failures
    }

    suspend fun activateBoost(launchGame: Boolean) {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            val priv = executor.privilegeState.value
            val isRoot = priv.activeBackend == ExecutionBackend.ROOT || priv.rootAvailable
            val cfg = _config.value
            val now = timeFormat.format(Date())
            executor.log("BOOST", LogLevel.INFO, "Activating Air-Force Pro Gaming Suite (${priv.activeBackend.label})...")

            if (!priv.isPrivileged) {
                executor.log(
                    "BOOST",
                    LogLevel.WARN,
                    "No ADB/Shizuku/Root active (${priv.activeBackend.label}) — privileged commands will fail with real OS errors."
                )
            }

            val steps = CommandScripts.buildBoostOnSteps(cfg, isRoot)
            val (succeeded, failures) = executeStepsCollectErrors("BOOST", steps)

            var launchFailure: String? = null
            if (launchGame) {
                executor.log("LAUNCH", LogLevel.INFO, "Launching ${cfg.targetPackage}...")
                val launchedViaIntent = launchGameViaAndroid(cfg.targetPackage)
                if (!launchedViaIntent) {
                    val launchRes = executor.exec(CommandScripts.buildLaunchGameCommand(cfg), logTag = "LAUNCH")
                    if (!launchRes.isSuccess) {
                        val err = launchRes.combinedOutput.ifEmpty { "Exit code ${launchRes.exitCode}" }
                        launchFailure = "Game launch (${cfg.targetPackage}): $err"
                        executor.log("LAUNCH", LogLevel.ERROR, launchFailure)
                    }
                }
            }

            var radioFailures: List<String> = emptyList()
            if (cfg.autoRadioOffOnBoost) {
                // Never turn WiFi OFF during Boost so Wireless ADB stays connected
                val (_, rFails) = activateRadioOffInternal(preserveWifi = true)
                radioFailures = rFails
            }

            val allFailures = failures + listOfNotNull(launchFailure) + radioFailures
            val boostActivated = succeeded > 0 && failures.size < steps.size
            _boostActive.value = boostActivated

            when {
                allFailures.isEmpty() -> {
                    executor.log("BOOST", LogLevel.SUCCESS, "BOOST ACTIVATED ($succeeded/${steps.size} steps succeeded)")
                    _operationStatus.value = OperationStatus(
                        isError = false,
                        isPartial = false,
                        title = "BOOST ACTIVATED (${priv.activeBackend.label})",
                        details = "All $succeeded boost steps succeeded.",
                        timestamp = now
                    )
                }
                succeeded == 0 -> {
                    val detailText = allFailures.joinToString("\n• ", prefix = "• ")
                    executor.log("BOOST", LogLevel.ERROR, "BOOST FAILED (0/${steps.size} steps succeeded)")
                    _operationStatus.value = OperationStatus(
                        isError = true,
                        isPartial = false,
                        title = "BOOST FAILED ($succeeded/${steps.size} succeeded)",
                        details = detailText,
                        timestamp = now
                    )
                }
                else -> {
                    val detailText = allFailures.joinToString("\n• ", prefix = "• ")
                    executor.log("BOOST", LogLevel.WARN, "BOOST PARTIAL ($succeeded/${steps.size} succeeded, ${allFailures.size} failed)")
                    _operationStatus.value = OperationStatus(
                        isError = false,
                        isPartial = true,
                        title = "BOOST PARTIAL ($succeeded/${steps.size} succeeded, ${allFailures.size} failed)",
                        details = detailText,
                        timestamp = now
                    )
                }
            }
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
            val now = timeFormat.format(Date())
            executor.log("COOL-DOWN", LogLevel.INFO, "Restoring standard mode & triggering rapid thermal cool-down...")

            var radioFailures: List<String> = emptyList()
            if (cfg.autoRadioOffOnBoost || _radioOffActive.value) {
                val (_, rFails) = restoreRadioOffInternal(restoreWifi = _radioOffActive.value && !cfg.autoRadioOffOnBoost)
                radioFailures = rFails
            }

            val steps = CommandScripts.buildBoostOffSteps(cfg, isRoot)
            val (succeeded, failures) = executeStepsCollectErrors("COOL-DOWN", steps)
            val allFailures = failures + radioFailures

            if (succeeded > 0) {
                _boostActive.value = false
            }

            val snap = refreshTelemetrySnapshot()
            when {
                allFailures.isEmpty() -> {
                    val msg = "Restored ($succeeded/${steps.size}) — CPU: ${snap.cpuTempC ?: "N/A"}°C | Skin: ${snap.skinTempC ?: "N/A"}°C"
                    executor.log("COOL-DOWN", LogLevel.SUCCESS, msg)
                    _operationStatus.value = OperationStatus(
                        isError = false,
                        title = "COOL-DOWN & RESTORE COMPLETE",
                        details = msg,
                        timestamp = now
                    )
                }
                succeeded == 0 -> {
                    executor.log("COOL-DOWN", LogLevel.ERROR, "COOL-DOWN FAILED (0/${steps.size} steps succeeded)")
                    _operationStatus.value = OperationStatus(
                        isError = true,
                        title = "RESTORE FAILED (0/${steps.size} succeeded)",
                        details = allFailures.joinToString("\n• ", prefix = "• "),
                        timestamp = now
                    )
                }
                else -> {
                    executor.log("COOL-DOWN", LogLevel.WARN, "COOL-DOWN PARTIAL ($succeeded/${steps.size} succeeded)")
                    _operationStatus.value = OperationStatus(
                        isError = false,
                        isPartial = true,
                        title = "RESTORE PARTIAL ($succeeded/${steps.size} succeeded, ${allFailures.size} failed)",
                        details = allFailures.joinToString("\n• ", prefix = "• "),
                        timestamp = now
                    )
                }
            }
        } finally {
            _isBusy.value = false
        }
    }

    suspend fun activateRadioOff() {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            val now = timeFormat.format(Date())
            val (succeeded, failures) = activateRadioOffInternal()
            refreshRadioStatus()
            if (failures.isNotEmpty()) {
                _operationStatus.value = OperationStatus(
                    isError = (succeeded == 0),
                    isPartial = (succeeded > 0),
                    title = if (succeeded == 0) "RADIO-OFF FAILED" else "RADIO-OFF PARTIAL (${failures.size} failed)",
                    details = failures.joinToString("\n• ", prefix = "• "),
                    timestamp = now
                )
            } else {
                _operationStatus.value = OperationStatus(
                    isError = false,
                    title = "RADIO-OFF ACTIVATED",
                    details = "Mobile Data ON, interfering radios disabled ($succeeded steps).",
                    timestamp = now
                )
            }
        } finally {
            _isBusy.value = false
        }
    }

    private suspend fun activateRadioOffInternal(preserveWifi: Boolean = false): Pair<Int, List<String>> {
        executor.log("RADIO-OFF", LogLevel.INFO, "Activating RadioOff Clean Signal Mode...")
        val currentRadio = refreshRadioStatus()
        val steps = CommandScripts.buildRadioOffOnSteps(currentRadio.btConnected, preserveWifi = preserveWifi)
        val (succeeded, failures) = executeStepsCollectErrors("RADIO-OFF", steps)
        _radioOffActive.value = succeeded > 0 && failures.size < steps.size
        if (failures.isEmpty()) {
            val wifiMsg = if (preserveWifi) "WiFi kept ON for Wireless ADB" else "WiFi & Radio Noise Eliminated"
            executor.log("RADIO-OFF", LogLevel.SUCCESS, "RadioOff ACTIVATED — Mobile Data ON, $wifiMsg!")
        } else {
            executor.log("RADIO-OFF", LogLevel.WARN, "RadioOff completed with ${failures.size} failure(s)")
        }
        return succeeded to failures
    }

    suspend fun restoreRadioOff() {
        if (_isBusy.value) return
        _isBusy.value = true
        try {
            val now = timeFormat.format(Date())
            val (succeeded, failures) = restoreRadioOffInternal()
            refreshRadioStatus()
            if (failures.isNotEmpty()) {
                _operationStatus.value = OperationStatus(
                    isError = (succeeded == 0),
                    isPartial = (succeeded > 0),
                    title = if (succeeded == 0) "RADIO RESTORE FAILED" else "RADIO RESTORE PARTIAL (${failures.size} failed)",
                    details = failures.joinToString("\n• ", prefix = "• "),
                    timestamp = now
                )
            } else {
                _operationStatus.value = OperationStatus(
                    isError = false,
                    title = "RADIO RESTORED",
                    details = "All radio settings restored ($succeeded steps).",
                    timestamp = now
                )
            }
        } finally {
            _isBusy.value = false
        }
    }

    private suspend fun restoreRadioOffInternal(restoreWifi: Boolean = true): Pair<Int, List<String>> {
        executor.log("RADIO-OFF", LogLevel.INFO, "Restoring Normal Radio Mode...")
        val steps = CommandScripts.buildRadioOffOffSteps(restoreWifi = restoreWifi)
        val (succeeded, failures) = executeStepsCollectErrors("RADIO-OFF", steps)
        if (succeeded > 0) {
            _radioOffActive.value = false
        }
        if (failures.isEmpty()) {
            executor.log("RADIO-OFF", LogLevel.SUCCESS, "All radio settings restored!")
        } else {
            executor.log("RADIO-OFF", LogLevel.WARN, "Radio restore completed with ${failures.size} failure(s)")
        }
        return succeeded to failures
    }

    suspend fun refreshRadioStatus(): RadioStatus {
        val errors = mutableListOf<String>()
        suspend fun probe(label: String, cmd: String): String {
            val res = executor.exec(cmd)
            if (!res.isSuccess) {
                val err = res.stderr.ifEmpty { "exit=${res.exitCode}" }.lines().firstOrNull().orEmpty()
                if (err.isNotEmpty()) errors += "$label: $err"
            }
            return res.stdout
        }

        val wifi = probe("wifi_on", "settings get global wifi_on")
        val bt = probe("bluetooth_on", "settings get global bluetooth_on")
        val data = probe("mobile_data", "settings get global mobile_data")
        val loc = probe("location_mode", "settings get secure location_mode")
        val audio = probe("dumpsys audio", "dumpsys audio")
        val btMgr = probe("dumpsys bluetooth_manager", "dumpsys bluetooth_manager")

        if (errors.isNotEmpty()) {
            executor.log("RADIO-OFF", LogLevel.WARN, "Radio probe error(s): ${errors.joinToString(" | ")}")
        }

        val parsed = CommandScripts.parseRadioStatus(wifi, bt, data, loc, audio, btMgr)
            .copy(probeErrors = errors)
        _radioStatus.value = parsed
        return parsed
    }

    suspend fun resetJankCounter() {
        val pkg = CommandScripts.sanitizeIdentifier(_config.value.targetPackage, "com.krafton.bgmilite")
        val now = timeFormat.format(Date())
        val res = executor.exec("dumpsys gfxinfo $pkg reset", logTag = "DIAG")
        if (res.isSuccess) {
            executor.log("DIAG", LogLevel.SUCCESS, "Jank counter reset for $pkg")
            _operationStatus.value = OperationStatus(
                isError = false,
                title = "JANK COUNTER RESET",
                details = "gfxinfo reset succeeded for $pkg",
                timestamp = now
            )
        } else {
            val err = res.combinedOutput.ifEmpty { "Exit code ${res.exitCode}" }
            executor.log("DIAG", LogLevel.ERROR, "Jank counter reset failed for $pkg: $err")
            _operationStatus.value = OperationStatus(
                isError = true,
                title = "JANK RESET FAILED",
                details = "$pkg: $err",
                timestamp = now
            )
        }
    }

    suspend fun refreshTelemetrySnapshot(): TelemetrySnapshot {
        val pkg = CommandScripts.sanitizeIdentifier(_config.value.targetPackage, "com.krafton.bgmilite")
        val now = timeFormat.format(Date())
        val probeErrors = mutableListOf<String>()

        suspend fun probeRequired(label: String, cmd: String): ShellResult {
            val res = executor.exec(cmd)
            if (!res.isSuccess) {
                val msg = res.stderr.ifEmpty { "exit=${res.exitCode}" }.lines().firstOrNull().orEmpty()
                probeErrors += "$label: $msg"
            }
            return res
        }

        val thermalOut = probeRequired("thermalservice", "dumpsys thermalservice").stdout
        val batteryOut = probeRequired("battery", "dumpsys battery").stdout
        val meminfoOut = probeRequired("meminfo", "cat /proc/meminfo").stdout
        val gameMemOut = probeRequired("game meminfo", "dumpsys meminfo $pkg").stdout
        val gameModeOut = probeRequired("game mode", "cmd game list-modes $pkg").stdout
        val gfxOut = probeRequired("gfxinfo", "dumpsys gfxinfo $pkg").stdout
        val freqsOut = probeRequired("cpu freqs", "cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq").stdout
        val maxFreqOut = executor.exec("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq").stdout
        val gpuLoadOut = executor.exec("cat /sys/class/devfreq/13000000.mali/load 2>/dev/null || cat /sys/kernel/gpu/gpu_busy 2>/dev/null").stdout
        val gpuFreqOut = executor.exec("cat /sys/class/devfreq/13000000.mali/cur_freq 2>/dev/null").stdout
        val pingRes = executor.exec("ping -c 2 -W 1 bgmi.krafton.com || ping -c 2 -W 1 8.8.8.8")
        if (!pingRes.isSuccess) {
            val msg = pingRes.stderr.ifEmpty { "ping failed (exit=${pingRes.exitCode})" }.lines().firstOrNull().orEmpty()
            probeErrors += "ping: $msg"
        }
        val pingOut = pingRes.stdout
        val topOut = probeRequired("top", "top -bn1 | head -n 20").stdout
        val wakeOut = executor.exec("dumpsys power | grep -E 'PARTIAL_WAKE_LOCK.*HELD' | head -5").stdout
        val btOnOut = executor.exec("settings get global bluetooth_on").stdout
        val audioOut = executor.exec("dumpsys audio").stdout
        val btMgrOut = executor.exec("dumpsys bluetooth_manager").stdout

        if (probeErrors.isNotEmpty()) {
            executor.log("DIAG", LogLevel.WARN, "Telemetry probe errors: ${probeErrors.take(4).joinToString(" | ")}")
        }

        // Local Android API fallbacks (real Android BatteryManager & PowerManager APIs, never faked)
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
            activeWakelocks = wakeOut.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(5),
            probeErrors = probeErrors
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
