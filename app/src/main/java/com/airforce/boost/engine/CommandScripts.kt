package com.airforce.boost.engine

import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.CpuHogProcess
import com.airforce.boost.model.DiagnosticFinding
import com.airforce.boost.model.DiagnosticReport
import com.airforce.boost.model.FindingSeverity
import com.airforce.boost.model.RadioStatus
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
                "settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz"
            )
        }

        if (config.gameModeDownscale) {
            val scale = String.format(Locale.US, "%.2f", config.downscaleFactor)
            steps += CommandStep(
                "Apply ${scale}x downscale & ${config.targetFps} FPS game mode",
                "cmd game set --downscale $scale --fps ${config.targetFps} $pkg >/dev/null 2>&1 || true; cmd game mode custom $pkg"
            )
        }

        if (config.zeroLatencyTouch) {
            steps += CommandStep(
                "Zero latency touch & 0.0x animations",
                "settings put global window_animation_scale 0.0; settings put global transition_animation_scale 0.0; settings put global animator_duration_scale 0.0; settings put secure tap_duration_threshold 0; settings put secure touch_blocking_period 0"
            )
        }

        if (config.networkDnsFix) {
            steps += CommandStep(
                "Disable WiFi background scan & set 1.1.1.1 Private DNS",
                "settings put global wifi_scan_always_enabled 0; settings put global wifi_power_save 0; settings put global private_dns_mode hostname; settings put global private_dns_specifier one.one.one.one"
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
                "settings put global ble_scan_always_enabled 0; settings put global bluetooth_disable_absolute_volume 0; settings put secure vivo_spatializer_mode 0; settings put system audio_preference_state false; settings put global is_a2dp_hd_codec_list_enable_for_bt 1"
            )
        }

        if (config.dozeWhitelist) {
            steps += CommandStep(
                "Bypass Doze & lock $pkg to active standby",
                "dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1; am set-standby-bucket $pkg active >/dev/null 2>&1"
            )
        }

        if (config.surfaceFlingerTweaks) {
            steps += CommandStep(
                "Optimize SurfaceFlinger & graphics composer",
                "setprop debug.sf.latch_unsignaled 0 2>/dev/null || true; setprop debug.sf.hw 1 2>/dev/null || true; setprop debug.enabletr 1 2>/dev/null || true"
            )
        }

        if (config.freezeCpuHogs) {
            val killCmds = CPU_HOG_PACKAGES_ON.joinToString("; ") { "am kill $it 2>/dev/null || true" }
            steps += CommandStep(
                "Freeze CPU hogs (Sync, GMS, Assistant & social apps)",
                "content call --uri content://com.android.sync/settings --method set_sync_automatically --extra value:b:0 2>/dev/null || true; " +
                    "settings put global auto_time 0 2>/dev/null || true; " +
                    "am kill com.google.android.gms 2>/dev/null || true; " +
                    "am kill com.google.android.gms.unstable 2>/dev/null || true; " +
                    "am kill com.google.android.gms.persistent 2>/dev/null || true; " +
                    "am kill com.google.android.googlequicksearchbox 2>/dev/null || true; " +
                    "am force-stop com.google.android.googlequicksearchbox 2>/dev/null || true; " +
                    "settings put secure assistant com.google.android.googlequicksearchbox/. 2>/dev/null || true; " +
                    killCmds
            )
        }

        if (config.audioHalFix) {
            steps += CommandStep(
                "Fix Audio HAL CPU overload (robotic sound fix)",
                "settings put system mute_streams_affected 0 2>/dev/null || true; " +
                    "settings put system sound_effects_enabled 0 2>/dev/null || true; " +
                    "settings put system dtmf_tone 0 2>/dev/null || true; " +
                    "settings put system lockscreen_sounds_enabled 0 2>/dev/null || true; " +
                    "settings put system haptic_feedback_enabled 0 2>/dev/null || true; " +
                    "settings put system vibrate_on_touch 0 2>/dev/null || true"
            )
        }

        if (config.ramCleanup) {
            val baseRamCmd = "settings put global cached_apps_freezer enabled 2>/dev/null || true; " +
                "settings put global restricted_networking_mode 0 2>/dev/null || true; " +
                "pm trim-caches 512M >/dev/null 2>&1 || true"
            val fullRamCmd = if (isRoot) {
                "$baseRamCmd; sync; echo 3 > /proc/sys/vm/drop_caches; echo 8192 > /proc/sys/vm/min_free_kbytes; echo 20 > /proc/sys/vm/swappiness"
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

    fun buildBoostOffSteps(config: BoostConfig, isRoot: Boolean): List<CommandStep> {
        val pkg = sanitizeIdentifier(config.targetPackage, "com.krafton.bgmilite")
        val killCmds = CPU_HOG_PACKAGES_OFF.joinToString("; ") { "am kill $it 2>/dev/null || true" }
        val steps = mutableListOf(
            CommandStep(
                "Restore account auto-sync & trim heavy tasks",
                "$killCmds; content call --uri content://com.android.sync/settings --method set_sync_automatically --extra value:b:1 2>/dev/null || true; settings put global auto_time 1 2>/dev/null || true"
            )
        )

        if (isRoot) {
            steps += CommandStep(
                "Restore default kernel VM swappiness",
                "echo 60 > /proc/sys/vm/swappiness; echo 4096 > /proc/sys/vm/min_free_kbytes"
            )
        }

        steps += CommandStep(
            "Restore Assistant, system sounds & haptics",
            "settings put secure assistant com.google.android.googlequicksearchbox/com.google.android.voiceinteract.GsaVoiceInteractionService 2>/dev/null || true; " +
                "settings put system sound_effects_enabled 1 2>/dev/null || true; " +
                "settings put system dtmf_tone 1 2>/dev/null || true; " +
                "settings put system lockscreen_sounds_enabled 1 2>/dev/null || true; " +
                "settings put system haptic_feedback_enabled 1 2>/dev/null || true; " +
                "settings put system vibrate_on_touch 1 2>/dev/null || true; " +
                "setprop debug.sf.latch_unsignaled 0 2>/dev/null || true"
        )

        if (config.coolDownBatterySaver) {
            steps += CommandStep(
                "Engage Battery Saver for rapid thermal cool-down",
                "settings put global low_power 1"
            )
        }

        steps += CommandStep(
            "Restore 90Hz display & standard game mode",
            "settings put system peak_refresh_rate 90.0; settings put system min_refresh_rate 60.0; cmd game mode standard $pkg"
        )

        steps += CommandStep(
            "Restore 1.0x animations, WiFi scan & opportunistic DNS",
            "settings put global window_animation_scale 1.0; settings put global transition_animation_scale 1.0; settings put global animator_duration_scale 1.0; " +
                "settings put global wifi_scan_always_enabled 1; settings put global wifi_power_save 120; settings put global private_dns_mode opportunistic"
        )

        steps += CommandStep(
            "Restore notification banners, BLE scan & Doze whitelist",
            "settings put global heads_up_notifications_enabled 1; settings put global ble_scan_always_enabled 1; settings put global bluetooth_disable_absolute_volume 0; " +
                "settings put secure vivo_spatializer_mode 1; settings put system audio_preference_state true; settings put global is_a2dp_hd_codec_list_enable_for_bt 1; " +
                "dumpsys deviceidle whitelist -$pkg >/dev/null 2>&1 || true"
        )

        return steps
    }

    fun buildRadioOffOnSteps(btConnected: Boolean): List<CommandStep> {
        val btStep = if (!btConnected) {
            CommandStep(
                "Bluetooth OFF (no active headset detected)",
                "settings put global bluetooth_on 0 2>/dev/null || true; svc bluetooth disable 2>/dev/null || true"
            )
        } else {
            CommandStep(
                "Keep Bluetooth ON & disable BLE background scan",
                "settings put global ble_scan_always_enabled 0 2>/dev/null || true; settings put global bluetooth_disable_absolute_volume 0 2>/dev/null || true"
            )
        }

        return listOf(
            CommandStep(
                "Keep Mobile Data ON explicitly",
                "svc data enable 2>/dev/null || true; settings put global mobile_data 1 2>/dev/null || true"
            ),
            CommandStep(
                "Turn WiFi OFF (eliminate 2.4/5GHz radio interference)",
                "svc wifi disable 2>/dev/null || true; settings put global wifi_on 0 2>/dev/null || true; settings put global wifi_scan_always_enabled 0 2>/dev/null || true"
            ),
            btStep,
            CommandStep(
                "Turn NFC OFF",
                "svc nfc disable 2>/dev/null || true"
            ),
            CommandStep(
                "Disable GPS/Location background scanning",
                "settings put secure location_mode 0 2>/dev/null || true; settings put global location_global_kill_switch 1 2>/dev/null || true"
            ),
            CommandStep(
                "Lock mobile radio tower & disable P2P wakeup scan",
                "settings put global preferred_network_mode 0 2>/dev/null || true; " +
                    "settings put global cds_mode 0 2>/dev/null || true; " +
                    "settings put global always_on_vpn_lockdown 0 2>/dev/null || true; " +
                    "settings put global wifi_p2p_pending_factory_reset 0 2>/dev/null || true; " +
                    "settings put global wifi_wakeup_enabled 0 2>/dev/null || true"
            )
        )
    }

    fun buildRadioOffOffSteps(): List<CommandStep> = listOf(
        CommandStep(
            "Restore WiFi & background scan",
            "svc wifi enable 2>/dev/null || true; settings put global wifi_on 1 2>/dev/null || true; settings put global wifi_scan_always_enabled 1 2>/dev/null || true"
        ),
        CommandStep(
            "Restore Bluetooth & BLE scan",
            "svc bluetooth enable 2>/dev/null || true; settings put global bluetooth_on 1 2>/dev/null || true; settings put global ble_scan_always_enabled 1 2>/dev/null || true"
        ),
        CommandStep(
            "Restore NFC & GPS high-accuracy mode",
            "svc nfc enable 2>/dev/null || true; settings put secure location_mode 3 2>/dev/null || true; settings put global location_global_kill_switch 0 2>/dev/null || true"
        ),
        CommandStep(
            "Restore automatic mobile network mode & WiFi wakeup",
            "settings put global preferred_network_mode 9 2>/dev/null || true; settings put global wifi_wakeup_enabled 1 2>/dev/null || true"
        )
    )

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
