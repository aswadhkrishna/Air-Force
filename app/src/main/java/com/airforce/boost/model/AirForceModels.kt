package com.airforce.boost.model

enum class ExecutionMode(val label: String, val subtitle: String) {
    AUTO("Auto", "ADB -> Shizuku -> Root -> Local"),
    ADB("Direct ADB", "Built-in Wireless/TCP ADB (UID 2000)"),
    SHIZUKU("Shizuku", "Shizuku service (UID 2000, non-root)"),
    ROOT("Root (su)", "Full kernel sysctl (UID 0)"),
    LOCAL_FALLBACK("Local", "Standard app shell (limited)")
}

enum class ExecutionBackend(val label: String) {
    ADB("Direct ADB (UID 2000)"),
    SHIZUKU("Shizuku (UID 2000)"),
    ROOT("Root (UID 0)"),
    LOCAL("Local Shell (Unprivileged)")
}

data class AdbConnectionState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val isPairing: Boolean = false,
    val isPaired: Boolean = false,
    val pairedEndpoint: String = "",
    val isScanningMdns: Boolean = false,
    val connectedHost: String = "",
    val connectedPort: Int = -1,
    val shellUid: Int = -1,
    val discoveredHost: String = "",
    val discoveredPairingPort: Int? = null,
    val discoveredConnectPort: Int? = null,
    val discoveredConnectTransport: String = "",
    val statusMessage: String = "ADB not connected",
    val lastError: String? = null
)

data class PrivilegeState(
    val adbConnected: Boolean = false,
    val adbUid: Int = -1,
    val adbEndpoint: String = "",
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val shizukuServiceBound: Boolean = false,
    val shizukuUid: Int = -1,
    val rootAvailable: Boolean = false,
    val preferredMode: ExecutionMode = ExecutionMode.AUTO
) {
    val activeBackend: ExecutionBackend
        get() = when (preferredMode) {
            ExecutionMode.ADB -> if (adbConnected) ExecutionBackend.ADB else ExecutionBackend.LOCAL
            ExecutionMode.SHIZUKU -> if (shizukuServiceBound) ExecutionBackend.SHIZUKU else ExecutionBackend.LOCAL
            ExecutionMode.ROOT -> if (rootAvailable) ExecutionBackend.ROOT else ExecutionBackend.LOCAL
            ExecutionMode.LOCAL_FALLBACK -> ExecutionBackend.LOCAL
            ExecutionMode.AUTO -> when {
                adbConnected -> ExecutionBackend.ADB
                shizukuServiceBound -> ExecutionBackend.SHIZUKU
                rootAvailable -> ExecutionBackend.ROOT
                else -> ExecutionBackend.LOCAL
            }
        }

    val isPrivileged: Boolean
        get() = activeBackend != ExecutionBackend.LOCAL

    val isRootBackend: Boolean
        get() = activeBackend == ExecutionBackend.ROOT
}

data class OperationStatus(
    val isError: Boolean,
    val isPartial: Boolean = false,
    val title: String,
    val details: String,
    val timestamp: String
)

data class GameTarget(
    val label: String,
    val packageName: String,
    val launchActivity: String? = null
) {
    companion object {
        val PRESETS = listOf(
            GameTarget("BGMI Air / Lite", "com.krafton.bgmilite", "com.epicgames.ue4.SplashActivity"),
            GameTarget("BGMI India", "com.pubg.imobile", "com.epicgames.ue4.SplashActivity"),
            GameTarget("PUBG Global", "com.tencent.ig", "com.epicgames.ue4.SplashActivity"),
            GameTarget("PUBG KR", "com.pubg.krmobile", "com.epicgames.ue4.SplashActivity")
        )
    }
}

data class BoostConfig(
    val targetPackage: String = "com.krafton.bgmilite",
    val targetActivity: String = "com.epicgames.ue4.SplashActivity",
    val refreshRateHz: Float = 60f,
    val downscaleFactor: Float = 0.65f,
    val targetFps: Int = 60,
    val lockRefreshRate: Boolean = true,
    val gameModeDownscale: Boolean = true,
    val zeroLatencyTouch: Boolean = true,
    val networkDnsFix: Boolean = true,
    val blockHeadsUp: Boolean = true,
    val btAudioOptimize: Boolean = true,
    val dozeWhitelist: Boolean = true,
    val surfaceFlingerTweaks: Boolean = true,
    val freezeCpuHogs: Boolean = true,
    val audioHalFix: Boolean = true,
    val ramCleanup: Boolean = true,
    val autoRadioOffOnBoost: Boolean = true,
    val coolDownBatterySaver: Boolean = true
)

data class BoostSnapshot(
    val targetPackage: String = "",
    val lowPower: String? = null,
    val peakRefreshRate: String? = null,
    val minRefreshRate: String? = null,
    val gameMode: String? = null,
    val windowAnimationScale: String? = null,
    val transitionAnimationScale: String? = null,
    val animatorDurationScale: String? = null,
    val tapDurationThreshold: String? = null,
    val touchBlockingPeriod: String? = null,
    val wifiScanAlwaysEnabled: String? = null,
    val wifiPowerSave: String? = null,
    val privateDnsMode: String? = null,
    val privateDnsSpecifier: String? = null,
    val headsUpNotificationsEnabled: String? = null,
    val bleScanAlwaysEnabled: String? = null,
    val bluetoothDisableAbsoluteVolume: String? = null,
    val vivoSpatializerMode: String? = null,
    val audioPreferenceState: String? = null,
    val a2dpHdCodecEnable: String? = null,
    val wasDeviceIdleWhitelisted: Boolean? = null,
    val standbyBucket: String? = null,
    val debugSfLatchUnsignaled: String? = null,
    val debugSfHw: String? = null,
    val debugEnabletr: String? = null,
    val muteStreamsAffected: String? = null,
    val soundEffectsEnabled: String? = null,
    val dtmfTone: String? = null,
    val lockscreenSoundsEnabled: String? = null,
    val hapticFeedbackEnabled: String? = null,
    val vibrateOnTouch: String? = null,
    val cachedAppsFreezer: String? = null,
    val restrictedNetworkingMode: String? = null,
    val vmSwappiness: String? = null,
    val vmMinFreeKbytes: String? = null
) {
    companion object {
        const val UNSET = "__AF_UNSET__"
    }
}

data class RadioSnapshot(
    val mobileDataOn: Boolean? = null,
    val wifiOn: Boolean? = null,
    val wifiWasPreserved: Boolean = false,
    val bluetoothOn: Boolean? = null,
    val btWasKeptOn: Boolean = false,
    val nfcOn: Boolean? = null,
    val locationMode: String? = null,
    val locationGlobalKillSwitch: String? = null,
    val wifiScanAlwaysEnabled: String? = null,
    val wifiWakeupEnabled: String? = null,
    val bleScanAlwaysEnabled: String? = null,
    val bluetoothDisableAbsoluteVolume: String? = null,
    val preferredNetworkMode: String? = null,
    val cdsMode: String? = null,
    val alwaysOnVpnLockdown: String? = null,
    val wifiP2pPendingFactoryReset: String? = null
)

data class DirtyRestoreState(
    val boostDirty: Boolean = false,
    val radioOffDirty: Boolean = false,
    val showBanner: Boolean = false
)

data class RadioStatus(
    val mobileDataOn: Boolean = true,
    val wifiOn: Boolean = false,
    val bluetoothOn: Boolean = false,
    val locationOn: Boolean = false,
    val btDeviceName: String? = null,
    val btConnected: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val probeErrors: List<String> = emptyList()
)

data class CpuHogProcess(
    val name: String,
    val cpuPercent: Float
)

data class TelemetrySnapshot(
    val timestamp: String = "--:--:--",
    val batteryLevel: Int = -1,
    val batteryTempC: Float? = null,
    val cpuTempC: Float? = null,
    val skinTempC: Float? = null,
    val thermalLevel: Int = -1,
    val thermalLabel: String = "Unknown",
    val cpuFreqsKhz: List<Long> = emptyList(),
    val cpuMaxFreqKhz: Long? = null,
    val cpuThrottled: Boolean = false,
    val gpuLoad: String = "N/A",
    val gpuFreq: String = "N/A",
    val freeRamMb: Int = -1,
    val gamePssKb: Int? = null,
    val pingMs: Float? = null,
    val totalFrames: Int? = null,
    val jankyFrames: Int? = null,
    val slowUiFrames: Int? = null,
    val slowBitmaps: Int? = null,
    val btDeviceLabel: String = "Checking...",
    val audioOutput: String = "Phone Speaker",
    val gameMode: String = "unknown",
    val topCpuHogs: List<CpuHogProcess> = emptyList(),
    val activeWakelocks: List<String> = emptyList(),
    val probeErrors: List<String> = emptyList()
)

enum class FindingSeverity { CRITICAL, WARNING, INFO }

data class DiagnosticFinding(
    val severity: FindingSeverity,
    val category: String,
    val summary: String,
    val recommendation: String
)

data class DiagnosticReport(
    val totalSnapshots: Int,
    val throttleCount: Int,
    val highTempCount: Int,
    val highPingCount: Int,
    val highJankCount: Int,
    val topHogName: String?,
    val findings: List<DiagnosticFinding>
)

enum class LogLevel { INFO, SUCCESS, WARN, ERROR }

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val tag: String,
    val level: LogLevel,
    val message: String
)

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combinedOutput: String
        get() = listOf(stdout.trim(), stderr.trim()).filter { it.isNotEmpty() }.joinToString("\n")
}
