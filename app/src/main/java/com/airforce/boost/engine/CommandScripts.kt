package com.airforce.boost.engine

import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.BoostSnapshot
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

object CommandScripts {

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

    fun buildBoostOnSteps(config: BoostConfig, isRoot: Boolean): List<CommandStep> {
        val pkg = sanitizeIdentifier(config.targetPackage, "com.krafton.bgmilite")
        val steps = mutableListOf<CommandStep>()

        steps += CommandStep(
            "Disable Low Power throttling",
            "settings put global low_power 0"
        )

        if (config.lockRefreshRate) {
            val hz = String.format(Locale.US, "%.1f", config.refreshRateHz)
            steps += CommandStep(
                "Lock screen refresh rate to ${config.refreshRateHz.toInt()}Hz",
                "settings put system peak_refresh_rate $hz && settings put system min_refresh_rate $hz"
            )
        }

        if (config.gameModeDownscale) {
            val scale = String.format(Locale.US, "%.2f", config.downscaleFactor)
            steps += CommandStep(
                "Apply ${scale}x downscale & ${config.targetFps} FPS game mode",
                "cmd game set --downscale $scale --fps ${config.targetFps} $pkg && cmd game mode custom $pkg"
            )
        }

        if (config.zeroLatencyTouch) {
            steps += CommandStep(
                "Zero latency touch & 0.0x animations",
                "settings put global window_animation_scale 0.0 && settings put global transition_animation_scale 0.0 && settings put global animator_duration_scale 0.0 && settings put secure tap_duration_threshold 0 && settings put secure touch_blocking_period 0"
            )
        }

        if (config.networkDnsFix) {
            steps += CommandStep(
                "Disable WiFi background scan & set 1.1.1.1 Private DNS",
                "settings put global wifi_scan_always_enabled 0 && settings put global wifi_power_save 0 && settings put global private_dns_mode hostname && settings put global private_dns_specifier one.one.one.one"
            )
        }

        if (config.blockHeadsUp) {
            steps += CommandStep(
                "Block heads-up notification popups",
                "settings put global heads_up_notifications_enabled 0"
            )
        }

        if (config.btAudioOptimize) {
            steps += CommandStep(
                "Optimize Bluetooth & low-latency audio stack",
                "settings put global ble_scan_always_enabled 0 && settings put global bluetooth_disable_absolute_volume 0 && settings put secure vivo_spatializer_mode 0 && settings put system audio_preference_state false && settings put global is_a2dp_hd_codec_list_enable_for_bt 1"
            )
        }

        if (config.dozeWhitelist) {
            steps += CommandStep(
                "Bypass Doze & lock $pkg to active standby",
                "dumpsys deviceidle whitelist +$pkg && am set-standby-bucket $pkg active"
            )
        }

        if (config.surfaceFlingerTweaks) {
            steps += CommandStep(
                "Optimize SurfaceFlinger & graphics composer",
                "setprop debug.sf.latch_unsignaled 0 && setprop debug.sf.hw 1 && setprop debug.enabletr 1"
            )
        }

        if (config.freezeCpuHogs) {
            val killCmds = CPU_HOG_PACKAGES_ON.joinToString("; ") { "am kill $it" }
            steps += CommandStep(
                "Freeze CPU hogs (Sync, GMS, Assistant & social apps)",
                "content call --uri content://com.android.sync/settings --method set_sync_automatically --extra value:b:0; " +
                    "am kill com.google.android.gms; " +
                    "am kill com.google.android.gms.unstable; " +
                    "am kill com.google.android.gms.persistent; " +
                    "am force-stop com.google.android.googlequicksearchbox; " +
                    "settings put secure assistant com.google.android.googlequicksearchbox/.; " +
                    killCmds
            )
        }

        if (config.audioHalFix) {
            steps += CommandStep(
                "Fix Audio HAL CPU overload (robotic sound fix)",
                "settings put system mute_streams_affected 0 && " +
                    "settings put system sound_effects_enabled 0 && " +
                    "settings put system dtmf_tone 0 && " +
                    "settings put system lockscreen_sounds_enabled 0 && " +
                    "settings put system haptic_feedback_enabled 0 && " +
                    "settings put system vibrate_on_touch 0"
            )
        }

        if (config.ramCleanup) {
            val baseRamCmd = "settings put global cached_apps_freezer enabled && " +
                "settings put global restricted_networking_mode 0 && " +
                "pm trim-caches 512M"
            val fullRamCmd = if (isRoot) {
                "$baseRamCmd && sync && echo 3 > /proc/sys/vm/drop_caches && echo 8192 > /proc/sys/vm/min_free_kbytes && echo 20 > /proc/sys/vm/swappiness"
            } else {
                baseRamCmd
            }
            steps += CommandStep(
                if (isRoot) "Trim caches & apply root kernel VM tweaks" else "Trim caches & enable cached-apps freezer",
                fullRamCmd
            )
        }

        return steps
    }

    private fun buildRestoreSettingCmd(namespace: String, key: String, saved: String?): String? {
        if (saved == null) return null
        return if (saved == BoostSnapshot.UNSET) {
            "settings delete $namespace $key"
        } else {
            "settings put $namespace $key $saved"
        }
    }

    private fun buildRestorePropCmd(prop: String, saved: String?): String? {
        if (saved == null) return null
        val value = if (saved == BoostSnapshot.UNSET) "" else saved
        return "setprop $prop \"$value\""
    }

    fun buildBoostOffSteps(
        config: BoostConfig,
        isRoot: Boolean,
        snapshot: BoostSnapshot = BoostSnapshot()
    ): List<CommandStep> {
        val pkg = sanitizeIdentifier(snapshot.targetPackage.ifBlank { config.targetPackage }, "com.krafton.bgmilite")
        val killCmds = CPU_HOG_PACKAGES_OFF.joinToString("; ") { "am kill $it" }
        val steps = mutableListOf(
            CommandStep(
                "Restore account auto-sync & trim heavy tasks",
                "$killCmds; content call --uri content://com.android.sync/settings --method set_sync_automatically --extra value:b:1"
            )
        )

        if (isRoot) {
            val vmCmds = listOfNotNull(
                snapshot.vmSwappiness?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET }
                    ?.let { "echo $it > /proc/sys/vm/swappiness" },
                snapshot.vmMinFreeKbytes?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET }
                    ?.let { "echo $it > /proc/sys/vm/min_free_kbytes" }
            )
            if (vmCmds.isNotEmpty()) {
                steps += CommandStep(
                    "Restore saved kernel VM swappiness & min_free_kbytes",
                    vmCmds.joinToString(" && ")
                )
            }
        }

        val soundAndAssistantCmds = listOfNotNull(
            buildRestoreSettingCmd("secure", "assistant", snapshot.assistant),
            buildRestoreSettingCmd("system", "mute_streams_affected", snapshot.muteStreamsAffected),
            buildRestoreSettingCmd("system", "sound_effects_enabled", snapshot.soundEffectsEnabled),
            buildRestoreSettingCmd("system", "dtmf_tone", snapshot.dtmfTone),
            buildRestoreSettingCmd("system", "lockscreen_sounds_enabled", snapshot.lockscreenSoundsEnabled),
            buildRestoreSettingCmd("system", "haptic_feedback_enabled", snapshot.hapticFeedbackEnabled),
            buildRestoreSettingCmd("system", "vibrate_on_touch", snapshot.vibrateOnTouch)
        )
        if (soundAndAssistantCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved Assistant, system sounds & haptics",
                soundAndAssistantCmds.joinToString(" && ")
            )
        }

        if (config.coolDownBatterySaver) {
            steps += CommandStep(
                "Engage Battery Saver for rapid thermal cool-down",
                "settings put global low_power 1"
            )
        } else {
            buildRestoreSettingCmd("global", "low_power", snapshot.lowPower)?.let { cmd ->
                steps += CommandStep("Restore saved Low Power mode", cmd)
            }
        }

        val displayAndGameCmds = mutableListOf<String>()
        buildRestoreSettingCmd("system", "peak_refresh_rate", snapshot.peakRefreshRate)?.let { displayAndGameCmds += it }
        buildRestoreSettingCmd("system", "min_refresh_rate", snapshot.minRefreshRate)?.let { displayAndGameCmds += it }
        if (snapshot.gameMode != null) {
            displayAndGameCmds += "cmd game reset $pkg"
            if (snapshot.gameMode in setOf("standard", "performance", "battery", "custom")) {
                displayAndGameCmds += "cmd game mode ${snapshot.gameMode} $pkg"
            }
        }
        if (displayAndGameCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved display refresh rate & game mode",
                displayAndGameCmds.joinToString(" && ")
            )
        }

        val touchAndAnimCmds = listOfNotNull(
            buildRestoreSettingCmd("global", "window_animation_scale", snapshot.windowAnimationScale),
            buildRestoreSettingCmd("global", "transition_animation_scale", snapshot.transitionAnimationScale),
            buildRestoreSettingCmd("global", "animator_duration_scale", snapshot.animatorDurationScale),
            buildRestoreSettingCmd("secure", "tap_duration_threshold", snapshot.tapDurationThreshold),
            buildRestoreSettingCmd("secure", "touch_blocking_period", snapshot.touchBlockingPeriod)
        )
        if (touchAndAnimCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved animation scales & touch thresholds",
                touchAndAnimCmds.joinToString(" && ")
            )
        }

        val netAndDnsCmds = listOfNotNull(
            buildRestoreSettingCmd("global", "wifi_scan_always_enabled", snapshot.wifiScanAlwaysEnabled),
            buildRestoreSettingCmd("global", "wifi_power_save", snapshot.wifiPowerSave),
            buildRestoreSettingCmd("global", "private_dns_mode", snapshot.privateDnsMode),
            buildRestoreSettingCmd("global", "private_dns_specifier", snapshot.privateDnsSpecifier)
        )
        if (netAndDnsCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved WiFi scan, power save & Private DNS",
                netAndDnsCmds.joinToString(" && ")
            )
        }

        val audioBtAndDozeCmds = mutableListOf<String>()
        buildRestoreSettingCmd("global", "heads_up_notifications_enabled", snapshot.headsUpNotificationsEnabled)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("global", "ble_scan_always_enabled", snapshot.bleScanAlwaysEnabled)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("global", "bluetooth_disable_absolute_volume", snapshot.bluetoothDisableAbsoluteVolume)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("secure", "vivo_spatializer_mode", snapshot.vivoSpatializerMode)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("system", "audio_preference_state", snapshot.audioPreferenceState)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("global", "is_a2dp_hd_codec_list_enable_for_bt", snapshot.a2dpHdCodecEnable)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("global", "cached_apps_freezer", snapshot.cachedAppsFreezer)?.let { audioBtAndDozeCmds += it }
        buildRestoreSettingCmd("global", "restricted_networking_mode", snapshot.restrictedNetworkingMode)?.let { audioBtAndDozeCmds += it }
        if (snapshot.wasDeviceIdleWhitelisted == false) {
            audioBtAndDozeCmds += "dumpsys deviceidle whitelist -$pkg"
        }
        snapshot.standbyBucket?.takeIf { it.isNotBlank() && it != BoostSnapshot.UNSET }?.let { bucket ->
            audioBtAndDozeCmds += "am set-standby-bucket $pkg $bucket"
        }
        if (audioBtAndDozeCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved notifications, BLE/audio, freezer & Doze state",
                audioBtAndDozeCmds.joinToString(" && ")
            )
        }

        val sfCmds = listOfNotNull(
            buildRestorePropCmd("debug.sf.latch_unsignaled", snapshot.debugSfLatchUnsignaled),
            buildRestorePropCmd("debug.sf.hw", snapshot.debugSfHw),
            buildRestorePropCmd("debug.enabletr", snapshot.debugEnabletr)
        )
        if (sfCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved SurfaceFlinger properties",
                sfCmds.joinToString(" && ")
            )
        }

        return steps
    }

    fun buildRadioOffOnSteps(btConnected: Boolean, preserveWifi: Boolean = false): List<CommandStep> {
        val btStep = if (!btConnected) {
            CommandStep(
                "Bluetooth OFF (no active headset detected)",
                "svc bluetooth disable && settings put global bluetooth_on 0"
            )
        } else {
            CommandStep(
                "Keep Bluetooth ON & disable BLE background scan",
                "settings put global ble_scan_always_enabled 0 && settings put global bluetooth_disable_absolute_volume 0"
            )
        }

        val wifiStep = if (preserveWifi) {
            CommandStep(
                "Keep WiFi ON for Wireless ADB & disable background scan",
                "settings put global wifi_scan_always_enabled 0 && settings put global wifi_wakeup_enabled 0"
            )
        } else {
            CommandStep(
                "Turn WiFi OFF (eliminate 2.4/5GHz radio interference)",
                "svc wifi disable && settings put global wifi_on 0 && settings put global wifi_scan_always_enabled 0"
            )
        }

        return listOf(
            CommandStep(
                "Keep Mobile Data ON explicitly",
                "svc data enable && settings put global mobile_data 1"
            ),
            wifiStep,
            btStep,
            CommandStep(
                "Turn NFC OFF",
                "svc nfc disable"
            ),
            CommandStep(
                "Disable GPS/Location background scanning",
                "settings put secure location_mode 0 && settings put global location_global_kill_switch 1"
            ),
            CommandStep(
                "Lock mobile radio tower & disable P2P wakeup scan",
                "settings put global preferred_network_mode 0 && " +
                    "settings put global cds_mode 0 && " +
                    "settings put global always_on_vpn_lockdown 0 && " +
                    "settings put global wifi_p2p_pending_factory_reset 0 && " +
                    "settings put global wifi_wakeup_enabled 0"
            )
        )
    }

    fun buildRadioOffOffSteps(snapshot: RadioSnapshot = RadioSnapshot()): List<CommandStep> {
        val steps = mutableListOf<CommandStep>()

        val wifiCmds = mutableListOf<String>()
        if (snapshot.wifiOn == true && !snapshot.wifiWasPreserved) {
            wifiCmds += "svc wifi enable"
            wifiCmds += "settings put global wifi_on 1"
        }
        buildRestoreSettingCmd("global", "wifi_scan_always_enabled", snapshot.wifiScanAlwaysEnabled)?.let { wifiCmds += it }
        buildRestoreSettingCmd("global", "wifi_wakeup_enabled", snapshot.wifiWakeupEnabled)?.let { wifiCmds += it }
        if (wifiCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved WiFi state & background scan",
                wifiCmds.joinToString(" && ")
            )
        }

        val btCmds = mutableListOf<String>()
        if (snapshot.bluetoothOn == true && !snapshot.btWasKeptOn) {
            btCmds += "svc bluetooth enable"
            btCmds += "settings put global bluetooth_on 1"
        }
        buildRestoreSettingCmd("global", "ble_scan_always_enabled", snapshot.bleScanAlwaysEnabled)?.let { btCmds += it }
        buildRestoreSettingCmd("global", "bluetooth_disable_absolute_volume", snapshot.bluetoothDisableAbsoluteVolume)?.let { btCmds += it }
        if (btCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved Bluetooth & BLE scan",
                btCmds.joinToString(" && ")
            )
        }

        val nfcLocCmds = mutableListOf<String>()
        if (snapshot.nfcOn == true) {
            nfcLocCmds += "svc nfc enable"
        }
        buildRestoreSettingCmd("secure", "location_mode", snapshot.locationMode)?.let { nfcLocCmds += it }
        buildRestoreSettingCmd("global", "location_global_kill_switch", snapshot.locationGlobalKillSwitch)?.let { nfcLocCmds += it }
        if (nfcLocCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved NFC & Location mode",
                nfcLocCmds.joinToString(" && ")
            )
        }

        val mobileCmds = mutableListOf<String>()
        if (snapshot.mobileDataOn == false) {
            mobileCmds += "svc data disable"
            mobileCmds += "settings put global mobile_data 0"
        }
        buildRestoreSettingCmd("global", "preferred_network_mode", snapshot.preferredNetworkMode)?.let { mobileCmds += it }
        buildRestoreSettingCmd("global", "cds_mode", snapshot.cdsMode)?.let { mobileCmds += it }
        buildRestoreSettingCmd("global", "always_on_vpn_lockdown", snapshot.alwaysOnVpnLockdown)?.let { mobileCmds += it }
        buildRestoreSettingCmd("global", "wifi_p2p_pending_factory_reset", snapshot.wifiP2pPendingFactoryReset)?.let { mobileCmds += it }
        if (mobileCmds.isNotEmpty()) {
            steps += CommandStep(
                "Restore saved mobile data & network settings",
                mobileCmds.joinToString(" && ")
            )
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
        return "am start -n $pkg/$activity || monkey -p $pkg -c android.intent.category.LAUNCHER 1"
    }

    // ─── TELEMETRY & RADIO PARSERS ─────────────────────────────────────────────

    fun parseThermalTemperature(thermalOutput: String, sensorName: String): Float? {
        val halIndex = thermalOutput.indexOf("Current temperatures from HAL:")
        val lines = if (halIndex >= 0) {
            thermalOutput.substring(halIndex).lines().take(25)
        } else {
            thermalOutput.lines()
        }
        val nameRegex = Regex("""\bmName=${Regex.escape(sensorName)}\b""")
        val valueRegex = Regex("""\bmValue=([0-9]+(?:\.[0-9]+)?)""")
        val matchingLine = lines.firstOrNull { nameRegex.containsMatchIn(it) } ?: return null
        return valueRegex.find(matchingLine)?.groupValues?.getOrNull(1)?.toFloatOrNull()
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

    fun parseCpuFreqs(freqsRaw: String, maxFreqRaw: String): Triple<List<Long>, Long?, Boolean> {
        val freqs = freqsRaw.split(',', '\n', ' ')
            .mapNotNull { it.trim().toLongOrNull() }
        val maxFreq = maxFreqRaw.trim().toLongOrNull()
        val throttled = if (freqs.isNotEmpty() && maxFreq != null && maxFreq > 0L) {
            freqs.first() < (maxFreq * 70L / 100L)
        } else {
            false
        }
        return Triple(freqs, maxFreq, throttled)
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

    fun parseAudioAndBluetooth(
        btOnRaw: String,
        audioOutput: String,
        btManagerOutput: String
    ): Triple<Boolean, String, String> {
        val btOn = btOnRaw.trim() == "1"
        if (!btOn) {
            return Triple(false, "Disconnected (Bluetooth OFF)", "Phone Speaker")
        }

        val activeRoute = Regex("""Devices:\s*(speaker|bt_a2dp|headset|headphone)""")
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

        val managerConnected = btManagerOutput.contains("state=connected", ignoreCase = true)
        val managerName = Regex("""name:\s*(.+)""")
            .find(btManagerOutput)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

        val btName = a2dpName?.takeIf { it.isNotEmpty() } ?: managerName?.takeIf { it.isNotEmpty() }
        val connected = !a2dpName.isNullOrEmpty() || managerConnected || activeRoute == "bt_a2dp"

        return when {
            !btName.isNullOrEmpty() && activeRoute == "bt_a2dp" ->
                Triple(true, "$btName (Connected & Active)", "Bluetooth A2DP Stereo")
            !btName.isNullOrEmpty() ->
                Triple(connected, "$btName (Paired, Audio on ${activeRoute.ifEmpty { "Speaker" }})", "Phone Speaker")
            else ->
                Triple(connected, "None Connected (Bluetooth ON)", "Phone Speaker")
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
        val highTempCount = snapshots.count { (it.cpuTempC ?: 0f) > 45f || (it.skinTempC ?: 0f) > 42f }
        val highPingCount = snapshots.count { (it.pingMs ?: 0f) > 80f }
        val highJankCount = snapshots.count { (it.jankyFrames ?: 0) > 10 }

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
                summary = "CPU > 45°C or Skin > 42°C in $highTempCount snapshots",
                recommendation = "Remove phone case while gaming and ensure Boost thermal profile is active."
            )
        }
        if (highPingCount > 2) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.WARNING,
                category = "NETWORK LATENCY",
                summary = "Ping exceeded 80ms in $highPingCount snapshots",
                recommendation = "Enable RadioOff mode + 1.1.1.1 Private DNS and disable WiFi/BLE background scans."
            )
        }
        if (highJankCount > 2) {
            findings += DiagnosticFinding(
                severity = FindingSeverity.WARNING,
                category = "FPS JANK",
                summary = "Janky frames > 10 in $highJankCount snapshots",
                recommendation = "Freeze background CPU hogs, trim RAM caches, and keep 0.65x downscale active."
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
