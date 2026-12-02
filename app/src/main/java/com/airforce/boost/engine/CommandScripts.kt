package com.airforce.boost.engine

import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.BoostSnapshot
import com.airforce.boost.model.BtConnectionDetection
import com.airforce.boost.model.CpuHogProcess
import com.airforce.boost.model.DiagnosticFinding
import com.airforce.boost.model.DiagnosticReport
import com.airforce.boost.model.FindingSeverity
import com.airforce.boost.model.RadioSnapshot
import com.airforce.boost.model.RadioStatus
import com.airforce.boost.model.ShellResult
import com.airforce.boost.model.TelemetrySnapshot
import java.util.Locale

data class CommandStep(
    val label: String,
    val command: String
)

object TelemetryThresholds {
    const val CPU_HIGH_TEMP_C = 75f
    const val CPU_WARM_TEMP_C = 65f
    const val SKIN_HIGH_TEMP_C = 45f
    const val SKIN_WARM_TEMP_C = 42f
    const val HIGH_PING_MS = 80f
    const val HIGH_UI_JANK_FRAMES = 10
    const val CPU_THROTTLE_CAP_RATIO_PCT = 90L
    const val LIGHT_PROBE_INTERVAL_MS = 5_000L
    const val HEAVY_PROBE_INTERVAL_MS = 30_000L
    const val PING_TIMEOUT_MS = 1_500L
    const val PING_HOST = "8.8.8.8"
}

enum class ThermalSensorType(val mType: Int, val sensorName: String) {
    CPU(0, "CPU"),
    GPU(1, "GPU"),
    BATTERY(2, "BATTERY"),
    SKIN(3, "SKIN");

    companion object {
        fun fromNameOrNull(name: String): ThermalSensorType? = when (name.trim().uppercase(Locale.US)) {
            "CPU" -> CPU
            "GPU" -> GPU
            "BATTERY", "BAT" -> BATTERY
            "SKIN" -> SKIN
            else -> null
        }
    }
}

object CommandScripts {

    val GPU_LOAD_SYSFS_PATHS = listOf(
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/gpubusy",
        "/sys/kernel/gpu/gpu_busy",
        "/sys/class/devfreq/13000000.mali/load",
        "/sys/devices/platform/13000000.mali/utilization",
        "/sys/class/misc/mali0/device/utilization"
    )

    val GPU_FREQ_SYSFS_PATHS = listOf(
        "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
        "/sys/class/kgsl/kgsl-3d0/gpuclk",
        "/sys/kernel/gpu/gpu_clock",
        "/sys/class/devfreq/13000000.mali/cur_freq"
    )

    val CPU_HOG_PACKAGES_ON = listOf(
        "com.google.android.youtube",
        "com.instagram.android",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.facebook.services",
        "com.whatsapp",
        "com.google.android.apps.photos"
    )

    val CPU_HOG_PACKAGES_OFF = listOf(
        "com.google.android.youtube",
        "com.instagram.android",
        "com.facebook.katana",
        "com.facebook.lite"
    )

    fun sanitizeIdentifier(raw: String, fallback: String): String {
        val cleaned = raw.trim().filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '$' }
        return cleaned.ifEmpty { fallback }
    }

    fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    fun buildBoostOnSteps(config: BoostConfig, isRoot: Boolean): List<CommandStep> {
        val pkg = sanitizeIdentifier(config.targetPackage, "com.krafton.bgmilite")
        val qPkg = shellQuote(pkg)
        val steps = mutableListOf<CommandStep>()

        steps += CommandStep(
            "Disable Low Power throttling",
            "settings put global low_power 0"
        )

        if (config.lockRefreshRate) {
            val hz = String.format(Locale.US, "%.1f", config.refreshRateHz)
            steps += CommandStep(
                "Lock peak refresh rate to ${config.refreshRateHz.toInt()}Hz",
                "settings put system peak_refresh_rate $hz"
            )
            steps += CommandStep(
                "Lock min refresh rate to ${config.refreshRateHz.toInt()}Hz",
                "settings put system min_refresh_rate $hz"
            )
        }

        if (config.gameModeDownscale) {
            val scale = String.format(Locale.US, "%.2f", config.downscaleFactor)
            steps += CommandStep(
                "Set ${scale}x downscale & ${config.targetFps} FPS intervention",
                "cmd game set --downscale $scale --fps ${config.targetFps} $qPkg"
            )
            steps += CommandStep(
                "Activate custom game mode for $pkg",
                "cmd game mode custom $qPkg"
            )
        }

        if (config.zeroLatencyTouch) {
            steps += CommandStep("Set window animation scale to 0.0x", "settings put global window_animation_scale 0.0")
            steps += CommandStep("Set transition animation scale to 0.0x", "settings put global transition_animation_scale 0.0")
            steps += CommandStep("Set animator duration scale to 0.0x", "settings put global animator_duration_scale 0.0")
            steps += CommandStep("Set tap duration threshold to 0", "settings put secure tap_duration_threshold 0")
            steps += CommandStep("Set touch blocking period to 0", "settings put secure touch_blocking_period 0")
        }

        if (config.networkDnsFix) {
            steps += CommandStep("Disable WiFi background scan", "settings put global wifi_scan_always_enabled 0")
            steps += CommandStep("Disable WiFi power save", "settings put global wifi_power_save 0")
        }

        if (config.cloudflarePrivateDns) {
            steps += CommandStep(
                "Set 1.1.1.1 Cloudflare Private DNS",
                "settings put global private_dns_specifier one.one.one.one && settings put global private_dns_mode hostname"
            )
        }

        if (config.blockHeadsUp) {
            steps += CommandStep(
                "Block heads-up notification popups",
                "settings put global heads_up_notifications_enabled 0"
            )
        }

        if (config.btAudioOptimize) {
            steps += CommandStep("Disable BLE background scan", "settings put global ble_scan_always_enabled 0")
            steps += CommandStep("Disable BT absolute volume override", "settings put global bluetooth_disable_absolute_volume 0")
            steps += CommandStep("Disable Vivo audio spatializer", "settings put secure vivo_spatializer_mode 0")
            steps += CommandStep("Disable audio preference state", "settings put system audio_preference_state false")
            steps += CommandStep("Enable A2DP HD codec list for BT", "settings put global is_a2dp_hd_codec_list_enable_for_bt 1")
        }

        if (config.dozeWhitelist) {
            steps += CommandStep(
                "Whitelist $pkg from Doze",
                "dumpsys deviceidle whitelist ${shellQuote("+$pkg")}"
            )
            steps += CommandStep(
                "Lock $pkg to active standby bucket",
                "am set-standby-bucket $qPkg active"
            )
        }

        if (config.freezeCpuHogs) {
            steps += CommandStep("Trim GMS core background worker", "am kill com.google.android.gms")
            steps += CommandStep("Trim GMS unstable worker", "am kill com.google.android.gms.unstable")
            steps += CommandStep("Trim GMS persistent worker", "am kill com.google.android.gms.persistent")
            steps += CommandStep("Force-stop Google App", "am force-stop com.google.android.googlequicksearchbox")
            CPU_HOG_PACKAGES_ON.forEach { hogPkg ->
                steps += CommandStep("Kill background hog $hogPkg", "am kill ${shellQuote(hogPkg)}")
            }
        }

        if (config.audioHalFix) {
            steps += CommandStep("Disable mute_streams_affected", "settings put system mute_streams_affected 0")
            steps += CommandStep("Disable touch sound effects", "settings put system sound_effects_enabled 0")
            steps += CommandStep("Disable DTMF dial tones", "settings put system dtmf_tone 0")
            steps += CommandStep("Disable lockscreen sounds", "settings put system lockscreen_sounds_enabled 0")
            steps += CommandStep("Disable haptic feedback", "settings put system haptic_feedback_enabled 0")
            steps += CommandStep("Disable vibrate on touch", "settings put system vibrate_on_touch 0")
        }

        if (config.ramCleanup) {
            steps += CommandStep("Enable cached-apps freezer", "settings put global cached_apps_freezer enabled")
            steps += CommandStep("Disable restricted networking mode", "settings put global restricted_networking_mode 0")
            steps += CommandStep("Trim 512MB app caches", "pm trim-caches 512M")
        }

        if (isRoot && config.rootVmTweaks) {
            steps += CommandStep("Set kernel min_free_kbytes=8192 (root)", "echo 8192 > /proc/sys/vm/min_free_kbytes")
            steps += CommandStep("Set kernel swappiness=20 (root)", "echo 20 > /proc/sys/vm/swappiness")
        }

        return steps
    }

    private fun buildRestoreSettingStep(
        label: String,
        namespace: String,
        key: String,
        saved: String?
    ): CommandStep? {
        if (saved == null) return null
        val cmd = if (saved == BoostSnapshot.UNSET) {
            "settings delete $namespace $key"
        } else {
            "settings put $namespace $key ${shellQuote(saved)}"
        }
        return CommandStep(label, cmd)
    }

    fun buildBoostOffSteps(
        config: BoostConfig,
        isRoot: Boolean,
        snapshot: BoostSnapshot = BoostSnapshot()
    ): List<CommandStep> {
        val pkg = sanitizeIdentifier(snapshot.targetPackage.ifBlank { config.targetPackage }, "com.krafton.bgmilite")
        val qPkg = shellQuote(pkg)
        val steps = mutableListOf<CommandStep>()

        CPU_HOG_PACKAGES_OFF.forEach { hogPkg ->
            steps += CommandStep("Trim background app $hogPkg", "am kill ${shellQuote(hogPkg)}")
        }

        if (isRoot) {
            snapshot.vmSwappiness?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET && it.all(Char::isDigit) }?.let {
                steps += CommandStep("Restore kernel swappiness=$it (root)", "echo $it > /proc/sys/vm/swappiness")
            }
            snapshot.vmMinFreeKbytes?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET && it.all(Char::isDigit) }?.let {
                steps += CommandStep("Restore kernel min_free_kbytes=$it (root)", "echo $it > /proc/sys/vm/min_free_kbytes")
            }
        }

        listOfNotNull(
            buildRestoreSettingStep("Restore mute_streams_affected", "system", "mute_streams_affected", snapshot.muteStreamsAffected),
            buildRestoreSettingStep("Restore sound_effects_enabled", "system", "sound_effects_enabled", snapshot.soundEffectsEnabled),
            buildRestoreSettingStep("Restore dtmf_tone", "system", "dtmf_tone", snapshot.dtmfTone),
            buildRestoreSettingStep("Restore lockscreen_sounds_enabled", "system", "lockscreen_sounds_enabled", snapshot.lockscreenSoundsEnabled),
            buildRestoreSettingStep("Restore haptic_feedback_enabled", "system", "haptic_feedback_enabled", snapshot.hapticFeedbackEnabled),
            buildRestoreSettingStep("Restore vibrate_on_touch", "system", "vibrate_on_touch", snapshot.vibrateOnTouch)
        ).forEach { steps += it }

        if (config.coolDownBatterySaver) {
            steps += CommandStep(
                "Engage Battery Saver for rapid thermal cool-down",
                "settings put global low_power 1"
            )
        } else {
            buildRestoreSettingStep("Restore saved Low Power mode", "global", "low_power", snapshot.lowPower)?.let {
                steps += it
            }
        }

        buildRestoreSettingStep("Restore peak_refresh_rate", "system", "peak_refresh_rate", snapshot.peakRefreshRate)?.let {
            steps += it
        }
        buildRestoreSettingStep("Restore min_refresh_rate", "system", "min_refresh_rate", snapshot.minRefreshRate)?.let {
            steps += it
        }
        if (snapshot.gameMode != null) {
            steps += CommandStep("Reset game mode interventions for $pkg", "cmd game reset $qPkg")
            if (snapshot.gameMode in setOf("standard", "performance", "battery", "custom")) {
                steps += CommandStep(
                    "Restore game mode (${snapshot.gameMode}) for $pkg",
                    "cmd game mode ${shellQuote(snapshot.gameMode)} $qPkg"
                )
            }
        }

        listOfNotNull(
            buildRestoreSettingStep("Restore window_animation_scale", "global", "window_animation_scale", snapshot.windowAnimationScale),
            buildRestoreSettingStep("Restore transition_animation_scale", "global", "transition_animation_scale", snapshot.transitionAnimationScale),
            buildRestoreSettingStep("Restore animator_duration_scale", "global", "animator_duration_scale", snapshot.animatorDurationScale),
            buildRestoreSettingStep("Restore tap_duration_threshold", "secure", "tap_duration_threshold", snapshot.tapDurationThreshold),
            buildRestoreSettingStep("Restore touch_blocking_period", "secure", "touch_blocking_period", snapshot.touchBlockingPeriod),
            buildRestoreSettingStep("Restore wifi_scan_always_enabled", "global", "wifi_scan_always_enabled", snapshot.wifiScanAlwaysEnabled),
            buildRestoreSettingStep("Restore wifi_power_save", "global", "wifi_power_save", snapshot.wifiPowerSave),
            buildRestoreSettingStep("Restore private_dns_specifier", "global", "private_dns_specifier", snapshot.privateDnsSpecifier),
            buildRestoreSettingStep("Restore private_dns_mode", "global", "private_dns_mode", snapshot.privateDnsMode),
            buildRestoreSettingStep("Restore heads_up_notifications_enabled", "global", "heads_up_notifications_enabled", snapshot.headsUpNotificationsEnabled),
            buildRestoreSettingStep("Restore ble_scan_always_enabled", "global", "ble_scan_always_enabled", snapshot.bleScanAlwaysEnabled),
            buildRestoreSettingStep("Restore bluetooth_disable_absolute_volume", "global", "bluetooth_disable_absolute_volume", snapshot.bluetoothDisableAbsoluteVolume),
            buildRestoreSettingStep("Restore vivo_spatializer_mode", "secure", "vivo_spatializer_mode", snapshot.vivoSpatializerMode),
            buildRestoreSettingStep("Restore audio_preference_state", "system", "audio_preference_state", snapshot.audioPreferenceState),
            buildRestoreSettingStep("Restore is_a2dp_hd_codec_list_enable_for_bt", "global", "is_a2dp_hd_codec_list_enable_for_bt", snapshot.a2dpHdCodecEnable),
            buildRestoreSettingStep("Restore cached_apps_freezer", "global", "cached_apps_freezer", snapshot.cachedAppsFreezer),
            buildRestoreSettingStep("Restore restricted_networking_mode", "global", "restricted_networking_mode", snapshot.restrictedNetworkingMode)
        ).forEach { steps += it }

        if (snapshot.wasDeviceIdleWhitelisted == false) {
            steps += CommandStep(
                "Remove $pkg from Doze whitelist",
                "dumpsys deviceidle whitelist ${shellQuote("-$pkg")}"
            )
        }
        snapshot.standbyBucket?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET }?.let { bucket ->
            steps += CommandStep(
                "Restore standby bucket ($bucket) for $pkg",
                "am set-standby-bucket $qPkg ${shellQuote(bucket)}"
            )
        }

        return steps
    }

    fun buildRadioOffOnSteps(
        btConnected: Boolean,
        preserveWifi: Boolean = false,
        mobileDataOn: Boolean = true,
        btDetection: BtConnectionDetection = if (btConnected) BtConnectionDetection.CONNECTED else BtConnectionDetection.DISCONNECTED,
        bluetoothOn: Boolean = true
    ): List<CommandStep> {
        val steps = mutableListOf<CommandStep>()

        if (mobileDataOn) {
            steps += CommandStep(
                "Keep Mobile Data ON explicitly",
                "svc data enable && settings put global mobile_data 1"
            )
        }

        if (preserveWifi) {
            steps += CommandStep("Disable WiFi background scan (keep WiFi ON)", "settings put global wifi_scan_always_enabled 0")
            steps += CommandStep("Disable WiFi wakeup", "settings put global wifi_wakeup_enabled 0")
        } else {
            steps += CommandStep("Turn WiFi OFF", "svc wifi disable && settings put global wifi_on 0")
            steps += CommandStep("Disable WiFi background scan", "settings put global wifi_scan_always_enabled 0")
            steps += CommandStep("Disable WiFi wakeup", "settings put global wifi_wakeup_enabled 0")
        }

        if (bluetoothOn) {
            if (btDetection == BtConnectionDetection.DISCONNECTED && !btConnected) {
                steps += CommandStep("Bluetooth OFF (clearly disconnected)", "svc bluetooth disable && settings put global bluetooth_on 0")
            } else {
                steps += CommandStep("Disable BLE background scan (keep BT ON)", "settings put global ble_scan_always_enabled 0")
                steps += CommandStep("Disable BT absolute volume override", "settings put global bluetooth_disable_absolute_volume 0")
            }
        }

        steps += CommandStep("Turn NFC OFF", "svc nfc disable")
        steps += CommandStep("Disable Location mode", "settings put secure location_mode 0")
        steps += CommandStep("Enable location global kill switch", "settings put global location_global_kill_switch 1")

        return steps
    }

    fun buildRadioOffOffSteps(snapshot: RadioSnapshot = RadioSnapshot()): List<CommandStep> {
        val steps = mutableListOf<CommandStep>()

        if (snapshot.wifiOn == true && !snapshot.wifiWasPreserved) {
            steps += CommandStep("Restore WiFi ON", "svc wifi enable && settings put global wifi_on 1")
        }
        buildRestoreSettingStep("Restore wifi_scan_always_enabled", "global", "wifi_scan_always_enabled", snapshot.wifiScanAlwaysEnabled)?.let {
            steps += it
        }
        buildRestoreSettingStep("Restore wifi_wakeup_enabled", "global", "wifi_wakeup_enabled", snapshot.wifiWakeupEnabled)?.let {
            steps += it
        }

        if (snapshot.bluetoothOn == true && !snapshot.btWasKeptOn) {
            steps += CommandStep("Restore Bluetooth ON", "svc bluetooth enable && settings put global bluetooth_on 1")
        }
        buildRestoreSettingStep("Restore ble_scan_always_enabled", "global", "ble_scan_always_enabled", snapshot.bleScanAlwaysEnabled)?.let {
            steps += it
        }
        buildRestoreSettingStep("Restore bluetooth_disable_absolute_volume", "global", "bluetooth_disable_absolute_volume", snapshot.bluetoothDisableAbsoluteVolume)?.let {
            steps += it
        }

        if (snapshot.nfcOn == true) {
            steps += CommandStep("Restore NFC ON", "svc nfc enable")
        }
        buildRestoreSettingStep("Restore location_mode", "secure", "location_mode", snapshot.locationMode)?.let {
            steps += it
        }
        buildRestoreSettingStep("Restore location_global_kill_switch", "global", "location_global_kill_switch", snapshot.locationGlobalKillSwitch)?.let {
            steps += it
        }

        if (snapshot.mobileDataOn == false) {
            steps += CommandStep("Restore Mobile Data OFF", "svc data disable && settings put global mobile_data 0")
        }

        return steps
    }

    fun parseSettingValue(result: ShellResult): String? {
        if (!result.isSuccess) return null
        val trimmed = result.stdout.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed == "null") BoostSnapshot.UNSET else trimmed
    }

    fun parsePropValue(result: ShellResult): String? {
        if (!result.isSuccess) return null
        val trimmed = result.stdout.trim()
        return if (trimmed.isEmpty()) BoostSnapshot.UNSET else trimmed
    }

    fun parseNfcEnabled(dumpsysOutput: String): Boolean? {
        val mState = Regex("""mState\s*=\s*([a-zA-Z_]+)""", RegexOption.IGNORE_CASE)
            .find(dumpsysOutput)
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase()
        return when (mState) {
            "on", "turning_on" -> true
            "off", "turning_off" -> false
            else -> null
        }
    }

    fun parseDeviceIdleWhitelisted(whitelistOutput: String, packageName: String): Boolean? {
        if (whitelistOutput.isBlank()) return null
        return whitelistOutput.lines().any { line ->
            val parts = line.split(',')
            parts.size >= 2 && parts[1].trim() == packageName
        }
    }

    fun parseStandbyBucketName(rawOutput: String): String? {
        val code = rawOutput.trim().toIntOrNull() ?: return null
        return when (code) {
            10 -> "active"
            20 -> "working_set"
            30 -> "frequent"
            40 -> "rare"
            45 -> "restricted"
            else -> null
        }
    }

    fun parseSysctlValue(result: ShellResult): String? {
        if (!result.isSuccess) return null
        val trimmed = result.stdout.trim()
        return trimmed.takeIf { it.isNotEmpty() && it.all { ch -> ch.isDigit() } }
    }

    fun buildLaunchGameCommand(config: BoostConfig): String {
        val pkg = sanitizeIdentifier(config.targetPackage, "com.krafton.bgmilite")
        val activity = sanitizeIdentifier(config.targetActivity, "com.epicgames.ue4.SplashActivity")
        val component = shellQuote("$pkg/$activity")
        val qPkg = shellQuote(pkg)
        return "am start -n $component || monkey -p $qPkg -c android.intent.category.LAUNCHER 1"
    }

    fun buildSysfsProbeCommand(paths: List<String>): String {
        val checks = paths.joinToString(" ") { p ->
            val qp = shellQuote(p)
            "if [ -r $qp ]; then cat $qp && exit 0; fi;"
        }
        return "$checks echo N/A"
    }

    fun buildSinglePingCommand(host: String = TelemetryThresholds.PING_HOST): String =
        "ping -c 1 -W 1 ${shellQuote(host)}"

    // ─── TELEMETRY & RADIO PARSERS ─────────────────────────────────────────────

    fun parseThermalTemperature(thermalOutput: String, sensorType: ThermalSensorType): Float? =
        parseThermalTemperatureInternal(thermalOutput, sensorType.mType, sensorType.sensorName)

    fun parseThermalTemperature(thermalOutput: String, sensorName: String): Float? {
        val mapped = ThermalSensorType.fromNameOrNull(sensorName)
        return parseThermalTemperatureInternal(thermalOutput, mapped?.mType, sensorName)
    }

    private fun parseThermalTemperatureInternal(
        thermalOutput: String,
        mType: Int?,
        fallbackSensorName: String
    ): Float? {
        val halMarker = "Current temperatures from HAL:"
        val halIndex = thermalOutput.indexOf(halMarker)
        val lines = if (halIndex >= 0) {
            thermalOutput.substring(halIndex + halMarker.length)
                .lines()
                .dropWhile { it.isBlank() }
                .takeWhile { line ->
                    val t = line.trim()
                    t.isNotEmpty() && !t.startsWith("Current ") && !t.startsWith("Cached ")
                }
        } else {
            thermalOutput.lines()
        }

        val tempLines = lines.filter { it.contains("Temperature{") || it.contains("mValue=") }
        val valueRegex = Regex("""\bmValue=([+-]?[0-9]+(?:\.[0-9]+)?)""")

        fun extractValidValue(line: String): Float? {
            val v = valueRegex.find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: return null
            return v.takeIf { it in 0f..150f }
        }

        if (mType != null) {
            val typeRegex = Regex("""\bmType=$mType\b""")
            val byType = tempLines.filter { typeRegex.containsMatchIn(it) }
                .mapNotNull(::extractValidValue)
                .maxOrNull()
            if (byType != null) return byType
        }

        val nameRegex = Regex("""\bmName=([^,}\s]+)""", RegexOption.IGNORE_CASE)
        return tempLines.filter { line ->
            val name = nameRegex.find(line)?.groupValues?.getOrNull(1).orEmpty()
            name.contains(fallbackSensorName, ignoreCase = true)
        }.mapNotNull(::extractValidValue).maxOrNull()
    }

    fun parseThermalLevel(thermalOutput: String): Int {
        val regex = Regex("""Thermal Status:\s*(\d+)""", RegexOption.IGNORE_CASE)
        return regex.find(thermalOutput)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
    }

    fun thermalLabelForLevel(level: Int): String = when (level) {
        0 -> "Normal"
        1 -> "Light (Warm, No Throttle)"
        2 -> "Moderate (Mild Throttling)"
        3 -> "Severe (Heavy Throttling)"
        4 -> "Critical (Throttling Hard)"
        5 -> "Emergency (Shutdown Risk)"
        else -> "Unknown"
    }

    fun parseBatteryLevel(batteryOutput: String): Int {
        val regex = Regex("""level:\s*(\d+)""")
        return regex.find(batteryOutput)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
    }

    fun parseBatteryTemp(batteryOutput: String): Float? {
        val regex = Regex("""temperature:\s*(\d+)""", RegexOption.IGNORE_CASE)
        val raw = regex.find(batteryOutput)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return raw / 10f
    }

    fun parseAvailableRamMb(meminfoOutput: String): Int {
        val regex = Regex("""MemAvailable:\s*(\d+)\s*kB""")
        val kb = regex.find(meminfoOutput)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return -1
        return (kb / 1024L).toInt()
    }

    fun parseGamePssKb(meminfoOutput: String): Int? {
        val regex = Regex("""TOTAL\s+PSS:\s*(\d+)""", RegexOption.IGNORE_CASE)
        return regex.find(meminfoOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun parsePingAvgMs(pingOutput: String): Float? {
        // Matches: rtt min/avg/max/mdev = 24.1/31.5/40.2/5.1 ms
        val rttRegex = Regex("""[0-9.]+/([0-9.]+)/[0-9.]+/[0-9.]+\s*ms""")
        return rttRegex.find(pingOutput)?.groupValues?.getOrNull(1)?.toFloatOrNull()
    }

    fun parseGfxInfo(gfxOutput: String): Triple<Int?, Int?, Pair<Int?, Int?>> {
        val total = Regex("""Total frames rendered:\s*(\d+)""").find(gfxOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val janky = Regex("""Janky frames:\s*(\d+)""").find(gfxOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val slowUi = Regex("""Slow UI thread:\s*(\d+)""").find(gfxOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val slowBitmap = Regex("""Slow bitmap uploads:\s*(\d+)""").find(gfxOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return Triple(total, janky, slowUi to slowBitmap)
    }

    fun parseGameMode(gameListOutput: String): String {
        val regex = Regex("""current mode:\s*([^,\n\r]+)""")
        return regex.find(gameListOutput)?.groupValues?.getOrNull(1)?.trim() ?: "unknown"
    }

    fun parseCpuFreqs(
        curFreqsRaw: String,
        scalingMaxRaw: String,
        cpuinfoMaxRaw: String = ""
    ): Triple<List<Long>, Long?, Boolean> {
        val curFreqs = curFreqsRaw.split(',', '\n', ' ')
            .mapNotNull { it.trim().toLongOrNull() }
        val scalingMaxFreqs = scalingMaxRaw.split(',', '\n', ' ')
            .mapNotNull { it.trim().toLongOrNull() }
        val cpuinfoMaxFreqs = cpuinfoMaxRaw.split(',', '\n', ' ')
            .mapNotNull { it.trim().toLongOrNull() }

        val displayMax = scalingMaxFreqs.maxOrNull() ?: cpuinfoMaxFreqs.maxOrNull()
        val throttled = if (scalingMaxFreqs.isNotEmpty() && cpuinfoMaxFreqs.isNotEmpty()) {
            scalingMaxFreqs.zip(cpuinfoMaxFreqs).any { (scalingMax, cpuinfoMax) ->
                cpuinfoMax > 0L &&
                    scalingMax > 0L &&
                    scalingMax < (cpuinfoMax * TelemetryThresholds.CPU_THROTTLE_CAP_RATIO_PCT / 100L)
            }
        } else {
            false
        }
        return Triple(curFreqs, displayMax, throttled)
    }

    fun parseTopCpuHogs(topOutput: String, targetPackage: String): List<CpuHogProcess> {
        val hogs = mutableListOf<CpuHogProcess>()
        for (line in topOutput.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.contains(targetPackage)) continue
            val parts = trimmed.split(Regex("""\s+"""))
            // Look for lines like: "<pkg_or_proc> <cpu>%" or standard top -bn1 rows
            if (parts.size == 2 && parts[1].endsWith("%")) {
                val cpu = parts[1].removeSuffix("%").toFloatOrNull() ?: continue
                if (cpu > 5f) hogs += CpuHogProcess(parts[0], cpu)
            } else if (parts.size >= 12) {
                val cpu = parts[8].removeSuffix("%").toFloatOrNull() ?: continue
                if (cpu > 5f) hogs += CpuHogProcess(parts.last(), cpu)
            }
        }
        return hogs.sortedByDescending { it.cpuPercent }.take(5)
    }

    fun detectBluetoothConnection(
        btOnRaw: String,
        audioOutput: String,
        btManagerOutput: String
    ): BtConnectionDetection {
        val btTrim = btOnRaw.trim()
        if (btTrim == "0") return BtConnectionDetection.DISCONNECTED
        if (btTrim != "1") return BtConnectionDetection.UNCERTAIN
        if (audioOutput.isBlank() || btManagerOutput.isBlank()) {
            return BtConnectionDetection.UNCERTAIN
        }
        if (audioOutput.contains("Permission Denial", ignoreCase = true) ||
            btManagerOutput.contains("Permission Denial", ignoreCase = true) ||
            btManagerOutput.contains("Can't find service", ignoreCase = true)
        ) {
            return BtConnectionDetection.UNCERTAIN
        }

        val activeRoute = Regex("""Devices:\s*(speaker|bt_a2dp|bt_sco|ble_headset|headset|headphone)""")
            .findAll(audioOutput)
            .lastOrNull()
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()

        val a2dpName = Regex("""type:0x80\s*\(bt_a2dp\).*?name:([^\s]+(?:\s+[^\s]+)*?)\s+addr:""")
            .find(audioOutput)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

        val managerConnected = btManagerOutput.contains("state=connected", ignoreCase = true) ||
            Regex("""mConnectionState\s*=\s*2\b""").containsMatchIn(btManagerOutput) ||
            Regex("""ConnectionState:\s*CONNECTED\b""", RegexOption.IGNORE_CASE).containsMatchIn(btManagerOutput) ||
            Regex("""(?:A2dp|Headset|LeAudio)StateMachine.*Connected""", RegexOption.IGNORE_CASE).containsMatchIn(btManagerOutput)

        val connected = !a2dpName.isNullOrEmpty() ||
            managerConnected ||
            activeRoute == "bt_a2dp" ||
            activeRoute == "bt_sco" ||
            activeRoute == "ble_headset"

        return if (connected) BtConnectionDetection.CONNECTED else BtConnectionDetection.DISCONNECTED
    }

    fun parseAudioAndBluetooth(
        btOnRaw: String,
        audioOutput: String,
        btManagerOutput: String
    ): Triple<Boolean, String, String> {
        val btOn = btOnRaw.trim() == "1"
        if (!btOn) {
            return Triple(false, "Disconnected (Bluetooth OFF)", "Phone Speaker")
        }

        val detection = detectBluetoothConnection(btOnRaw, audioOutput, btManagerOutput)

        val activeRoute = Regex("""Devices:\s*(speaker|bt_a2dp|bt_sco|ble_headset|headset|headphone)""")
            .findAll(audioOutput)
            .lastOrNull()
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()

        val a2dpName = Regex("""type:0x80\s*\(bt_a2dp\).*?name:([^\s]+(?:\s+[^\s]+)*?)\s+addr:""")
            .find(audioOutput)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

        val managerName = Regex("""name:\s*(.+)""")
            .find(btManagerOutput)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

        val btName = a2dpName?.takeIf { it.isNotEmpty() } ?: managerName?.takeIf { it.isNotEmpty() }
        val connected = detection == BtConnectionDetection.CONNECTED

        return when {
            detection == BtConnectionDetection.UNCERTAIN ->
                Triple(false, "Detection Uncertain (Bluetooth kept ON)", "Phone Speaker")
            !btName.isNullOrEmpty() && (activeRoute == "bt_a2dp" || activeRoute == "bt_sco" || activeRoute == "ble_headset") ->
                Triple(true, "$btName (Connected & Active)", "Bluetooth A2DP Stereo")
            !btName.isNullOrEmpty() ->
                Triple(connected, "$btName (Paired, Audio on ${activeRoute.ifEmpty { "Speaker" }})", "Phone Speaker")
            connected ->
                Triple(true, "Bluetooth Audio Connected", "Bluetooth A2DP Stereo")
            else ->
                Triple(false, "None Connected (Bluetooth ON)", "Phone Speaker")
        }
    }

    fun parseRadioStatus(
        wifiOnRaw: String,
        btOnRaw: String,
        mobileDataRaw: String,
        locationModeRaw: String,
        audioOutput: String,
        btManagerOutput: String
    ): RadioStatus {
        val detection = detectBluetoothConnection(btOnRaw, audioOutput, btManagerOutput)
        val (btConnected, btLabel, _) = parseAudioAndBluetooth(btOnRaw, audioOutput, btManagerOutput)
        val btName = btLabel.takeIf { btConnected }?.substringBefore(" (")
        val locInt = locationModeRaw.trim().toIntOrNull() ?: 0
        return RadioStatus(
            mobileDataOn = mobileDataRaw.trim() == "1",
            wifiOn = wifiOnRaw.trim() == "1",
            bluetoothOn = btOnRaw.trim() == "1",
            locationOn = locInt > 0,
            btDeviceName = btName,
            btConnected = btConnected,
            btDetection = detection,
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    fun analyzeSession(snapshots: List<TelemetrySnapshot>): DiagnosticReport {
        if (snapshots.isEmpty()) {
            return DiagnosticReport(
                totalSnapshots = 0,
                throttleCount = 0,
                highTempCount = 0,
                highPingCount = 0,
                highJankCount = 0,
                topHogName = null,
                findings = emptyList()
            )
        }

        val throttleCount = snapshots.count { it.cpuThrottled || it.thermalLevel >= 2 }
        val highTempCount = snapshots.count {
            (it.cpuTempC ?: 0f) > TelemetryThresholds.CPU_HIGH_TEMP_C ||
                (it.skinTempC ?: 0f) > TelemetryThresholds.SKIN_HIGH_TEMP_C
        }
        val highPingCount = snapshots.count { (it.pingMs ?: 0f) > TelemetryThresholds.HIGH_PING_MS }
        val highJankCount = snapshots.count { (it.jankyFrames ?: 0) > TelemetryThresholds.HIGH_UI_JANK_FRAMES }

        val hogCounts = mutableMapOf<String, Int>()
        snapshots.forEach { snap ->
            snap.topCpuHogs.forEach { hog ->
                hogCounts[hog.name] = (hogCounts[hog.name] ?: 0) + 1
            }
        }
        val topHog = hogCounts.maxByOrNull { it.value }?.key

        val findings = mutableListOf<DiagnosticFinding>()

        if (throttleCount > 0) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.CRITICAL,
                category = "THERMAL THROTTLE",
                summary = "CPU/Thermal throttled in $throttleCount/${snapshots.size} snapshots",
                recommendation = "Use 0.65x resolution downscale, lock 60Hz display, and trigger Cool-Down after matches."
            )
        }
        if (highTempCount > 2) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.WARNING,
                category = "HIGH TEMPERATURE",
                summary = "CPU > ${TelemetryThresholds.CPU_HIGH_TEMP_C.toInt()}°C or Skin > ${TelemetryThresholds.SKIN_HIGH_TEMP_C.toInt()}°C in $highTempCount snapshots",
                recommendation = "Remove phone case while gaming and ensure Boost thermal profile is active."
            )
        }
        if (highPingCount > 2) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.WARNING,
                category = "NETWORK LATENCY",
                summary = "Ping exceeded ${TelemetryThresholds.HIGH_PING_MS.toInt()}ms in $highPingCount snapshots",
                recommendation = "Enable RadioOff mode + 1.1.1.1 Private DNS and disable WiFi/BLE background scans."
            )
        }
        if (highJankCount > 2) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.INFO,
                category = "UI-THREAD FRAMES",
                summary = "UI-thread frames (not game FPS): janky UI frames > ${TelemetryThresholds.HIGH_UI_JANK_FRAMES} in $highJankCount snapshots",
                recommendation = "Measures Android HWUI overlay/UI frames only, not UE4 OpenGL/Vulkan game FPS."
            )
        }
        if (topHog != null) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.INFO,
                category = "BACKGROUND CPU HOG",
                summary = "Most frequent background offender: $topHog",
                recommendation = "Force-stop or restrict $topHog before starting BGMI."
            )
        }
        if (findings.isEmpty()) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.INFO,
                category = "NOMINAL TELEMETRY",
                summary = "No thermal throttling, ping spikes, or severe frame jank detected across ${snapshots.size} snapshots.",
                recommendation = "Air-Force flight telemetry is nominal."
            )
        }

        return DiagnosticReport(
            totalSnapshots = snapshots.size,
            throttleCount = throttleCount,
            highTempCount = highTempCount,
            highPingCount = highPingCount,
            highJankCount = highJankCount,
            topHogName = topHog,
            findings = findings
        )
    }
}
