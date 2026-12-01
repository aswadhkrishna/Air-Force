package com.airforce.boost

import com.airforce.boost.engine.CommandScripts
import com.airforce.boost.model.BoostConfig
import com.airforce.boost.model.CpuHogProcess
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.ExecutionMode
import com.airforce.boost.model.PrivilegeState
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
    fun buildBoostOnSteps_containsExpectedCoreTweaks() {
        val cfg = BoostConfig(
            targetPackage = "com.krafton.bgmilite",
            refreshRateHz = 60f,
            downscaleFactor = 0.65f,
            targetFps = 60
        )
        val stepsNonRoot = CommandScripts.buildBoostOnSteps(cfg, isRoot = false)
        val allCmds = stepsNonRoot.joinToString("\n") { it.command }

        assertTrue(allCmds.contains("settings put global low_power 0"))
        assertTrue(allCmds.contains("peak_refresh_rate 60.0"))
        assertTrue(allCmds.contains("cmd game set --downscale 0.65 --fps 60 com.krafton.bgmilite"))
        assertTrue(allCmds.contains("one.one.one.one"))
        assertTrue(allCmds.contains("heads_up_notifications_enabled 0"))
        assertTrue(allCmds.contains("dumpsys deviceidle whitelist +com.krafton.bgmilite"))
        assertTrue(allCmds.contains("pm trim-caches 512M"))
        assertFalse(allCmds.contains("drop_caches"))

        val stepsRoot = CommandScripts.buildBoostOnSteps(cfg, isRoot = true)
        val rootCmds = stepsRoot.joinToString("\n") { it.command }
        assertTrue(rootCmds.contains("drop_caches"))
    }

    @Test
    fun buildRadioOffOnSteps_handlesBluetoothConnectedVsDisconnected() {
        val disconnectedSteps = CommandScripts.buildRadioOffOnSteps(btConnected = false)
            .joinToString("\n") { it.command }
        assertTrue(disconnectedSteps.contains("svc data enable"))
        assertTrue(disconnectedSteps.contains("svc wifi disable"))
        assertTrue(disconnectedSteps.contains("svc bluetooth disable"))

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
    fun parseThermalAndBattery_extractsRealHalValues() {
        val thermalSample = """
            Is thermal status override: false
            Thermal Status: 2
            Current temperatures from HAL:
            Temperature{mValue=44.5, mType=0, mName=CPU, mStatus=0}
            Temperature{mValue=41.2, mType=3, mName=SKIN, mStatus=1}
            Temperature{mValue=38.0, mType=2, mName=BATTERY, mStatus=0}
        """.trimIndent()

        assertEquals(2, CommandScripts.parseThermalLevel(thermalSample))
        assertEquals(44.5f, CommandScripts.parseThermalTemperature(thermalSample, "CPU")!!, 0.01f)
        assertEquals(41.2f, CommandScripts.parseThermalTemperature(thermalSample, "SKIN")!!, 0.01f)

        val batterySample = """
            Current Battery Service state:
              level: 78
              temperature: 385
        """.trimIndent()
        assertEquals(78, CommandScripts.parseBatteryLevel(batterySample))
        assertEquals(38.5f, CommandScripts.parseBatteryTemp(batterySample)!!, 0.01f)
    }

    @Test
    fun parseGfxPingAndCpuFreqs_detectsThrottleAndPing() {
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

        val pingSample = "rtt min/avg/max/mdev = 24.1/36.4/49.8/6.2 ms"
        assertEquals(36.4f, CommandScripts.parsePingAvgMs(pingSample)!!, 0.01f)

        val (freqs, maxFreq, throttled) = CommandScripts.parseCpuFreqs("1200000,1400000", "2400000")
        assertEquals(2, freqs.size)
        assertEquals(2400000L, maxFreq)
        assertTrue(throttled)
    }

    @Test
    fun analyzeSession_reportsThermalAndPingRootCauses() {
        val snaps = List(4) {
            TelemetrySnapshot(
                cpuTempC = 46.5f,
                skinTempC = 43.0f,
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
}
