package com.airforce.boost.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.BoostSnapshot
import com.airforce.boost.model.BtConnectionDetection
import com.airforce.boost.model.DiagnosticReport
import com.airforce.boost.model.DirtyRestoreState
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.LogLevel
import com.airforce.boost.model.OperationStatus
import com.airforce.boost.model.RadioSnapshot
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

    val config: StateFlow<BoostConfig> = context.airForceDataStore.data
        .map { prefs -> prefs.toBoostConfig() }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, BoostConfig())

    val boostActive: StateFlow<Boolean> = context.airForceDataStore.data
        .map { prefs -> prefs[Keys.BOOST_DIRTY] ?: false }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    val radioOffActive: StateFlow<Boolean> = context.airForceDataStore.data
        .map { prefs -> prefs[Keys.RADIO_OFF_DIRTY] ?: false }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _dirtyRestoreState = MutableStateFlow(DirtyRestoreState())
    val dirtyRestoreState: StateFlow<DirtyRestoreState> = _dirtyRestoreState.asStateFlow()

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
    @Volatile
    private var startupDirtyChecked = false
    @Volatile
    private var dirtyBannerDismissed = false

    init {
        scope.launch {
            context.airForceDataStore.data.collect { prefs ->
                val boostDirty = prefs[Keys.BOOST_DIRTY] ?: false
                val radioDirty = prefs[Keys.RADIO_OFF_DIRTY] ?: false
                if (!startupDirtyChecked) {
                    startupDirtyChecked = true
                    if (!boostDirty && !radioDirty) {
                        dirtyBannerDismissed = true
                    }
                }
                val stillDirty = boostDirty || radioDirty
                if (!stillDirty) {
                    dirtyBannerDismissed = true
                }
                _dirtyRestoreState.value = DirtyRestoreState(
                    boostDirty = boostDirty,
                    radioOffDirty = radioDirty,
                    showBanner = stillDirty && !dirtyBannerDismissed
                )
            }
        }
    }

    suspend fun updateConfig(transform: (BoostConfig) -> BoostConfig) {
        context.airForceDataStore.edit { prefs ->
            val updated = transform(prefs.toBoostConfig())
            prefs.writeBoostConfig(updated)
        }
    }

    private fun Preferences.toBoostConfig(): BoostConfig = BoostConfig(
        targetPackage = this[Keys.TARGET_PACKAGE] ?: "com.krafton.bgmilite",
        targetActivity = this[Keys.TARGET_ACTIVITY] ?: "com.epicgames.ue4.SplashActivity",
        refreshRateHz = this[Keys.REFRESH_RATE] ?: 60f,
        downscaleFactor = this[Keys.DOWNSCALE] ?: 0.65f,
        targetFps = this[Keys.TARGET_FPS] ?: 60,
        lockRefreshRate = this[Keys.LOCK_REFRESH_RATE] ?: true,
        gameModeDownscale = this[Keys.GAME_MODE_DOWNSCALE] ?: true,
        zeroLatencyTouch = this[Keys.ZERO_LATENCY_TOUCH] ?: true,
        networkDnsFix = this[Keys.NETWORK_DNS_FIX] ?: true,
        cloudflarePrivateDns = this[Keys.CLOUDFLARE_DNS] ?: false,
        blockHeadsUp = this[Keys.BLOCK_HEADS_UP] ?: true,
        btAudioOptimize = this[Keys.BT_AUDIO_OPTIMIZE] ?: true,
        dozeWhitelist = this[Keys.DOZE_WHITELIST] ?: true,
        freezeCpuHogs = this[Keys.FREEZE_CPU_HOGS] ?: false,
        audioHalFix = this[Keys.AUDIO_HAL_FIX] ?: true,
        ramCleanup = this[Keys.RAM_CLEANUP] ?: true,
        rootVmTweaks = this[Keys.ROOT_VM_TWEAKS] ?: false,
        autoRadioOffOnBoost = this[Keys.AUTO_RADIO_OFF] ?: false,
        coolDownBatterySaver = this[Keys.COOLDOWN_BATTERY_SAVER] ?: true
    )

    private fun MutablePreferences.writeBoostConfig(updated: BoostConfig) {
        this[Keys.TARGET_PACKAGE] = updated.targetPackage
        this[Keys.TARGET_ACTIVITY] = updated.targetActivity
        this[Keys.REFRESH_RATE] = updated.refreshRateHz
        this[Keys.DOWNSCALE] = updated.downscaleFactor
        this[Keys.TARGET_FPS] = updated.targetFps
        this[Keys.LOCK_REFRESH_RATE] = updated.lockRefreshRate
        this[Keys.GAME_MODE_DOWNSCALE] = updated.gameModeDownscale
        this[Keys.ZERO_LATENCY_TOUCH] = updated.zeroLatencyTouch
        this[Keys.NETWORK_DNS_FIX] = updated.networkDnsFix
        this[Keys.CLOUDFLARE_DNS] = updated.cloudflarePrivateDns
        this[Keys.BLOCK_HEADS_UP] = updated.blockHeadsUp
        this[Keys.BT_AUDIO_OPTIMIZE] = updated.btAudioOptimize
        this[Keys.DOZE_WHITELIST] = updated.dozeWhitelist
        this[Keys.FREEZE_CPU_HOGS] = updated.freezeCpuHogs
        this[Keys.AUDIO_HAL_FIX] = updated.audioHalFix
        this[Keys.RAM_CLEANUP] = updated.ramCleanup
        this[Keys.ROOT_VM_TWEAKS] = updated.rootVmTweaks
        this[Keys.AUTO_RADIO_OFF] = updated.autoRadioOffOnBoost
        this[Keys.COOLDOWN_BATTERY_SAVER] = updated.coolDownBatterySaver
    }

    fun dismissOperationStatus() {
        _operationStatus.value = null
    }

    fun dismissDirtyBanner() {
        dirtyBannerDismissed = true
        _dirtyRestoreState.value = _dirtyRestoreState.value.copy(showBanner = false)
    }

    suspend fun restoreDirtyState() {
        val prefs = context.airForceDataStore.data.first()
        val boostDirty = prefs[Keys.BOOST_DIRTY] ?: false
        val radioDirty = prefs[Keys.RADIO_OFF_DIRTY] ?: false
        when {
            boostDirty -> deactivateBoost()
            radioDirty -> restoreRadioOff()
            else -> dismissDirtyBanner()
        }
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
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        try {
            val priv = executor.privilegeState.value
            val isRoot = priv.isRootBackend
            val prefsBefore = context.airForceDataStore.data.first()
            val cfg = prefsBefore.toBoostConfig()
            val now = timeFormat.format(Date())
            executor.log("BOOST", LogLevel.INFO, "Activating Air-Force Pro Gaming Suite (${priv.activeBackend.label})...")

            if (!priv.isPrivileged) {
                executor.log(
                    "BOOST",
                    LogLevel.WARN,
                    "No ADB/Shizuku/Root active (${priv.activeBackend.label}) — privileged commands will fail with real OS errors."
                )
            }

            val alreadyDirty = prefsBefore[Keys.BOOST_DIRTY] ?: false
            if (!alreadyDirty) {
                executor.log("BOOST", LogLevel.INFO, "Capturing pre-boost device settings snapshot...")
                val snapshot = captureBoostSnapshot(cfg, isRoot)
                saveBoostSnapshot(snapshot)
            }
            setBoostDirty(true)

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
            if (!boostActivated && !alreadyDirty) {
                setBoostDirty(false)
                clearBoostSnapshot()
            }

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
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        try {
            val priv = executor.privilegeState.value
            val isRoot = priv.isRootBackend
            val prefs = context.airForceDataStore.data.first()
            val cfg = prefs.toBoostConfig()
            val now = timeFormat.format(Date())
            executor.log("COOL-DOWN", LogLevel.INFO, "Restoring saved settings & triggering rapid thermal cool-down...")

            val snapshot = readBoostSnapshot(prefs)

            var radioFailures: List<String> = emptyList()
            val isRadioDirty = prefs[Keys.RADIO_OFF_DIRTY] ?: false
            if (cfg.autoRadioOffOnBoost || isRadioDirty) {
                val (_, rFails) = restoreRadioOffInternal()
                radioFailures = rFails
            }

            val steps = CommandScripts.buildBoostOffSteps(cfg, isRoot, snapshot)
            val (succeeded, failures) = executeStepsCollectErrors("COOL-DOWN", steps)
            val allFailures = failures + radioFailures

            if (allFailures.isEmpty() || (steps.isEmpty() && radioFailures.isEmpty())) {
                setBoostDirty(false)
                clearBoostSnapshot()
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
                succeeded == 0 && steps.isNotEmpty() -> {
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
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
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
        val btKeptOn = !currentRadio.bluetoothOn || currentRadio.btDetection != BtConnectionDetection.DISCONNECTED
        val prefsBefore = context.airForceDataStore.data.first()
        val alreadyDirty = prefsBefore[Keys.RADIO_OFF_DIRTY] ?: false
        if (!alreadyDirty) {
            executor.log("RADIO-OFF", LogLevel.INFO, "Capturing pre-radio-off state snapshot...")
            val snapshot = captureRadioSnapshot(
                currentRadio = currentRadio,
                wifiWasPreserved = preserveWifi,
                btWasKeptOn = btKeptOn
            )
            saveRadioSnapshot(snapshot)
        }
        setRadioOffDirty(true)

        val steps = CommandScripts.buildRadioOffOnSteps(
            btConnected = currentRadio.btConnected,
            preserveWifi = preserveWifi,
            mobileDataOn = currentRadio.mobileDataOn,
            btDetection = currentRadio.btDetection,
            bluetoothOn = currentRadio.bluetoothOn
        )
        val (succeeded, failures) = executeStepsCollectErrors("RADIO-OFF", steps)
        val activated = succeeded > 0 && failures.size < steps.size
        if (!activated && !alreadyDirty) {
            setRadioOffDirty(false)
            clearRadioSnapshot()
        }
        if (failures.isEmpty()) {
            val wifiMsg = if (preserveWifi) "WiFi kept ON for Wireless ADB" else "WiFi & Radio Noise Eliminated"
            executor.log("RADIO-OFF", LogLevel.SUCCESS, "RadioOff ACTIVATED — Mobile Data ON, $wifiMsg!")
        } else {
            executor.log("RADIO-OFF", LogLevel.WARN, "RadioOff completed with ${failures.size} failure(s)")
        }
        return succeeded to failures
    }

    suspend fun restoreRadioOff() {
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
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
                    details = "Saved radio settings restored ($succeeded steps).",
                    timestamp = now
                )
            }
        } finally {
            _isBusy.value = false
        }
    }

    private suspend fun restoreRadioOffInternal(): Pair<Int, List<String>> {
        executor.log("RADIO-OFF", LogLevel.INFO, "Restoring saved radio state...")
        val prefs = context.airForceDataStore.data.first()
        val snapshot = readRadioSnapshot(prefs)
        val steps = CommandScripts.buildRadioOffOffSteps(snapshot)
        val (succeeded, failures) = executeStepsCollectErrors("RADIO-OFF", steps)
        if (failures.isEmpty()) {
            setRadioOffDirty(false)
            clearRadioSnapshot()
            executor.log("RADIO-OFF", LogLevel.SUCCESS, "All saved radio settings restored!")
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
        val pkg = CommandScripts.sanitizeIdentifier(config.value.targetPackage, "com.krafton.bgmilite")
        val qPkg = CommandScripts.shellQuote(pkg)
        val now = timeFormat.format(Date())
        val res = executor.exec("dumpsys gfxinfo $qPkg reset", logTag = "DIAG")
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

    suspend fun refreshTelemetrySnapshot(includeHeavy: Boolean = true): TelemetrySnapshot {
        val pkg = CommandScripts.sanitizeIdentifier(config.value.targetPackage, "com.krafton.bgmilite")
        val qPkg = CommandScripts.shellQuote(pkg)
        val now = timeFormat.format(Date())
        val prev = _telemetry.value
        val probeErrors = mutableListOf<String>()

        suspend fun probeRequired(label: String, cmd: String): ShellResult {
            val res = executor.exec(cmd)
            if (!res.isSuccess) {
                val msg = res.stderr.ifEmpty { "exit=${res.exitCode}" }.lines().firstOrNull().orEmpty()
                probeErrors += "$label: $msg"
            }
            return res
        }

        // Light probes (run every 5s and on manual refresh)
        val thermalOut = probeRequired("thermalservice", "dumpsys thermalservice").stdout
        val batteryOut = probeRequired("battery", "dumpsys battery").stdout
        val meminfoOut = probeRequired("meminfo", "cat /proc/meminfo").stdout
        val freqsOut = probeRequired("cpu freqs", "cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq").stdout
        val scalingMaxOut = executor.exec("cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq").stdout
        val cpuinfoMaxOut = executor.exec("cat /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq").stdout
        val gpuLoadOut = executor.exec(CommandScripts.buildSysfsProbeCommand(CommandScripts.GPU_LOAD_SYSFS_PATHS)).stdout
        val gpuFreqOut = executor.exec(CommandScripts.buildSysfsProbeCommand(CommandScripts.GPU_FREQ_SYSFS_PATHS)).stdout

        // Single short ping probe with hard timeout, run sequentially (in parallel with nothing else)
        val pingRes = withTimeoutOrNull(TelemetryThresholds.PING_TIMEOUT_MS) {
            executor.exec(
                command = CommandScripts.buildSinglePingCommand(),
                timeoutMs = TelemetryThresholds.PING_TIMEOUT_MS
            )
        }
        val pingOut = if (pingRes == null) {
            probeErrors += "ping: timed out (${TelemetryThresholds.PING_TIMEOUT_MS}ms)"
            ""
        } else {
            if (!pingRes.isSuccess) {
                val msg = pingRes.stderr.ifEmpty { "ping failed (exit=${pingRes.exitCode})" }.lines().firstOrNull().orEmpty()
                probeErrors += "ping: $msg"
            }
            pingRes.stdout
        }

        // Heavy probes (run every 30s during watch or on manual refresh)
        val gamePssKb: Int?
        val gameMode: String
        val totalFrames: Int?
        val jankyFrames: Int?
        val slowUiFrames: Int?
        val slowBitmaps: Int?
        val topCpuHogs: List<com.airforce.boost.model.CpuHogProcess>
        val activeWakelocks: List<String>
        val btLabel: String
        val audioRoute: String

        if (includeHeavy) {
            val gameMemOut = probeRequired("game meminfo", "dumpsys meminfo $qPkg").stdout
            val gameModeOut = probeRequired("game mode", "cmd game list-modes $qPkg").stdout
            val gfxOut = probeRequired("gfxinfo", "dumpsys gfxinfo $qPkg").stdout
            val topOut = probeRequired("top", "top -bn1 | head -n 20").stdout
            val wakeOut = executor.exec("dumpsys power | grep -E 'PARTIAL_WAKE_LOCK.*HELD' | head -5").stdout
            val btOnOut = executor.exec("settings get global bluetooth_on").stdout
            val audioOut = executor.exec("dumpsys audio").stdout
            val btMgrOut = executor.exec("dumpsys bluetooth_manager").stdout

            gamePssKb = CommandScripts.parseGamePssKb(gameMemOut)
            gameMode = CommandScripts.parseGameMode(gameModeOut)
            val gfx = CommandScripts.parseGfxInfo(gfxOut)
            totalFrames = gfx.first
            jankyFrames = gfx.second
            slowUiFrames = gfx.third.first
            slowBitmaps = gfx.third.second
            topCpuHogs = CommandScripts.parseTopCpuHogs(topOut, pkg)
            activeWakelocks = wakeOut.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(5)
            val (_, parsedBtLabel, parsedAudioRoute) = CommandScripts.parseAudioAndBluetooth(btOnOut, audioOut, btMgrOut)
            btLabel = parsedBtLabel
            audioRoute = parsedAudioRoute
        } else {
            gamePssKb = prev.gamePssKb
            gameMode = prev.gameMode
            totalFrames = prev.totalFrames
            jankyFrames = prev.jankyFrames
            slowUiFrames = prev.slowUiFrames
            slowBitmaps = prev.slowBitmaps
            topCpuHogs = prev.topCpuHogs
            activeWakelocks = prev.activeWakelocks
            btLabel = prev.btDeviceLabel
            audioRoute = prev.audioOutput
        }

        if (probeErrors.isNotEmpty()) {
            executor.log("DIAG", LogLevel.WARN, "Telemetry probe errors: ${probeErrors.take(4).joinToString(" | ")}")
        }

        // Local Android API fallbacks (real Android BatteryManager & PowerManager APIs, never faked)
        val fallbackBattery = readLocalBattery()
        val batteryLevel = CommandScripts.parseBatteryLevel(batteryOut).let {
            if (it >= 0) it else fallbackBattery.first
        }
        val batteryTemp = CommandScripts.parseBatteryTemp(batteryOut) ?: fallbackBattery.second
        val cpuTemp = CommandScripts.parseThermalTemperature(thermalOut, ThermalSensorType.CPU)
        val skinTemp = CommandScripts.parseThermalTemperature(thermalOut, ThermalSensorType.SKIN)
        val thermalLevel = CommandScripts.parseThermalLevel(thermalOut).let {
            if (it >= 0) it else readLocalThermalStatus()
        }
        val (cpuFreqs, cpuMax, cpuThrottled) = CommandScripts.parseCpuFreqs(freqsOut, scalingMaxOut, cpuinfoMaxOut)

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
            gamePssKb = gamePssKb,
            pingMs = CommandScripts.parsePingAvgMs(pingOut),
            totalFrames = totalFrames,
            jankyFrames = jankyFrames,
            slowUiFrames = slowUiFrames,
            slowBitmaps = slowBitmaps,
            btDeviceLabel = btLabel,
            audioOutput = audioRoute,
            gameMode = gameMode,
            topCpuHogs = topCpuHogs,
            activeWakelocks = activeWakelocks,
            probeErrors = probeErrors
        )

        _telemetry.value = snapshot
        if (_isWatching.value) {
            _sessionHistory.value = (_sessionHistory.value + snapshot).takeLast(180)
        }
        return snapshot
    }

    fun startDiagnosticWatch() {
        if (!_isWatching.compareAndSet(expect = false, update = true)) return
        _sessionHistory.value = emptyList()
        _diagnosticReport.value = null
        val startedService = runCatching {
            val intent = Intent(context, TelemetryWatchService::class.java).apply {
                action = TelemetryWatchService.ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
            true
        }.getOrDefault(false)
        if (!startedService) {
            ensureWatchLoopRunning()
        }
    }

    internal fun ensureWatchLoopRunning() {
        if (!_isWatching.value) _isWatching.value = true
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            resetJankCounter()
            executor.log("DIAG", LogLevel.INFO, "Live Diagnostic Watch started (5s light / 30s heavy interval)")
            var lastHeavyAtMs = 0L
            while (isActive && _isWatching.value) {
                val tickStart = System.currentTimeMillis()
                val runHeavy = (lastHeavyAtMs == 0L) || (tickStart - lastHeavyAtMs >= TelemetryThresholds.HEAVY_PROBE_INTERVAL_MS)
                val snap = withTimeoutOrNull(TelemetryThresholds.LIGHT_PROBE_INTERVAL_MS) {
                    refreshTelemetrySnapshot(includeHeavy = runHeavy)
                }
                if (snap == null) {
                    executor.log("DIAG", LogLevel.WARN, "Telemetry watch tick exceeded 5s interval and was cancelled")
                } else if (runHeavy) {
                    lastHeavyAtMs = System.currentTimeMillis()
                }
                val elapsed = System.currentTimeMillis() - tickStart
                val remaining = (TelemetryThresholds.LIGHT_PROBE_INTERVAL_MS - elapsed).coerceAtLeast(0L)
                if (remaining > 0L) delay(remaining)
            }
        }
    }

    fun stopDiagnosticWatchAndAnalyze(fromService: Boolean = false) {
        val wasWatching = _isWatching.compareAndSet(expect = true, update = false)
        watchJob?.cancel()
        watchJob = null
        if (!fromService) {
            runCatching {
                context.stopService(Intent(context, TelemetryWatchService::class.java))
            }
        }
        if (wasWatching || _diagnosticReport.value == null) {
            val history = _sessionHistory.value.ifEmpty { listOf(_telemetry.value) }
            val report = CommandScripts.analyzeSession(history)
            _diagnosticReport.value = report
            executor.log("DIAG", LogLevel.SUCCESS, "Diagnostic report generated (${report.totalSnapshots} snapshots)")
        }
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

    private suspend fun readSetting(namespace: String, key: String): String? =
        CommandScripts.parseSettingValue(executor.exec("settings get $namespace $key"))

    private suspend fun captureBoostSnapshot(cfg: BoostConfig, isRoot: Boolean): BoostSnapshot {
        val pkg = CommandScripts.sanitizeIdentifier(cfg.targetPackage, "com.krafton.bgmilite")
        val qPkg = CommandScripts.shellQuote(pkg)
        val lowPower = readSetting("global", "low_power")
        val peakHz = if (cfg.lockRefreshRate) readSetting("system", "peak_refresh_rate") else null
        val minHz = if (cfg.lockRefreshRate) readSetting("system", "min_refresh_rate") else null
        val gameMode = if (cfg.gameModeDownscale) {
            val res = executor.exec("cmd game list-modes $qPkg")
            if (res.isSuccess) CommandScripts.parseGameMode(res.stdout).takeIf { it != "unknown" } else null
        } else null
        val winAnim = if (cfg.zeroLatencyTouch) readSetting("global", "window_animation_scale") else null
        val transAnim = if (cfg.zeroLatencyTouch) readSetting("global", "transition_animation_scale") else null
        val durAnim = if (cfg.zeroLatencyTouch) readSetting("global", "animator_duration_scale") else null
        val tapDur = if (cfg.zeroLatencyTouch) readSetting("secure", "tap_duration_threshold") else null
        val touchBlock = if (cfg.zeroLatencyTouch) readSetting("secure", "touch_blocking_period") else null
        val wifiScan = if (cfg.networkDnsFix) readSetting("global", "wifi_scan_always_enabled") else null
        val wifiSave = if (cfg.networkDnsFix) readSetting("global", "wifi_power_save") else null
        val dnsMode = if (cfg.cloudflarePrivateDns) readSetting("global", "private_dns_mode") else null
        val dnsSpec = if (cfg.cloudflarePrivateDns) readSetting("global", "private_dns_specifier") else null
        val headsUp = if (cfg.blockHeadsUp) readSetting("global", "heads_up_notifications_enabled") else null
        val bleScan = if (cfg.btAudioOptimize) readSetting("global", "ble_scan_always_enabled") else null
        val absVol = if (cfg.btAudioOptimize) readSetting("global", "bluetooth_disable_absolute_volume") else null
        val spatializer = if (cfg.btAudioOptimize) readSetting("secure", "vivo_spatializer_mode") else null
        val audioPref = if (cfg.btAudioOptimize) readSetting("system", "audio_preference_state") else null
        val a2dpHd = if (cfg.btAudioOptimize) readSetting("global", "is_a2dp_hd_codec_list_enable_for_bt") else null
        val whitelisted = if (cfg.dozeWhitelist) {
            val res = executor.exec("dumpsys deviceidle whitelist")
            if (res.isSuccess) CommandScripts.parseDeviceIdleWhitelisted(res.stdout, pkg) else null
        } else null
        val standbyBucket = if (cfg.dozeWhitelist) {
            val res = executor.exec("am get-standby-bucket $qPkg")
            if (res.isSuccess) CommandScripts.parseStandbyBucketName(res.stdout) else null
        } else null
        val muteStreams = if (cfg.audioHalFix) readSetting("system", "mute_streams_affected") else null
        val soundEffects = if (cfg.audioHalFix) readSetting("system", "sound_effects_enabled") else null
        val dtmf = if (cfg.audioHalFix) readSetting("system", "dtmf_tone") else null
        val lockSounds = if (cfg.audioHalFix) readSetting("system", "lockscreen_sounds_enabled") else null
        val haptic = if (cfg.audioHalFix) readSetting("system", "haptic_feedback_enabled") else null
        val vibrateTouch = if (cfg.audioHalFix) readSetting("system", "vibrate_on_touch") else null
        val restrictedNet = if (cfg.ramCleanup) readSetting("global", "restricted_networking_mode") else null
        val swappiness = if (isRoot && cfg.rootVmTweaks) CommandScripts.parseSysctlValue(executor.exec("cat /proc/sys/vm/swappiness")) else null
        val minFree = if (isRoot && cfg.rootVmTweaks) CommandScripts.parseSysctlValue(executor.exec("cat /proc/sys/vm/min_free_kbytes")) else null

        return BoostSnapshot(
            targetPackage = pkg,
            lowPower = lowPower,
            peakRefreshRate = peakHz,
            minRefreshRate = minHz,
            gameMode = gameMode,
            windowAnimationScale = winAnim,
            transitionAnimationScale = transAnim,
            animatorDurationScale = durAnim,
            tapDurationThreshold = tapDur,
            touchBlockingPeriod = touchBlock,
            wifiScanAlwaysEnabled = wifiScan,
            wifiPowerSave = wifiSave,
            privateDnsMode = dnsMode,
            privateDnsSpecifier = dnsSpec,
            headsUpNotificationsEnabled = headsUp,
            bleScanAlwaysEnabled = bleScan,
            bluetoothDisableAbsoluteVolume = absVol,
            vivoSpatializerMode = spatializer,
            audioPreferenceState = audioPref,
            a2dpHdCodecEnable = a2dpHd,
            wasDeviceIdleWhitelisted = whitelisted,
            standbyBucket = standbyBucket,
            muteStreamsAffected = muteStreams,
            soundEffectsEnabled = soundEffects,
            dtmfTone = dtmf,
            lockscreenSoundsEnabled = lockSounds,
            hapticFeedbackEnabled = haptic,
            vibrateOnTouch = vibrateTouch,
            restrictedNetworkingMode = restrictedNet,
            vmSwappiness = swappiness,
            vmMinFreeKbytes = minFree
        )
    }

    private suspend fun captureRadioSnapshot(
        currentRadio: RadioStatus,
        wifiWasPreserved: Boolean,
        btWasKeptOn: Boolean
    ): RadioSnapshot {
        val nfcRes = executor.exec("dumpsys nfc")
        val nfcOn = if (nfcRes.isSuccess) CommandScripts.parseNfcEnabled(nfcRes.stdout) else null
        return RadioSnapshot(
            mobileDataOn = currentRadio.mobileDataOn,
            wifiOn = currentRadio.wifiOn,
            wifiWasPreserved = wifiWasPreserved,
            bluetoothOn = currentRadio.bluetoothOn,
            btWasKeptOn = btWasKeptOn,
            nfcOn = nfcOn,
            locationMode = readSetting("secure", "location_mode"),
            locationGlobalKillSwitch = readSetting("global", "location_global_kill_switch"),
            wifiScanAlwaysEnabled = readSetting("global", "wifi_scan_always_enabled"),
            wifiWakeupEnabled = readSetting("global", "wifi_wakeup_enabled"),
            bleScanAlwaysEnabled = readSetting("global", "ble_scan_always_enabled"),
            bluetoothDisableAbsoluteVolume = readSetting("global", "bluetooth_disable_absolute_volume")
        )
    }

    private suspend fun setBoostDirty(dirty: Boolean) {
        context.airForceDataStore.edit { prefs ->
            prefs[Keys.BOOST_DIRTY] = dirty
        }
    }

    private suspend fun setRadioOffDirty(dirty: Boolean) {
        context.airForceDataStore.edit { prefs ->
            prefs[Keys.RADIO_OFF_DIRTY] = dirty
        }
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.putOrRemove(
        key: Preferences.Key<String>,
        value: String?
    ) {
        if (value == null) remove(key) else this[key] = value
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.putOrRemoveBool(
        key: Preferences.Key<Boolean>,
        value: Boolean?
    ) {
        if (value == null) remove(key) else this[key] = value
    }

    private suspend fun saveBoostSnapshot(s: BoostSnapshot) {
        context.airForceDataStore.edit { p ->
            p[Keys.SNAP_BOOST_TARGET_PKG] = s.targetPackage
            p.putOrRemove(Keys.SNAP_BOOST_LOW_POWER, s.lowPower)
            p.putOrRemove(Keys.SNAP_BOOST_PEAK_HZ, s.peakRefreshRate)
            p.putOrRemove(Keys.SNAP_BOOST_MIN_HZ, s.minRefreshRate)
            p.putOrRemove(Keys.SNAP_BOOST_GAME_MODE, s.gameMode)
            p.putOrRemove(Keys.SNAP_BOOST_WIN_ANIM, s.windowAnimationScale)
            p.putOrRemove(Keys.SNAP_BOOST_TRANS_ANIM, s.transitionAnimationScale)
            p.putOrRemove(Keys.SNAP_BOOST_DUR_ANIM, s.animatorDurationScale)
            p.putOrRemove(Keys.SNAP_BOOST_TAP_DUR, s.tapDurationThreshold)
            p.putOrRemove(Keys.SNAP_BOOST_TOUCH_BLOCK, s.touchBlockingPeriod)
            p.putOrRemove(Keys.SNAP_BOOST_WIFI_SCAN, s.wifiScanAlwaysEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_WIFI_SAVE, s.wifiPowerSave)
            p.putOrRemove(Keys.SNAP_BOOST_DNS_MODE, s.privateDnsMode)
            p.putOrRemove(Keys.SNAP_BOOST_DNS_SPEC, s.privateDnsSpecifier)
            p.putOrRemove(Keys.SNAP_BOOST_HEADS_UP, s.headsUpNotificationsEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_BLE_SCAN, s.bleScanAlwaysEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_ABS_VOL, s.bluetoothDisableAbsoluteVolume)
            p.putOrRemove(Keys.SNAP_BOOST_VIVO_SPAT, s.vivoSpatializerMode)
            p.putOrRemove(Keys.SNAP_BOOST_AUDIO_PREF, s.audioPreferenceState)
            p.putOrRemove(Keys.SNAP_BOOST_A2DP_HD, s.a2dpHdCodecEnable)
            p.putOrRemoveBool(Keys.SNAP_BOOST_DOZE_WL, s.wasDeviceIdleWhitelisted)
            p.putOrRemove(Keys.SNAP_BOOST_STANDBY_BUCKET, s.standbyBucket)
            p.putOrRemove(Keys.SNAP_BOOST_MUTE_STREAMS, s.muteStreamsAffected)
            p.putOrRemove(Keys.SNAP_BOOST_SOUND_FX, s.soundEffectsEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_DTMF, s.dtmfTone)
            p.putOrRemove(Keys.SNAP_BOOST_LOCK_SOUND, s.lockscreenSoundsEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_HAPTIC, s.hapticFeedbackEnabled)
            p.putOrRemove(Keys.SNAP_BOOST_VIBRATE_TOUCH, s.vibrateOnTouch)
            p.putOrRemove(Keys.SNAP_BOOST_RESTRICTED_NET, s.restrictedNetworkingMode)
            p.putOrRemove(Keys.SNAP_BOOST_VM_SWAPPINESS, s.vmSwappiness)
            p.putOrRemove(Keys.SNAP_BOOST_VM_MIN_FREE, s.vmMinFreeKbytes)
        }
    }

    private fun readBoostSnapshot(p: Preferences): BoostSnapshot = BoostSnapshot(
        targetPackage = p[Keys.SNAP_BOOST_TARGET_PKG] ?: "",
        lowPower = p[Keys.SNAP_BOOST_LOW_POWER],
        peakRefreshRate = p[Keys.SNAP_BOOST_PEAK_HZ],
        minRefreshRate = p[Keys.SNAP_BOOST_MIN_HZ],
        gameMode = p[Keys.SNAP_BOOST_GAME_MODE],
        windowAnimationScale = p[Keys.SNAP_BOOST_WIN_ANIM],
        transitionAnimationScale = p[Keys.SNAP_BOOST_TRANS_ANIM],
        animatorDurationScale = p[Keys.SNAP_BOOST_DUR_ANIM],
        tapDurationThreshold = p[Keys.SNAP_BOOST_TAP_DUR],
        touchBlockingPeriod = p[Keys.SNAP_BOOST_TOUCH_BLOCK],
        wifiScanAlwaysEnabled = p[Keys.SNAP_BOOST_WIFI_SCAN],
        wifiPowerSave = p[Keys.SNAP_BOOST_WIFI_SAVE],
        privateDnsMode = p[Keys.SNAP_BOOST_DNS_MODE],
        privateDnsSpecifier = p[Keys.SNAP_BOOST_DNS_SPEC],
        headsUpNotificationsEnabled = p[Keys.SNAP_BOOST_HEADS_UP],
        bleScanAlwaysEnabled = p[Keys.SNAP_BOOST_BLE_SCAN],
        bluetoothDisableAbsoluteVolume = p[Keys.SNAP_BOOST_ABS_VOL],
        vivoSpatializerMode = p[Keys.SNAP_BOOST_VIVO_SPAT],
        audioPreferenceState = p[Keys.SNAP_BOOST_AUDIO_PREF],
        a2dpHdCodecEnable = p[Keys.SNAP_BOOST_A2DP_HD],
        wasDeviceIdleWhitelisted = p[Keys.SNAP_BOOST_DOZE_WL],
        standbyBucket = p[Keys.SNAP_BOOST_STANDBY_BUCKET],
        muteStreamsAffected = p[Keys.SNAP_BOOST_MUTE_STREAMS],
        soundEffectsEnabled = p[Keys.SNAP_BOOST_SOUND_FX],
        dtmfTone = p[Keys.SNAP_BOOST_DTMF],
        lockscreenSoundsEnabled = p[Keys.SNAP_BOOST_LOCK_SOUND],
        hapticFeedbackEnabled = p[Keys.SNAP_BOOST_HAPTIC],
        vibrateOnTouch = p[Keys.SNAP_BOOST_VIBRATE_TOUCH],
        restrictedNetworkingMode = p[Keys.SNAP_BOOST_RESTRICTED_NET],
        vmSwappiness = p[Keys.SNAP_BOOST_VM_SWAPPINESS],
        vmMinFreeKbytes = p[Keys.SNAP_BOOST_VM_MIN_FREE]
    )

    private suspend fun clearBoostSnapshot() {
        context.airForceDataStore.edit { p ->
            listOf(
                Keys.SNAP_BOOST_TARGET_PKG, Keys.SNAP_BOOST_LOW_POWER, Keys.SNAP_BOOST_PEAK_HZ,
                Keys.SNAP_BOOST_MIN_HZ, Keys.SNAP_BOOST_GAME_MODE, Keys.SNAP_BOOST_WIN_ANIM,
                Keys.SNAP_BOOST_TRANS_ANIM, Keys.SNAP_BOOST_DUR_ANIM, Keys.SNAP_BOOST_TAP_DUR,
                Keys.SNAP_BOOST_TOUCH_BLOCK, Keys.SNAP_BOOST_WIFI_SCAN, Keys.SNAP_BOOST_WIFI_SAVE,
                Keys.SNAP_BOOST_DNS_MODE, Keys.SNAP_BOOST_DNS_SPEC, Keys.SNAP_BOOST_HEADS_UP,
                Keys.SNAP_BOOST_BLE_SCAN, Keys.SNAP_BOOST_ABS_VOL, Keys.SNAP_BOOST_VIVO_SPAT,
                Keys.SNAP_BOOST_AUDIO_PREF, Keys.SNAP_BOOST_A2DP_HD, Keys.SNAP_BOOST_STANDBY_BUCKET,
                Keys.SNAP_BOOST_MUTE_STREAMS, Keys.SNAP_BOOST_SOUND_FX,
                Keys.SNAP_BOOST_DTMF, Keys.SNAP_BOOST_LOCK_SOUND, Keys.SNAP_BOOST_HAPTIC,
                Keys.SNAP_BOOST_VIBRATE_TOUCH, Keys.SNAP_BOOST_RESTRICTED_NET,
                Keys.SNAP_BOOST_VM_SWAPPINESS, Keys.SNAP_BOOST_VM_MIN_FREE
            ).forEach { p.remove(it) }
            p.remove(Keys.SNAP_BOOST_DOZE_WL)
        }
    }

    private suspend fun saveRadioSnapshot(s: RadioSnapshot) {
        context.airForceDataStore.edit { p ->
            p.putOrRemoveBool(Keys.SNAP_RADIO_DATA_ON, s.mobileDataOn)
            p.putOrRemoveBool(Keys.SNAP_RADIO_WIFI_ON, s.wifiOn)
            p[Keys.SNAP_RADIO_WIFI_PRESERVED] = s.wifiWasPreserved
            p.putOrRemoveBool(Keys.SNAP_RADIO_BT_ON, s.bluetoothOn)
            p[Keys.SNAP_RADIO_BT_KEPT] = s.btWasKeptOn
            p.putOrRemoveBool(Keys.SNAP_RADIO_NFC_ON, s.nfcOn)
            p.putOrRemove(Keys.SNAP_RADIO_LOC_MODE, s.locationMode)
            p.putOrRemove(Keys.SNAP_RADIO_LOC_KILL, s.locationGlobalKillSwitch)
            p.putOrRemove(Keys.SNAP_RADIO_WIFI_SCAN, s.wifiScanAlwaysEnabled)
            p.putOrRemove(Keys.SNAP_RADIO_WIFI_WAKEUP, s.wifiWakeupEnabled)
            p.putOrRemove(Keys.SNAP_RADIO_BLE_SCAN, s.bleScanAlwaysEnabled)
            p.putOrRemove(Keys.SNAP_RADIO_ABS_VOL, s.bluetoothDisableAbsoluteVolume)
        }
    }

    private fun readRadioSnapshot(p: Preferences): RadioSnapshot = RadioSnapshot(
        mobileDataOn = p[Keys.SNAP_RADIO_DATA_ON],
        wifiOn = p[Keys.SNAP_RADIO_WIFI_ON],
        wifiWasPreserved = p[Keys.SNAP_RADIO_WIFI_PRESERVED] ?: false,
        bluetoothOn = p[Keys.SNAP_RADIO_BT_ON],
        btWasKeptOn = p[Keys.SNAP_RADIO_BT_KEPT] ?: false,
        nfcOn = p[Keys.SNAP_RADIO_NFC_ON],
        locationMode = p[Keys.SNAP_RADIO_LOC_MODE],
        locationGlobalKillSwitch = p[Keys.SNAP_RADIO_LOC_KILL],
        wifiScanAlwaysEnabled = p[Keys.SNAP_RADIO_WIFI_SCAN],
        wifiWakeupEnabled = p[Keys.SNAP_RADIO_WIFI_WAKEUP],
        bleScanAlwaysEnabled = p[Keys.SNAP_RADIO_BLE_SCAN],
        bluetoothDisableAbsoluteVolume = p[Keys.SNAP_RADIO_ABS_VOL]
    )

    private suspend fun clearRadioSnapshot() {
        context.airForceDataStore.edit { p ->
            listOf(
                Keys.SNAP_RADIO_DATA_ON, Keys.SNAP_RADIO_WIFI_ON, Keys.SNAP_RADIO_WIFI_PRESERVED,
                Keys.SNAP_RADIO_BT_ON, Keys.SNAP_RADIO_BT_KEPT, Keys.SNAP_RADIO_NFC_ON
            ).forEach { p.remove(it) }
            listOf(
                Keys.SNAP_RADIO_LOC_MODE, Keys.SNAP_RADIO_LOC_KILL, Keys.SNAP_RADIO_WIFI_SCAN,
                Keys.SNAP_RADIO_WIFI_WAKEUP, Keys.SNAP_RADIO_BLE_SCAN, Keys.SNAP_RADIO_ABS_VOL
            ).forEach { p.remove(it) }
        }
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
        val CLOUDFLARE_DNS = booleanPreferencesKey("cloudflare_private_dns")
        val BLOCK_HEADS_UP = booleanPreferencesKey("block_heads_up")
        val BT_AUDIO_OPTIMIZE = booleanPreferencesKey("bt_audio_optimize")
        val DOZE_WHITELIST = booleanPreferencesKey("doze_whitelist")
        val FREEZE_CPU_HOGS = booleanPreferencesKey("freeze_cpu_hogs")
        val AUDIO_HAL_FIX = booleanPreferencesKey("audio_hal_fix")
        val RAM_CLEANUP = booleanPreferencesKey("ram_cleanup")
        val ROOT_VM_TWEAKS = booleanPreferencesKey("root_vm_tweaks")
        val AUTO_RADIO_OFF = booleanPreferencesKey("auto_radio_off")
        val COOLDOWN_BATTERY_SAVER = booleanPreferencesKey("cooldown_battery_saver")

        val BOOST_DIRTY = booleanPreferencesKey("boost_dirty")
        val RADIO_OFF_DIRTY = booleanPreferencesKey("radio_off_dirty")

        val SNAP_BOOST_TARGET_PKG = stringPreferencesKey("snap_boost_target_pkg")
        val SNAP_BOOST_LOW_POWER = stringPreferencesKey("snap_boost_low_power")
        val SNAP_BOOST_PEAK_HZ = stringPreferencesKey("snap_boost_peak_hz")
        val SNAP_BOOST_MIN_HZ = stringPreferencesKey("snap_boost_min_hz")
        val SNAP_BOOST_GAME_MODE = stringPreferencesKey("snap_boost_game_mode")
        val SNAP_BOOST_WIN_ANIM = stringPreferencesKey("snap_boost_win_anim")
        val SNAP_BOOST_TRANS_ANIM = stringPreferencesKey("snap_boost_trans_anim")
        val SNAP_BOOST_DUR_ANIM = stringPreferencesKey("snap_boost_dur_anim")
        val SNAP_BOOST_TAP_DUR = stringPreferencesKey("snap_boost_tap_dur")
        val SNAP_BOOST_TOUCH_BLOCK = stringPreferencesKey("snap_boost_touch_block")
        val SNAP_BOOST_WIFI_SCAN = stringPreferencesKey("snap_boost_wifi_scan")
        val SNAP_BOOST_WIFI_SAVE = stringPreferencesKey("snap_boost_wifi_save")
        val SNAP_BOOST_DNS_MODE = stringPreferencesKey("snap_boost_dns_mode")
        val SNAP_BOOST_DNS_SPEC = stringPreferencesKey("snap_boost_dns_spec")
        val SNAP_BOOST_HEADS_UP = stringPreferencesKey("snap_boost_heads_up")
        val SNAP_BOOST_BLE_SCAN = stringPreferencesKey("snap_boost_ble_scan")
        val SNAP_BOOST_ABS_VOL = stringPreferencesKey("snap_boost_abs_vol")
        val SNAP_BOOST_VIVO_SPAT = stringPreferencesKey("snap_boost_vivo_spat")
        val SNAP_BOOST_AUDIO_PREF = stringPreferencesKey("snap_boost_audio_pref")
        val SNAP_BOOST_A2DP_HD = stringPreferencesKey("snap_boost_a2dp_hd")
        val SNAP_BOOST_DOZE_WL = booleanPreferencesKey("snap_boost_doze_wl")
        val SNAP_BOOST_STANDBY_BUCKET = stringPreferencesKey("snap_boost_standby_bucket")
        val SNAP_BOOST_MUTE_STREAMS = stringPreferencesKey("snap_boost_mute_streams")
        val SNAP_BOOST_SOUND_FX = stringPreferencesKey("snap_boost_sound_fx")
        val SNAP_BOOST_DTMF = stringPreferencesKey("snap_boost_dtmf")
        val SNAP_BOOST_LOCK_SOUND = stringPreferencesKey("snap_boost_lock_sound")
        val SNAP_BOOST_HAPTIC = stringPreferencesKey("snap_boost_haptic")
        val SNAP_BOOST_VIBRATE_TOUCH = stringPreferencesKey("snap_boost_vibrate_touch")
        val SNAP_BOOST_RESTRICTED_NET = stringPreferencesKey("snap_boost_restricted_net")
        val SNAP_BOOST_VM_SWAPPINESS = stringPreferencesKey("snap_boost_vm_swappiness")
        val SNAP_BOOST_VM_MIN_FREE = stringPreferencesKey("snap_boost_vm_min_free")

        val SNAP_RADIO_DATA_ON = booleanPreferencesKey("snap_radio_data_on")
        val SNAP_RADIO_WIFI_ON = booleanPreferencesKey("snap_radio_wifi_on")
        val SNAP_RADIO_WIFI_PRESERVED = booleanPreferencesKey("snap_radio_wifi_preserved")
        val SNAP_RADIO_BT_ON = booleanPreferencesKey("snap_radio_bt_on")
        val SNAP_RADIO_BT_KEPT = booleanPreferencesKey("snap_radio_bt_kept")
        val SNAP_RADIO_NFC_ON = booleanPreferencesKey("snap_radio_nfc_on")
        val SNAP_RADIO_LOC_MODE = stringPreferencesKey("snap_radio_loc_mode")
        val SNAP_RADIO_LOC_KILL = stringPreferencesKey("snap_radio_loc_kill")
        val SNAP_RADIO_WIFI_SCAN = stringPreferencesKey("snap_radio_wifi_scan")
        val SNAP_RADIO_WIFI_WAKEUP = stringPreferencesKey("snap_radio_wifi_wakeup")
        val SNAP_RADIO_BLE_SCAN = stringPreferencesKey("snap_radio_ble_scan")
        val SNAP_RADIO_ABS_VOL = stringPreferencesKey("snap_radio_abs_vol")
    }
}
