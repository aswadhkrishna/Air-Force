package com.airforce.boost

import com.airforce.boost.engine.CommandScripts
import com.airforce.boost.engine.ThermalSensorType
import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.BoostSnapshot
import com.airforce.boost.model.BtConnectionDetection
import com.airforce.boost.model.CpuHogProcess
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.ExecutionMode
import com.airforce.boost.model.FindingSeverity
import com.airforce.boost.model.PrivilegeState
import com.airforce.boost.model.RadioSnapshot
import com.airforce.boost.model.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandScriptsTest {

    @Test
    fun sanitizeIdentifier_removesShellMetacharacters() {
        val cleaned = CommandScripts.sanitizeIdentifier("com.krafton.bgmilite; rm -rf /", "fallback")
        assertEquals("com.krafton.bgmilitermrf", cleaned)
        assertFalse(cleaned.contains(";"))
        assertFalse(cleaned.contains(" "))
        assertFalse(cleaned.contains("/"))
    }

    @Test
    fun buildBoostOnSteps_containsExpectedCoreTweaksAndSafeDefaults() {
        val cfg = BoostConfig(
            targetPackage = "com.krafton.bgmilite",
            refreshRateHz = 60f,
            downscaleFactor = 0.65f,
            targetFps = 60
        )
        assertFalse(cfg.cloudflarePrivateDns)
        assertFalse(cfg.freezeCpuHogs)
        assertFalse(cfg.autoRadioOffOnBoost)
        assertFalse(cfg.rootVmTweaks)

        val stepsNonRoot = CommandScripts.buildBoostOnSteps(cfg, isRoot = false)
        val allCmds = stepsNonRoot.joinToString("\n") { it.command }

        assertTrue(allCmds.contains("settings put global low_power 0"))
        assertTrue(allCmds.contains("peak_refresh_rate 60.0"))
        assertTrue(allCmds.contains("cmd game set --downscale 0.65 --fps 60 'com.krafton.bgmilite'"))
        assertFalse(allCmds.contains("one.one.one.one"))
        assertFalse(allCmds.contains("am kill"))
        assertFalse(allCmds.contains("debug.sf."))
        assertFalse(allCmds.contains("debug.enabletr"))
        assertTrue(allCmds.contains("heads_up_notifications_enabled 0"))
        assertTrue(allCmds.contains("dumpsys deviceidle whitelist '+com.krafton.bgmilite'"))
        assertTrue(allCmds.contains("pm trim-caches 512M"))
        assertFalse(allCmds.contains("auto_time"))
        assertFalse(allCmds.contains("assistant"))
        assertFalse(allCmds.contains("com.android.sync"))
        assertFalse(allCmds.contains("cached_apps_freezer"))
        assertFalse(allCmds.contains("drop_caches"))
        assertFalse(allCmds.contains("min_free_kbytes"))

        val stepsOptInRoot = CommandScripts.buildBoostOnSteps(
            cfg.copy(cloudflarePrivateDns = true, freezeCpuHogs = true, rootVmTweaks = true),
            isRoot = true
        )
        val rootCmds = stepsOptInRoot.joinToString("\n") { it.command }
        assertTrue(rootCmds.contains("one.one.one.one"))
        assertTrue(rootCmds.contains("am kill 'com.google.android.youtube'"))
        assertTrue(rootCmds.contains("/proc/sys/vm/min_free_kbytes"))
        assertTrue(rootCmds.contains("/proc/sys/vm/swappiness"))
        assertFalse(rootCmds.contains("drop_caches"))
    }

    @Test
    fun shellQuoting_protectsDollarSignAndSingleQuotes() {
        assertEquals("'com.example.App\$Inner'", CommandScripts.shellQuote("com.example.App\$Inner"))
        assertEquals("'it'\\''s'", CommandScripts.shellQuote("it's"))

        val launchCmd = CommandScripts.buildLaunchGameCommand(
            BoostConfig(
                targetPackage = "com.example.game",
                targetActivity = "com.example.game.MainActivity\$Inner"
            )
        )
        assertTrue(launchCmd.contains("'com.example.game/com.example.game.MainActivity\$Inner'"))
        assertTrue(launchCmd.contains("monkey -p 'com.example.game'"))
    }

    @Test
    fun commandSteps_neverChainUnrelatedCommandsWithSemicolon() {
        val cfg = BoostConfig()
        val steps = CommandScripts.buildBoostOnSteps(cfg, isRoot = true) +
            CommandScripts.buildBoostOffSteps(cfg, isRoot = true, snapshot = BoostSnapshot(targetPackage = cfg.targetPackage)) +
            CommandScripts.buildRadioOffOnSteps(btConnected = false) +
            CommandScripts.buildRadioOffOffSteps(RadioSnapshot(wifiOn = true, bluetoothOn = true, nfcOn = true))

        assertTrue(steps.isNotEmpty())
        steps.forEach { step ->
            assertFalse("Step '${step.label}' must not chain with ';': ${step.command}", step.command.contains(";"))
        }
    }

    @Test
    fun privilegeState_isRootBackendOnlyTrueWhenActiveBackendIsRoot() {
        val adbWithRootAvailable = PrivilegeState(
            adbConnected = true,
            adbUid = 2000,
            rootAvailable = true,
            preferredMode = ExecutionMode.AUTO
        )
        assertEquals(ExecutionBackend.ADB, adbWithRootAvailable.activeBackend)
        assertFalse(adbWithRootAvailable.isRootBackend)

        val shizukuWithRootAvailable = PrivilegeState(
            shizukuServiceBound = true,
            rootAvailable = true,
            preferredMode = ExecutionMode.AUTO
        )
        assertEquals(ExecutionBackend.SHIZUKU, shizukuWithRootAvailable.activeBackend)
        assertFalse(shizukuWithRootAvailable.isRootBackend)

        val rootActive = PrivilegeState(
            adbConnected = true,
            rootAvailable = true,
            preferredMode = ExecutionMode.ROOT
        )
        assertEquals(ExecutionBackend.ROOT, rootActive.activeBackend)
        assertTrue(rootActive.isRootBackend)
    }

    @Test
    fun buildBoostOffSteps_restoresSavedOriginalsWithoutHardcodedDefaults() {
        val cfg = BoostConfig(coolDownBatterySaver = false)
        val emptyRestore = CommandScripts.buildBoostOffSteps(cfg, isRoot = true, snapshot = BoostSnapshot())
            .joinToString("\n") { it.command }
        assertFalse(emptyRestore.contains("90.0"))
        assertFalse(emptyRestore.contains("60.0"))
        assertFalse(emptyRestore.contains("opportunistic"))
        assertFalse(emptyRestore.contains("GsaVoiceInteractionService"))
        assertFalse(emptyRestore.contains("4096"))
        assertFalse(emptyRestore.contains("auto_time"))

        val snapshot = BoostSnapshot(
            targetPackage = "com.pubg.imobile",
            lowPower = "0",
            peakRefreshRate = "120.0",
            minRefreshRate = "30.0",
            gameMode = "performance",
            windowAnimationScale = "0.5",
            transitionAnimationScale = "0.5",
            animatorDurationScale = "0.5",
            tapDurationThreshold = "100",
            touchBlockingPeriod = "250",
            wifiScanAlwaysEnabled = "0",
            wifiPowerSave = "60",
            privateDnsMode = "hostname",
            privateDnsSpecifier = "dns.google",
            headsUpNotificationsEnabled = "1",
            bleScanAlwaysEnabled = "0",
            wasDeviceIdleWhitelisted = false,
            standbyBucket = "working_set",
            muteStreamsAffected = "46",
            soundEffectsEnabled = "1",
            dtmfTone = "0",
            lockscreenSoundsEnabled = "1",
            hapticFeedbackEnabled = "1",
            vibrateOnTouch = "0",
            vmSwappiness = "100",
            vmMinFreeKbytes = "16384"
        )
        val cmds = CommandScripts.buildBoostOffSteps(cfg, isRoot = true, snapshot = snapshot)
            .joinToString("\n") { it.command }

        assertTrue(cmds.contains("peak_refresh_rate '120.0'"))
        assertTrue(cmds.contains("min_refresh_rate '30.0'"))
        assertTrue(cmds.contains("cmd game mode 'performance' 'com.pubg.imobile'"))
        assertTrue(cmds.contains("tap_duration_threshold '100'"))
        assertTrue(cmds.contains("touch_blocking_period '250'"))
        assertTrue(cmds.contains("private_dns_mode 'hostname'"))
        assertTrue(cmds.contains("private_dns_specifier 'dns.google'"))
        assertTrue(cmds.contains("mute_streams_affected '46'"))
        assertTrue(cmds.contains("dtmf_tone '0'"))
        assertTrue(cmds.contains("vibrate_on_touch '0'"))
        assertTrue(cmds.contains("dumpsys deviceidle whitelist '-com.pubg.imobile'"))
        assertTrue(cmds.contains("am set-standby-bucket 'com.pubg.imobile' 'working_set'"))
        assertTrue(cmds.contains("echo 100 > /proc/sys/vm/swappiness"))
        assertTrue(cmds.contains("echo 16384 > /proc/sys/vm/min_free_kbytes"))
    }

    @Test
    fun buildBoostOffSteps_preservesExistingWhitelistAndDeletesUnsetKeys() {
        val snapshot = BoostSnapshot(
            targetPackage = "com.krafton.bgmilite",
            wasDeviceIdleWhitelisted = true,
            privateDnsMode = BoostSnapshot.UNSET,
            privateDnsSpecifier = BoostSnapshot.UNSET,
            tapDurationThreshold = BoostSnapshot.UNSET
        )
        val cmds = CommandScripts.buildBoostOffSteps(BoostConfig(), isRoot = false, snapshot = snapshot)
            .joinToString("\n") { it.command }

        assertFalse(cmds.contains("dumpsys deviceidle whitelist -"))
        assertTrue(cmds.contains("settings delete global private_dns_mode"))
        assertTrue(cmds.contains("settings delete global private_dns_specifier"))
        assertTrue(cmds.contains("settings delete secure tap_duration_threshold"))
    }

    @Test
    fun buildRadioOffOffSteps_restoresSavedOriginalsAndLeavesOffRadiosOff() {
        val snapshotAllOff = RadioSnapshot(
            mobileDataOn = true,
            wifiOn = false,
            wifiWasPreserved = false,
            bluetoothOn = false,
            btWasKeptOn = false,
            nfcOn = false,
            locationMode = "0",
            locationGlobalKillSwitch = "0"
        )
        val cmdsOff = CommandScripts.buildRadioOffOffSteps(snapshotAllOff).joinToString("\n") { it.command }
        assertFalse(cmdsOff.contains("svc wifi enable"))
        assertFalse(cmdsOff.contains("svc bluetooth enable"))
        assertFalse(cmdsOff.contains("svc nfc enable"))
        assertFalse(cmdsOff.contains("location_mode '3'"))
        assertTrue(cmdsOff.contains("location_mode '0'"))

        val snapshotAllOn = RadioSnapshot(
            mobileDataOn = false,
            wifiOn = true,
            wifiWasPreserved = false,
            bluetoothOn = true,
            btWasKeptOn = false,
            nfcOn = true,
            locationMode = "1"
        )
        val cmdsOn = CommandScripts.buildRadioOffOffSteps(snapshotAllOn).joinToString("\n") { it.command }
        assertTrue(cmdsOn.contains("svc wifi enable"))
        assertTrue(cmdsOn.contains("svc bluetooth enable"))
        assertTrue(cmdsOn.contains("svc nfc enable"))
        assertTrue(cmdsOn.contains("svc data disable"))
        assertTrue(cmdsOn.contains("location_mode '1'"))
    }

    @Test
    fun buildRadioOffOnSteps_handlesBluetoothConnectedDisconnectedUncertainAndMobileData() {
        val disconnectedSteps = CommandScripts.buildRadioOffOnSteps(btConnected = false)
            .joinToString("\n") { it.command }
        assertTrue(disconnectedSteps.contains("svc data enable"))
        assertTrue(disconnectedSteps.contains("svc wifi disable"))
        assertTrue(disconnectedSteps.contains("svc bluetooth disable"))
        assertFalse(disconnectedSteps.contains("preferred_network_mode"))
        assertFalse(disconnectedSteps.contains("cds_mode"))
        assertFalse(disconnectedSteps.contains("always_on_vpn_lockdown"))
        assertFalse(disconnectedSteps.contains("wifi_p2p_pending_factory_reset"))

        val uncertainBtSteps = CommandScripts.buildRadioOffOnSteps(
            btConnected = false,
            mobileDataOn = false,
            btDetection = BtConnectionDetection.UNCERTAIN,
            bluetoothOn = true
        ).joinToString("\n") { it.command }
        assertFalse(uncertainBtSteps.contains("svc bluetooth disable"))
        assertFalse(uncertainBtSteps.contains("svc data enable"))
        assertFalse(uncertainBtSteps.contains("mobile_data 1"))
        assertTrue(uncertainBtSteps.contains("ble_scan_always_enabled 0"))

        val connectedSteps = CommandScripts.buildRadioOffOnSteps(btConnected = true)
            .joinToString("\n") { it.command }
        assertTrue(connectedSteps.contains("ble_scan_always_enabled 0"))
        assertFalse(connectedSteps.contains("svc bluetooth disable"))

        val preserveWifiSteps = CommandScripts.buildRadioOffOnSteps(btConnected = true, preserveWifi = true)
            .joinToString("\n") { it.command }
        assertFalse(preserveWifiSteps.contains("svc wifi disable"))
        assertFalse(preserveWifiSteps.contains("wifi_on 0"))
        assertTrue(preserveWifiSteps.contains("wifi_scan_always_enabled 0"))
    }

    @Test
    fun detectBluetoothConnection_returnsUncertainWhenProbesFailOrBlank() {
        assertEquals(
            BtConnectionDetection.UNCERTAIN,
            CommandScripts.detectBluetoothConnection("1", "", "AdapterProperties")
        )
        assertEquals(
            BtConnectionDetection.UNCERTAIN,
            CommandScripts.detectBluetoothConnection("1", "Devices: speaker", "")
        )
        assertEquals(
            BtConnectionDetection.UNCERTAIN,
            CommandScripts.detectBluetoothConnection("1", "Devices: speaker", "Permission Denial: dumpsys")
        )
        assertEquals(
            BtConnectionDetection.CONNECTED,
            CommandScripts.detectBluetoothConnection("1", "Devices: bt_a2dp", "state=connected")
        )
        assertEquals(
            BtConnectionDetection.DISCONNECTED,
            CommandScripts.detectBluetoothConnection("1", "Devices: speaker", "BluetoothManagerService enabled: true")
        )
    }

    @Test
    fun parseThermalAndBattery_extractsRealHalValuesAndMatchesByMType() {
        val thermalSample = """
            Is thermal status override: false
            Thermal Status: 2
            Current temperatures from HAL:
            Temperature{mValue=44.5, mType=0, mName=tsens_tz_sensor1, mStatus=0}
            Temperature{mValue=41.2, mType=3, mName=xo-therm-adc, mStatus=1}
            Temperature{mValue=38.0, mType=2, mName=battery, mStatus=0}
            Temperature{mValue=51.0, mType=1, mName=gpuss-0, mStatus=0}
        """.trimIndent()

        assertEquals(2, CommandScripts.parseThermalLevel(thermalSample))
        assertEquals(44.5f, CommandScripts.parseThermalTemperature(thermalSample, ThermalSensorType.CPU)!!, 0.01f)
        assertEquals(51.0f, CommandScripts.parseThermalTemperature(thermalSample, ThermalSensorType.GPU)!!, 0.01f)
        assertEquals(38.0f, CommandScripts.parseThermalTemperature(thermalSample, ThermalSensorType.BATTERY)!!, 0.01f)
        assertEquals(41.2f, CommandScripts.parseThermalTemperature(thermalSample, ThermalSensorType.SKIN)!!, 0.01f)
        assertEquals(44.5f, CommandScripts.parseThermalTemperature(thermalSample, "CPU")!!, 0.01f)
        assertEquals(41.2f, CommandScripts.parseThermalTemperature(thermalSample, "SKIN")!!, 0.01f)

        // Case-insensitive name fallback when mType does not match
        val fallbackSample = """
            Current temperatures from HAL:
            Temperature{mValue=47.3, mType=99, mName=cpu-0-0, mStatus=0}
        """.trimIndent()
        assertEquals(47.3f, CommandScripts.parseThermalTemperature(fallbackSample, "CPU")!!, 0.01f)

        val batterySample = """
            Current Battery Service state:
              level: 78
              temperature: 385
        """.trimIndent()
        assertEquals(78, CommandScripts.parseBatteryLevel(batterySample))
        assertEquals(38.5f, CommandScripts.parseBatteryTemp(batterySample)!!, 0.01f)
    }

    @Test
    fun parseGfxPingGameModeAndCpuFreqs_detectsThrottleAndNeverFlagsIdle() {
        val gfxSample = """
            Total frames rendered: 1200
            Janky frames: 24 (2.00%)
            Slow UI thread: 5
            Slow bitmap uploads: 2
        """.trimIndent()
        val (total, janky, slow) = CommandScripts.parseGfxInfo(gfxSample)
        assertEquals(1200, total)
        assertEquals(24, janky)
        assertEquals(5, slow.first)
        assertEquals(2, slow.second)

        assertEquals(
            "custom",
            CommandScripts.parseGameMode("com.krafton.bgmilite current mode: custom, available game modes: [standard,custom]")
        )
        assertEquals("unknown", CommandScripts.parseGameMode("Package not found"))

        val pingSample = "rtt min/avg/max/mdev = 24.1/36.4/49.8/6.2 ms"
        assertEquals(36.4f, CommandScripts.parsePingAvgMs(pingSample)!!, 0.01f)

        // Idle low scaling_cur_freq with uncapped scaling_max_freq == cpuinfo_max_freq must NOT count as throttled
        val (idleFreqs, idleMax, idleThrottled) = CommandScripts.parseCpuFreqs(
            curFreqsRaw = "300000\n300000",
            scalingMaxRaw = "2400000\n2400000",
            cpuinfoMaxRaw = "2400000\n2400000"
        )
        assertEquals(2, idleFreqs.size)
        assertEquals(2400000L, idleMax)
        assertFalse(idleThrottled)

        // Thermal cap: scaling_max_freq capped below 90% of cpuinfo_max_freq IS throttled
        val (_, _, cappedThrottled) = CommandScripts.parseCpuFreqs(
            curFreqsRaw = "1400000\n1400000",
            scalingMaxRaw = "2400000\n1400000",
            cpuinfoMaxRaw = "2400000\n2400000"
        )
        assertTrue(cappedThrottled)
    }

    @Test
    fun analyzeSession_reportsThermalAndPingRootCausesAndNonCriticalUiJank() {
        val normalGamingSnaps = List(4) {
            TelemetrySnapshot(cpuTempC = 62.0f, skinTempC = 41.0f, thermalLevel = 0, pingMs = 35f, jankyFrames = 0)
        }
        val normalReport = CommandScripts.analyzeSession(normalGamingSnaps)
        assertEquals(0, normalReport.highTempCount)

        val snaps = List(4) {
            TelemetrySnapshot(
                cpuTempC = 78.5f,
                skinTempC = 46.0f,
                thermalLevel = 2,
                cpuThrottled = true,
                pingMs = 95f,
                jankyFrames = 18,
                topCpuHogs = listOf(CpuHogProcess("com.facebook.services", 22.0f))
            )
        }
        val report = CommandScripts.analyzeSession(snaps)
        assertEquals(4, report.totalSnapshots)
        assertEquals(4, report.throttleCount)
        assertEquals(4, report.highTempCount)
        assertEquals(4, report.highPingCount)
        assertEquals(4, report.highJankCount)
        assertEquals("com.facebook.services", report.topHogName)
        assertNotNull(report.findings.firstOrNull { it.category == "THERMAL THROTTLE" })
        val uiJankFinding = report.findings.firstOrNull { it.category == "UI-THREAD FRAMES" }
        assertNotNull(uiJankFinding)
        assertEquals(FindingSeverity.INFO, uiJankFinding!!.severity)
        assertTrue(uiJankFinding.summary.contains("UI-thread frames (not game FPS)"))
    }

    @Test
    fun analyzeSession_emptyHistoryReturnsZeroedReport() {
        val report = CommandScripts.analyzeSession(emptyList())
        assertEquals(0, report.totalSnapshots)
        assertNull(report.topHogName)
        assertTrue(report.findings.isEmpty())
    }

    @Test
    fun boostAndRadioSteps_doNotSwallowErrorsWithOrTrue() {
        val cfg = BoostConfig()
        val boostCmds = CommandScripts.buildBoostOnSteps(cfg, isRoot = false).joinToString("\n") { it.command }
        val radioCmds = CommandScripts.buildRadioOffOnSteps(btConnected = false).joinToString("\n") { it.command }
        assertFalse(boostCmds.contains("|| true"))
        assertFalse(radioCmds.contains("|| true"))
        assertFalse(radioCmds.contains("2>/dev/null"))
    }

    @Test
    fun privilegeState_resolvesAdbBeforeShizukuAndRoot() {
        val autoAdb = PrivilegeState(
            adbConnected = true,
            adbUid = 2000,
            shizukuServiceBound = true,
            rootAvailable = true,
            preferredMode = ExecutionMode.AUTO
        )
        assertEquals(ExecutionBackend.ADB, autoAdb.activeBackend)
        assertTrue(autoAdb.isPrivileged)

        val adbDisconnectedExplicit = PrivilegeState(
            adbConnected = false,
            shizukuServiceBound = true,
            preferredMode = ExecutionMode.ADB
        )
        assertEquals(ExecutionBackend.LOCAL, adbDisconnectedExplicit.activeBackend)
        assertFalse(adbDisconnectedExplicit.isPrivileged)
    }

    @Test
    fun isRootGating_excludesRootVmStepsWhenNotRoot() {
        val cfg = BoostConfig(rootVmTweaks = true)
        val nonRootBoostCmds = CommandScripts.buildBoostOnSteps(cfg, isRoot = false)
            .joinToString("\n") { it.command }
        assertFalse(nonRootBoostCmds.contains("/proc/sys/vm/"))
        assertFalse(nonRootBoostCmds.contains("swappiness"))
        assertFalse(nonRootBoostCmds.contains("min_free_kbytes"))

        val snapshotWithVm = BoostSnapshot(
            targetPackage = cfg.targetPackage,
            vmSwappiness = "60",
            vmMinFreeKbytes = "16384"
        )
        val nonRootRestoreCmds = CommandScripts.buildBoostOffSteps(cfg, isRoot = false, snapshot = snapshotWithVm)
            .joinToString("\n") { it.command }
        assertFalse(nonRootRestoreCmds.contains("/proc/sys/vm/"))

        val rootRestoreCmds = CommandScripts.buildBoostOffSteps(cfg, isRoot = true, snapshot = snapshotWithVm)
            .joinToString("\n") { it.command }
        assertTrue(rootRestoreCmds.contains("echo 60 > /proc/sys/vm/swappiness"))
        assertTrue(rootRestoreCmds.contains("echo 16384 > /proc/sys/vm/min_free_kbytes"))
    }

    @Test
    fun shellQuoting_escapesCommandSubstitutionAndEmptyStrings() {
        assertEquals("''", CommandScripts.shellQuote(""))
        assertEquals("'\$(id); `rm`'", CommandScripts.shellQuote("\$(id); `rm`"))
    }

    @Test
    fun parseCpuFreqs_checksNinetyPercentBoundaryAndMissingCpuinfoMax() {
        // Exactly 90% of 2400000 = 2160000 -> NOT throttled (strictly `< 90%`)
        val (_, _, atBoundary) = CommandScripts.parseCpuFreqs(
            curFreqsRaw = "1200000",
            scalingMaxRaw = "2160000",
            cpuinfoMaxRaw = "2400000"
        )
        assertFalse(atBoundary)

        // Just below 90% -> throttled
        val (_, _, belowBoundary) = CommandScripts.parseCpuFreqs(
            curFreqsRaw = "1200000",
            scalingMaxRaw = "2159999",
            cpuinfoMaxRaw = "2400000"
        )
        assertTrue(belowBoundary)

        // Missing cpuinfo_max_freq -> never falsely flagged as throttled
        val (_, maxFromScaling, missingCpuinfo) = CommandScripts.parseCpuFreqs(
            curFreqsRaw = "300000",
            scalingMaxRaw = "1800000",
            cpuinfoMaxRaw = ""
        )
        assertEquals(1800000L, maxFromScaling)
        assertFalse(missingCpuinfo)
    }

    @Test
    fun parseThermalTemperature_prefersMTypeOverNameAndStopsAtCachedSection() {
        val sample = """
            Current temperatures from HAL:
            Temperature{mValue=49.5, mType=0, mName=xo-therm-adc, mStatus=0}
            Temperature{mValue=39.1, mType=3, mName=cpu-therm, mStatus=0}
            Cached temperatures:
            Temperature{mValue=99.0, mType=0, mName=cpu-cached, mStatus=0}
        """.trimIndent()

        // mType=0 (CPU) must win even though mName says xo-therm-adc; cached 99.0 must be ignored
        assertEquals(49.5f, CommandScripts.parseThermalTemperature(sample, ThermalSensorType.CPU)!!, 0.01f)
        // mType=3 (SKIN) must win even though mName says cpu-therm
        assertEquals(39.1f, CommandScripts.parseThermalTemperature(sample, ThermalSensorType.SKIN)!!, 0.01f)
    }

    @Test
    fun parseGameMode_handlesAllStandardModesAndBlankInput() {
        assertEquals("standard", CommandScripts.parseGameMode("current mode: standard, available game modes: [standard]"))
        assertEquals("performance", CommandScripts.parseGameMode("com.pubg.imobile current mode: performance\r\n"))
        assertEquals("battery", CommandScripts.parseGameMode("current mode: battery"))
        assertEquals("unknown", CommandScripts.parseGameMode(""))
    }

    @Test
    fun parseGfxInfo_handlesPartialZeroAndBlankInputs() {
        val (total, janky, slow) = CommandScripts.parseGfxInfo(
            """
            Total frames rendered: 450
            Janky frames: 0 (0.00%)
            """.trimIndent()
        )
        assertEquals(450, total)
        assertEquals(0, janky)
        assertNull(slow.first)
        assertNull(slow.second)

        val (blankTotal, blankJanky, blankSlow) = CommandScripts.parseGfxInfo("")
        assertNull(blankTotal)
        assertNull(blankJanky)
        assertNull(blankSlow.first)
        assertNull(blankSlow.second)
    }
}
