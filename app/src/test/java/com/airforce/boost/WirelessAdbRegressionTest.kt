package com.airforce.boost

import com.airforce.boost.model.AdbConnectionState
import com.airforce.boost.shell.AdbEndpointFormState
import com.airforce.boost.shell.AdbShellV2Protocol
import com.airforce.boost.shell.DirectAdbManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WirelessAdbRegressionTest {

    // ─── 1. ADB peer sends CLSE after valid output ───────────────────────────

    @Test
    fun peerClseAfterValidOutput_verifiesUid2000AndSucceeds() = runBlocking {
        val backend = FakeAdbBackend { dest ->
            assertEquals("shell,v2,raw:id -u", dest)
            val payload = shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") +
                shellV2ExitFrame(0)
            FakeStream(payload)
        }
        val manager = newManager(backend)

        val res = manager.connectDirect("10.70.151.147", "46773")
        assertTrue("Expected connectDirect to succeed, got: ${res.exceptionOrNull()}", res.isSuccess)
        assertTrue(manager.adbState.value.isConnected)
        assertEquals(2000, manager.adbState.value.shellUid)
        assertEquals(46773, manager.adbState.value.connectedPort)
    }

    // ─── 2. ADB peer sends CLSE before output is consumed ────────────────────

    @Test
    fun peerClseBeforeOutputConsumed_deliversQueuedOutputThenEof() = runBlocking {
        val preClosedStream = FakeStream(
            payloadBytes = shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0),
            pendingCloseInitially = true
        )
        val backend = FakeAdbBackend { preClosedStream }
        val manager = newManager(backend)

        val res = manager.connectDirect("10.70.151.147", "46773")
        assertTrue(res.isSuccess)
        assertEquals(2000, manager.adbState.value.shellUid)
    }

    // ─── 3. Short commands returning minimal output ──────────────────────────

    @Test
    fun shortCommandsReturningMinimalOutput_succeedWithoutStreamClosedError() = runBlocking {
        val backend = FakeAdbBackend { dest ->
            when {
                dest.endsWith("id -u") -> FakeStream(
                    shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0)
                )
                dest.endsWith("settings put global low_power 0") -> FakeStream(
                    shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "ok\n") + shellV2ExitFrame(0)
                )
                else -> FakeStream(shellV2ExitFrame(0))
            }
        }
        val manager = newManager(backend)
        assertTrue(manager.connectDirect("10.70.151.147", "46773").isSuccess)

        val shortRes = manager.execShell("settings put global low_power 0")
        assertTrue(shortRes.isSuccess)
        assertEquals("ok", shortRes.stdout)
        assertEquals("", shortRes.stderr)
    }

    // ─── 4. Empty command output ─────────────────────────────────────────────

    @Test
    fun emptyCommandOutput_returnsZeroExitWithEmptyStdoutAndStderr() = runBlocking {
        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                FakeStream(shellV2ExitFrame(0))
            }
        }
        val manager = newManager(backend)
        assertTrue(manager.connectDirect("10.70.151.147", "46773").isSuccess)

        val emptyRes = manager.execShell("true")
        assertEquals(0, emptyRes.exitCode)
        assertEquals("", emptyRes.stdout)
        assertEquals("", emptyRes.stderr)
    }

    // ─── 5. stdout and stderr handling (including arbitrary chunking) ─────────

    @Test
    fun shellV2_separatesStdoutAndStderrAcrossArbitraryByteChunks() {
        val wire = shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "line1\n") +
            shellV2Frame(AdbShellV2Protocol.ID_STDERR, "warn: thermal\n") +
            shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "line2\n") +
            shellV2ExitFrame(0)

        // Feed 1 byte per read() call to verify header/payload reassembly across chunks
        val chunkedInput = OneByteAtATimeInputStream(wire)
        val result = AdbShellV2Protocol.readShellV2Result(chunkedInput)

        assertEquals(0, result.exitCode)
        assertEquals("line1\nline2", result.stdout)
        assertEquals("warn: thermal", result.stderr)
    }

    // ─── 6. Non-zero command exit status ─────────────────────────────────────

    @Test
    fun nonZeroExitStatus_preservesExactExitCodeAndStderr() = runBlocking {
        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                FakeStream(
                    shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "partial\n") +
                        shellV2Frame(AdbShellV2Protocol.ID_STDERR, "Permission denied\n") +
                        shellV2ExitFrame(13)
                )
            }
        }
        val manager = newManager(backend)
        assertTrue(manager.connectDirect("10.70.151.147", "46773").isSuccess)

        val res = manager.execShell("setprop persist.sys.test 1")
        assertFalse(res.isSuccess)
        assertEquals(13, res.exitCode)
        assertEquals("partial", res.stdout)
        assertEquals("Permission denied", res.stderr)
    }

    // ─── 7. Dynamic mDNS connection port updates ─────────────────────────────

    @Test
    fun dynamicMdnsPortUpdates_refreshesStalePortUnlessActivelyFocused() {
        var form = AdbEndpointFormState()

        // First mDNS discovery
        val state1 = AdbConnectionState(
            isScanningMdns = true,
            discoveredHost = "10.70.151.147",
            discoveredConnectPort = 44755
        )
        form = form.syncWithDiscovery(state1)
        assertEquals("10.70.151.147", form.hostInput)
        assertEquals("44755", form.connectPortInput)

        // User clears or edits connect port previously, then loses focus
        form = form.withConnectPortChanged("44000")
        assertTrue(form.connectPortManualOverride)

        // Same stale mDNS result while manual override is active does not overwrite
        form = form.syncWithDiscovery(state1)
        assertEquals("44000", form.connectPortInput)

        // While user is actively focused, a new mDNS port does not clobber typing
        val state2 = state1.copy(discoveredConnectPort = 46773)
        form = form.syncWithDiscovery(state2, connectPortFocused = true)
        assertEquals("44000", form.connectPortInput)

        // Once focus leaves, the new authoritative mDNS port updates the field
        form = form.syncWithDiscovery(state2, connectPortFocused = false)
        assertEquals("46773", form.connectPortInput)
        assertFalse(form.connectPortManualOverride)

        // When discovery stops / service lost, stale mDNS port clears
        val stopped = AdbConnectionState(isScanningMdns = false)
        form = form.syncWithDiscovery(stopped)
        assertEquals("", form.connectPortInput)
        assertEquals("127.0.0.1", form.hostInput)
    }

    // ─── 8. Pairing port and connection port separation ──────────────────────

    @Test
    fun pairingAndConnectPorts_remainStrictlySeparated() = runBlocking {
        var form = AdbEndpointFormState()
        val discoveryState = AdbConnectionState(
            isScanningMdns = true,
            discoveredHost = "10.70.151.147",
            discoveredPairingPort = 45375,
            discoveredConnectPort = 46773
        )
        form = form.syncWithDiscovery(discoveryState)
        assertEquals("45375", form.pairingPortInput)
        assertEquals("46773", form.connectPortInput)

        // Pairing dialog closes -> pairing port clears, connect port stays intact
        form = form.syncWithDiscovery(discoveryState.copy(discoveredPairingPort = null))
        assertEquals("", form.pairingPortInput)
        assertEquals("46773", form.connectPortInput)

        // Manager rejects connecting directly to a known pairing port
        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                FakeStream(shellV2ExitFrame(0))
            }
        }
        var callbacksRef: DirectAdbManager.AdbDiscoveryCallbacks? = null
        val manager = DirectAdbManager(
            transport = backend,
            discoveryFactory = { cb ->
                callbacksRef = cb
                object : DirectAdbManager.AdbDiscoveryHandle {
                    override fun start() {}
                    override fun restart() {}
                    override fun stop() {}
                }
            },
            logger = { _, _, _ -> }
        )
        manager.startMdnsDiscovery()
        val cb = requireNotNull(callbacksRef)
        cb.onPairingDiscovered("10.70.151.147", 45375)
        cb.onConnectDiscovered("10.70.151.147", 46773, true)

        val badConnect = manager.connectDirect("10.70.151.147", "45375")
        assertTrue(badConnect.isFailure)
        assertTrue(badConnect.exceptionOrNull()!!.message!!.contains("Pairing port"))
        assertEquals(0, backend.connectAttempts)

        // Pair & Connect pairs on 45375 and connects on 46773 (never connects on 45375)
        val pairedRes = manager.pairAndConnect("10.70.151.147", "45375", "123456")
        assertTrue("Expected pairAndConnect to succeed: ${pairedRes.exceptionOrNull()}", pairedRes.isSuccess)
        assertTrue(manager.adbState.value.isPaired)
        assertTrue(manager.adbState.value.isConnected)
        assertEquals(2000, manager.adbState.value.shellUid)
        assertEquals(45375, backend.lastPairedPort)
        assertEquals(46773, backend.lastConnectPort)
    }

    // ─── 9. Auto-Connect after discovery refresh + UID 2000 enforcement ──────

    @Test
    fun autoConnectAfterDiscoveryRefresh_usesLatestEndpointAndVerifiesUid2000() = runBlocking {
        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                FakeStream(shellV2ExitFrame(0))
            }
        }
        val restartCount = AtomicInteger(0)
        val manager = DirectAdbManager(
            transport = backend,
            discoveryFactory = { cb ->
                object : DirectAdbManager.AdbDiscoveryHandle {
                    override fun start() {
                        cb.onConnectDiscovered("10.70.151.147", 44755, true)
                    }
                    override fun restart() {
                        val n = restartCount.incrementAndGet()
                        val freshPort = if (n == 1) 46773 else 47111
                        cb.onConnectDiscovered("10.70.151.147", freshPort, true)
                    }
                    override fun stop() {}
                }
            },
            logger = { _, _, _ -> }
        )

        manager.startMdnsDiscovery()
        assertEquals(44755, manager.adbState.value.discoveredConnectPort)

        // Auto-Connect triggers fresh discovery and connects to 46773, NOT stale 44755
        val res = manager.autoConnect()
        assertTrue(res.isSuccess)
        assertEquals(46773, backend.lastConnectPort)
        assertEquals(46773, manager.adbState.value.connectedPort)
        assertEquals(2000, manager.adbState.value.shellUid)

        // Security check: non-2000 UID must be rejected and never claim UID 2000
        val unprivilegedBackend = FakeAdbBackend {
            FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "10234\n") + shellV2ExitFrame(0))
        }
        val strictMgr = newManager(unprivilegedBackend)
        val rejected = strictMgr.connectDirect("10.70.151.147", "46773")
        assertTrue(rejected.isFailure)
        assertFalse(strictMgr.adbState.value.isConnected)
        assertEquals(-1, strictMgr.adbState.value.shellUid)
        assertTrue(rejected.exceptionOrNull()!!.message!!.contains("expected UID 2000"))
    }

    // ─── 10. Socket timeout and connection refusal ───────────────────────────

    @Test
    fun socketTimeoutAndConnectionRefusal_surfaceRealRootCause() = runBlocking {
        // Wrapped ConnectException (like old libadb new IOException().initCause(ConnectException))
        val refusedBackend = FakeAdbBackend(
            connectBehavior = { _, _ ->
                throw IOException().initCause(ConnectException("failed to connect to /10.70.151.147 (port 45375): ECONNREFUSED"))
            },
            pairBehavior = { _, _, _ ->
                throw ConnectException("failed to connect to /10.70.151.147 (port 45375): ECONNREFUSED")
            }
        )
        val manager = newManager(refusedBackend)

        val pairErr = manager.pairAndConnect("10.70.151.147", "45375", "123456")
        assertTrue(pairErr.isFailure)
        val pairMsg = pairErr.exceptionOrNull()!!.message!!
        assertTrue(pairMsg.contains("Connection refused"))
        assertTrue(pairMsg.contains("ECONNREFUSED"))

        val connErr = manager.connectDirect("10.70.151.147", "44755")
        assertTrue(connErr.isFailure)
        val connMsg = connErr.exceptionOrNull()!!.message!!
        assertFalse("Must unwrap wrapped IOException cause: $connMsg", connMsg.contains("unknown error"))
        assertTrue(connMsg.contains("Connection refused"))

        // SocketTimeoutException
        val timeoutBackend = FakeAdbBackend(
            connectBehavior = { _, _ -> throw SocketTimeoutException("connect timed out") }
        )
        val timeoutMgr = newManager(timeoutBackend)
        val timeoutErr = timeoutMgr.connectDirect("10.70.151.147", "46773")
        assertTrue(timeoutErr.isFailure)
        assertTrue(timeoutErr.exceptionOrNull()!!.message!!.contains("timed out"))
    }

    // ─── 11. Coroutine cancellation during command execution ─────────────────

    @Test
    fun coroutineCancellationDuringExecShell_closesStreamAndRethrowsCancellation() = runBlocking {
        val streamOpened = CountDownLatch(1)
        val streamClosed = AtomicBoolean(false)
        val pipedIn = PipedInputStream()
        val pipedOut = PipedOutputStream(pipedIn) // kept open to block read()

        val blockingStream = object : DirectAdbManager.AdbStreamHandle {
            override val isClosed: Boolean get() = streamClosed.get()
            override val isPendingClose: Boolean get() = false
            override fun openInputStream(): InputStream = pipedIn
            override fun openOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun close() {
                streamClosed.set(true)
                runCatching { pipedOut.close() }
                runCatching { pipedIn.close() }
            }
        }

        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                streamOpened.countDown()
                blockingStream
            }
        }
        val manager = newManager(backend)
        assertTrue(manager.connectDirect("10.70.151.147", "46773").isSuccess)

        val job = async(Dispatchers.Default) {
            manager.execShell("logcat", timeoutMs = 30_000L)
        }
        assertTrue("Stream should open", streamOpened.await(2, TimeUnit.SECONDS))
        delay(50)
        job.cancel()

        try {
            job.await()
            fail("Expected CancellationException to propagate")
        } catch (_: CancellationException) {
            // Expected
        }
        assertTrue("Stream must be closed on cancellation", streamClosed.get())
    }

    // ─── 12. Android 16 reconnection lifecycle ───────────────────────────────

    @Test
    fun android16ReconnectionLifecycle_recoversAfterPortRotationAndDisconnect() = runBlocking {
        val activePort = AtomicInteger(46773)
        val backend = FakeAdbBackend(
            connectBehavior = { _, port ->
                if (port != activePort.get()) {
                    throw ConnectException("Connection refused on stale port $port")
                }
                true
            },
            streamFactory = { dest ->
                if (dest.endsWith("id -u")) {
                    FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
                } else {
                    FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "applied\n") + shellV2ExitFrame(0))
                }
            }
        )

        val discoveryCalls = AtomicInteger(0)
        val manager = DirectAdbManager(
            transport = backend,
            discoveryFactory = { cb ->
                object : DirectAdbManager.AdbDiscoveryHandle {
                    override fun start() {
                        cb.onConnectDiscovered("10.70.151.147", activePort.get(), true)
                    }
                    override fun restart() {
                        val call = discoveryCalls.incrementAndGet()
                        // Simulate Wireless Debugging rotating port right between 1st discovery & connect
                        val reported = if (call == 2) {
                            activePort.set(48901)
                            48901
                        } else if (call == 1) {
                            46773
                        } else {
                            activePort.get()
                        }
                        cb.onConnectDiscovered("10.70.151.147", reported, true)
                    }
                    override fun stop() {}
                }
            },
            logger = { _, _, _ -> }
        )

        // 1. Initial connection succeeds on 46773
        assertTrue(manager.autoConnect().isSuccess)
        assertEquals(46773, manager.adbState.value.connectedPort)
        assertEquals(2000, manager.adbState.value.shellUid)

        // 2. Simulate connection drop + port rotation on Android 16 (46773 -> 48901)
        backend.simulateDrop()
        manager.syncConnectionState()
        assertFalse(manager.adbState.value.isConnected)
        assertEquals(-1, manager.adbState.value.shellUid)

        // Next autoConnect discovers rotated port (retrying once on ECONNREFUSED when 46773 rotated)
        // Force activePort to 48901 right before call=1 tries 46773 -> triggers bounded 1-shot re-discovery!
        activePort.set(48901)
        discoveryCalls.set(0)
        val reconnect = manager.autoConnect()
        assertTrue("Reconnection should recover cleanly: ${reconnect.exceptionOrNull()}", reconnect.isSuccess)
        assertEquals(48901, manager.adbState.value.connectedPort)
        assertEquals(2000, manager.adbState.value.shellUid)
        assertTrue(manager.execShell("settings get global low_power").isSuccess)
    }

    // ─── 13. Direct IP:Port input preservation & parsing ─────────────────────

    @Test
    fun directConnectField_preservesIpAndPortAndConnectsToParsedEndpoint() = runBlocking {
        var form = AdbEndpointFormState()
        form = form.withConnectPortChanged("10.76.174.147:35867")
        assertEquals("10.76.174.147:35867", form.connectPortInput)
        assertTrue(form.connectPortManualOverride)

        val backend = FakeAdbBackend { dest ->
            if (dest.endsWith("id -u")) {
                FakeStream(shellV2Frame(AdbShellV2Protocol.ID_STDOUT, "2000\n") + shellV2ExitFrame(0))
            } else {
                FakeStream(shellV2ExitFrame(0))
            }
        }
        val manager = newManager(backend)

        val res = manager.connectDirect("127.0.0.1", form.connectPortInput)
        assertTrue("Expected IP:port direct connect to succeed, got: ${res.exceptionOrNull()}", res.isSuccess)
        assertEquals("10.76.174.147", backend.hostAddress)
        assertEquals(35867, backend.lastConnectPort)
        assertEquals("10.76.174.147", manager.adbState.value.connectedHost)
        assertEquals(35867, manager.adbState.value.connectedPort)

        assertTrue(manager.connectDirect("10.76.174.147:35867", "").isSuccess)
        assertTrue(manager.connectDirect("127.0.0.1", "10.76.174.147").isFailure)
        assertTrue(manager.connectDirect("127.0.0.1", ":35867").isFailure)
        assertTrue(manager.connectDirect("127.0.0.1", "10.76.174.147:99999").isFailure)
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private fun newManager(backend: DirectAdbManager.AdbTransportBackend): DirectAdbManager {
        return DirectAdbManager(
            transport = backend,
            discoveryFactory = {
                object : DirectAdbManager.AdbDiscoveryHandle {
                    override fun start() {}
                    override fun restart() {}
                    override fun stop() {}
                }
            },
            logger = { _, _, _ -> }
        )
    }

    private fun shellV2Frame(id: Int, text: String): ByteArray =
        AdbShellV2Protocol.encodePacket(id, text.toByteArray(StandardCharsets.UTF_8))

    private fun shellV2ExitFrame(exitCode: Int): ByteArray =
        AdbShellV2Protocol.encodePacket(AdbShellV2Protocol.ID_EXIT, byteArrayOf((exitCode and 0xFF).toByte()))

    private class OneByteAtATimeInputStream(private val data: ByteArray) : InputStream() {
        private var pos = 0

        override fun read(): Int {
            return if (pos < data.size) data[pos++].toInt() and 0xFF else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos >= data.size) return -1
            b[off] = data[pos++]
            return 1
        }
    }

    private class FakeStream(
        payloadBytes: ByteArray,
        pendingCloseInitially: Boolean = false
    ) : DirectAdbManager.AdbStreamHandle {
        private val input = ByteArrayInputStream(payloadBytes)
        private val output = ByteArrayOutputStream()
        @Volatile
        private var closed = false
        override val isClosed: Boolean get() = closed
        override val isPendingClose: Boolean = pendingCloseInitially

        override fun openInputStream(): InputStream = input
        override fun openOutputStream(): OutputStream = output
        override fun close() {
            closed = true
        }
    }

    private class FakeAdbBackend(
        private val pairBehavior: (String, Int, String) -> Boolean = { _, _, _ -> true },
        private val connectBehavior: (String, Int) -> Boolean = { _, _ -> true },
        private val streamFactory: (String) -> DirectAdbManager.AdbStreamHandle = { FakeStream(ByteArray(0)) }
    ) : DirectAdbManager.AdbTransportBackend {
        @Volatile
        private var connected = false
        override val isConnected: Boolean get() = connected
        override var hostAddress: String = "127.0.0.1"

        var connectAttempts = 0
        var lastPairedPort = -1
        var lastConnectPort = -1

        fun simulateDrop() {
            connected = false
        }

        override fun pair(host: String, port: Int, pairingCode: String): Boolean {
            lastPairedPort = port
            return pairBehavior(host, port, pairingCode)
        }

        override fun connect(host: String, port: Int): Boolean {
            connectAttempts++
            lastConnectPort = port
            hostAddress = host
            val ok = connectBehavior(host, port)
            connected = ok
            return ok
        }

        override fun disconnect() {
            connected = false
        }

        override fun openStream(destination: String): DirectAdbManager.AdbStreamHandle {
            if (!connected) throw IOException("Not connected to ADB.")
            return streamFactory(destination)
        }
    }
}
