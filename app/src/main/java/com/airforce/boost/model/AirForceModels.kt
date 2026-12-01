package com.airforce.boost.model

enum class ExecutionMode(val label: String, val subtitle: String) {
    AUTO("Auto", "Shizuku -> Root -> Local"),
    SHIZUKU("Shizuku", "ADB-level (UID 2000, non-root)"),
    ROOT("Root (su)", "Full kernel sysctl (UID 0)"),
    LOCAL_FALLBACK("Local", "Standard app shell (limited)")
}

enum class ExecutionBackend(val label: String) {
    SHIZUKU("Shizuku (UID 2000)"),
    ROOT("Root (UID 0)"),
    LOCAL("Local Shell (Unprivileged)")
}

data class PrivilegeState(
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
            ExecutionMode.SHIZUKU -> if (shizukuServiceBound) ExecutionBackend.SHIZUKU else ExecutionBackend.LOCAL
            ExecutionMode.ROOT -> if (rootAvailable) ExecutionBackend.ROOT else ExecutionBackend.LOCAL
            ExecutionMode.LOCAL_FALLBACK -> ExecutionBackend.LOCAL
            ExecutionMode.AUTO -> when {
                shizukuServiceBound -> ExecutionBackend.SHIZUKU
                rootAvailable -> ExecutionBackend.ROOT
                else -> ExecutionBackend.LOCAL
            }
        }

    val isPrivileged: Boolean
        get() = activeBackend != ExecutionBackend.LOCAL
}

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

data class RadioStatus(
    val mobileDataOn: Boolean = true,
    val wifiOn: Boolean = false,
    val bluetoothOn: Boolean = false,
    val locationOn: Boolean = false,
    val btDeviceName: String? = null,
    val btConnected: Boolean = false,
    val lastUpdatedMs: Long = 0L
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
    val activeWakelocks: List<String> = emptyList()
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
