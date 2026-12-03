package com.airforce.boost.shell

import android.content.Context
import android.os.Build
import com.airforce.boost.model.AdbConnectionState
import com.airforce.boost.model.LogLevel
import com.airforce.boost.model.ShellResult
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

/**
 * Built-in on-device Wireless ADB & TCP ADB engine powered by patched :libadb + Conscrypt TLSv1.3.
 * Persists an RSA 2048-bit keypair and X.509 cert in app-private filesDir so pairing survives restarts.
 */
class DirectAdbManager internal constructor(
    private val transport: AdbTransportBackend,
    private val discoveryFactory: (AdbDiscoveryCallbacks) -> AdbDiscoveryHandle,
    private val logger: (tag: String, level: LogLevel, message: String) -> Unit
) {
    constructor(
        context: Context,
        logger: (tag: String, level: LogLevel, message: String) -> Unit
    ) : this(
        transport = LibAdbTransportBackend(context.applicationContext, logger),
        discoveryFactory = { callbacks -> AndroidMdnsDiscoveryHandle(context.applicationContext, callbacks) },
        logger = logger
    )

    internal interface AdbStreamHandle : Closeable {
        val isClosed: Boolean
        val isPendingClose: Boolean
        fun openInputStream(): InputStream
        fun openOutputStream(): OutputStream
    }

    internal interface AdbTransportBackend {
        val isConnected: Boolean
        val hostAddress: String
        fun pair(host: String, port: Int, pairingCode: String): Boolean
        fun connect(host: String, port: Int): Boolean
        fun disconnect()
        fun openStream(destination: String): AdbStreamHandle
    }

    internal interface AdbDiscoveryHandle {
        fun start()
        fun restart()
        fun stop()
    }

    internal data class AdbDiscoveryCallbacks(
        val onPairingDiscovered: (host: String, port: Int) -> Unit,
        val onPairingLost: () -> Unit,
        val onConnectDiscovered: (host: String, port: Int, isTls: Boolean) -> Unit,
        val onConnectLost: () -> Unit,
        val onNetworkChanged: () -> Unit,
        val onError: (String) -> Unit
    )

    internal data class DiscoveredEndpoint(
        val host: String,
        val port: Int,
        val isTls: Boolean
    )

    private val _adbState = MutableStateFlow(AdbConnectionState())
    val adbState: StateFlow<AdbConnectionState> = _adbState.asStateFlow()

    private val discoveryLock = Any()
    private var mdnsDiscovery: AdbDiscoveryHandle? = null

    @Volatile
    private var pendingAutoConnectWaiter: CompletableDeferred<DiscoveredEndpoint>? = null

    fun startMdnsDiscovery() {
        synchronized(discoveryLock) {
            if (mdnsDiscovery != null) return
            _adbState.update { it.copy(isScanningMdns = true, lastError = null) }
            val handle = discoveryFactory(createDiscoveryCallbacks())
            mdnsDiscovery = handle
            handle.start()
        }
    }

    fun restartMdnsDiscovery() {
        val existing = synchronized(discoveryLock) { mdnsDiscovery }
        clearDiscoveredEndpoints(keepScanningFlag = true)
        if (existing != null) {
            existing.restart()
        } else {
            startMdnsDiscovery()
        }
    }

    fun stopMdnsDiscovery() {
        val handle = synchronized(discoveryLock) {
            val current = mdnsDiscovery
            mdnsDiscovery = null
            current
        }
        handle?.stop()
        clearDiscoveredEndpoints(keepScanningFlag = false)
    }

    private fun createDiscoveryCallbacks(): AdbDiscoveryCallbacks {
        return AdbDiscoveryCallbacks(
            onPairingDiscovered = { host, port ->
                _adbState.update {
                    it.copy(
                        discoveredHost = host,
                        discoveredPairingPort = port
                    )
                }
                logger("ADB-mDNS", LogLevel.INFO, "Detected Wireless Pairing service at $host:$port")
            },
            onPairingLost = {
                _adbState.update { it.copy(discoveredPairingPort = null) }
                logger("ADB-mDNS", LogLevel.INFO, "Wireless Pairing service closed/lost")
            },
            onConnectDiscovered = { host, port, isTls ->
                val transportName = if (isTls) "TLS" else "TCP"
                _adbState.update {
                    it.copy(
                        discoveredHost = host,
                        discoveredConnectPort = port,
                        discoveredConnectTransport = transportName
                    )
                }
                pendingAutoConnectWaiter?.complete(DiscoveredEndpoint(host, port, isTls))
                logger("ADB-mDNS", LogLevel.INFO, "Detected ADB Connect ($transportName) service at $host:$port")
            },
            onConnectLost = {
                _adbState.update {
                    it.copy(
                        discoveredConnectPort = null,
                        discoveredConnectTransport = ""
                    )
                }
                logger("ADB-mDNS", LogLevel.WARN, "ADB Connect mDNS service lost; waiting for Wireless Debugging")
            },
            onNetworkChanged = {
                clearDiscoveredEndpoints(keepScanningFlag = _adbState.value.isScanningMdns)
                logger("ADB-mDNS", LogLevel.INFO, "Wi-Fi / network changed; refreshing ADB mDNS discovery")
            },
            onError = { errMsg ->
                _adbState.update { it.copy(lastError = errMsg) }
                logger("ADB-mDNS", LogLevel.WARN, errMsg)
            }
        )
    }

    private fun clearDiscoveredEndpoints(keepScanningFlag: Boolean) {
        _adbState.update {
            it.copy(
                isScanningMdns = keepScanningFlag,
                discoveredHost = "",
                discoveredPairingPort = null,
                discoveredConnectPort = null,
                discoveredConnectTransport = ""
            )
        }
    }

    fun syncConnectionState() {
        val connected = runCatching { transport.isConnected }.getOrDefault(false)
        _adbState.update { current ->
            if (!connected && current.isConnected) {
                current.copy(
                    isConnected = false,
                    connectedHost = "",
                    connectedPort = -1,
                    shellUid = -1,
                    statusMessage = "ADB disconnected"
                )
            } else {
                current
            }
        }
    }

    suspend fun pairAndConnect(
        hostInput: String,
        pairingPortText: String,
        pairingCodeInput: String,
        connectPortText: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val host = hostInput.trim().ifEmpty { "127.0.0.1" }
        val port = pairingPortText.trim().toIntOrNull()
        val code = pairingCodeInput.trim()

        if (port == null || port !in 1..65535) {
            val msg = "Invalid pairing port '$pairingPortText'. Enter the 5-digit port shown under 'Pair device with pairing code'."
            failAdbState(msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        if (code.length != 6 || !code.all { it.isDigit() }) {
            val msg = "Invalid pairing code (must be the exact 6-digit Wi-Fi pairing code)."
            failAdbState(msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        val currentConnectPort = _adbState.value.discoveredConnectPort
        val currentPairingPort = _adbState.value.discoveredPairingPort
        if (currentConnectPort != null && port == currentConnectPort && port != currentPairingPort) {
            val msg = "Port $port is the ADB Connect port, not the Pairing port. Tap 'Pair device with pairing code' and enter the pairing dialog's port."
            failAdbState(msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        _adbState.update {
            it.copy(
                isPairing = true,
                lastError = null,
                statusMessage = "Pairing with $host:$port..."
            )
        }
        logger("ADB", LogLevel.INFO, "Pairing with $host:$port...")

        try {
            val paired = transport.pair(host, port, code)
            if (!paired) {
                val msg = "Pairing returned false for $host:$port. Verify the 6-digit code and that Wireless Debugging pairing dialog is still open."
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            _adbState.update {
                it.copy(
                    isPaired = true,
                    pairedEndpoint = "$host:$port",
                    statusMessage = "Pairing confirmed at $host:$port! Connecting to ADB...",
                    lastError = null
                )
            }
            logger("ADB", LogLevel.SUCCESS, "Wireless ADB pairing confirmed with $host:$port")
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val msg = formatAdbException("Pairing failed at $host:$port", t)
            failAdbState(msg)
            return@withContext Result.failure(IllegalStateException(msg, t))
        } finally {
            _adbState.update { it.copy(isPairing = false) }
        }

        // Never treat the pairing port as the ADB connection port.
        val explicitConnect = connectPortText.trim()
            .takeIf { it.isNotEmpty() }
            ?.let { resolveDirectEndpoint(host, it) }
            ?.takeIf { it.port != port }
        if (explicitConnect != null) {
            val explicitRes = connectDirect(explicitConnect.host, explicitConnect.port.toString())
            if (explicitRes.isSuccess) return@withContext explicitRes
            val cause = unwrapException(explicitRes.exceptionOrNull())
            if (cause !is ConnectException && cause !is SocketTimeoutException) {
                return@withContext prefixPairingSuccessOnConnectFailure("$host:$port", explicitRes)
            }
            logger("ADB", LogLevel.WARN, "Entered connect endpoint ${explicitConnect.host}:${explicitConnect.port} was stale; refreshing mDNS discovery...")
        }

        val discoveredPort = _adbState.value.discoveredConnectPort?.takeIf { it in 1..65535 && it != port }
        if (discoveredPort != null) {
            val discoveredHost = _adbState.value.discoveredHost.ifEmpty { host }
            val directRes = connectDirect(discoveredHost, discoveredPort.toString())
            if (directRes.isSuccess) return@withContext directRes
            val cause = unwrapException(directRes.exceptionOrNull())
            if (cause !is ConnectException && cause !is SocketTimeoutException) {
                return@withContext prefixPairingSuccessOnConnectFailure("$host:$port", directRes)
            }
        }

        val autoRes = autoConnect()
        return@withContext if (autoRes.isSuccess) {
            autoRes
        } else {
            prefixPairingSuccessOnConnectFailure("$host:$port", autoRes)
        }
    }

    private fun prefixPairingSuccessOnConnectFailure(
        pairedAt: String,
        connectResult: Result<String>
    ): Result<String> {
        val err = connectResult.exceptionOrNull()
        val detail = err?.message ?: "Connection failed"
        val combined = "Pairing succeeded at $pairedAt, but ADB connect failed: $detail"
        failAdbState(combined)
        return Result.failure(IllegalStateException(combined, err))
    }

    suspend fun connectDirect(hostInput: String, portText: String): Result<String> = withContext(Dispatchers.IO) {
        val resolved = resolveDirectEndpoint(hostInput, portText)
        if (resolved == null) {
            val msg = "Invalid connect target '$portText'. Enter a Wireless Debugging port (e.g. 5555) or IP:port (e.g. 10.76.174.147:35867)."
            failAdbState(msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        val host = resolved.host
        val port = resolved.port

        val knownPairingPort = _adbState.value.discoveredPairingPort
        if (knownPairingPort != null && port == knownPairingPort && port != _adbState.value.discoveredConnectPort) {
            val msg = "Port $port is a Wireless Pairing port, not an ADB Connect port. Use the Connect port from Wireless Debugging or tap Auto-Connect."
            failAdbState(msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        _adbState.update {
            it.copy(
                isConnecting = true,
                lastError = null,
                statusMessage = "Connecting to $host:$port..."
            )
        }
        logger("ADB", LogLevel.INFO, "Connecting to ADB daemon at $host:$port...")

        try {
            if (transport.isConnected) {
                runCatching { transport.disconnect() }
            }
            val ok = transport.connect(host, port)
            if (!ok || !transport.isConnected) {
                val msg = "ADB handshake failed at $host:$port (connect() returned false)."
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            return@withContext verifyConnectedShell(host, port)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            runCatching { transport.disconnect() }
            val msg = formatAdbException("Connect failed ($host:$port)", t)
            failAdbState(msg)
            return@withContext Result.failure(IllegalStateException(msg, t))
        } finally {
            _adbState.update { it.copy(isConnecting = false) }
        }
    }

    suspend fun autoConnect(): Result<String> = withContext(Dispatchers.IO) {
        _adbState.update {
            it.copy(
                isConnecting = true,
                lastError = null,
                statusMessage = "Discovering active Wireless/TCP ADB via mDNS..."
            )
        }
        logger("ADB", LogLevel.INFO, "Auto-discovering ADB daemon (_adb-tls-connect / _adb._tcp)...")

        try {
            if (transport.isConnected) {
                runCatching { transport.disconnect() }
            }

            // Always obtain a fresh validated connect endpoint (never use a stale cached port).
            val firstEndpoint = discoverFreshConnectEndpoint(DISCOVERY_TIMEOUT_MS)
            if (firstEndpoint == null) {
                val msg = "mDNS discovery timed out after ${DISCOVERY_TIMEOUT_MS / 1000}s: no Wireless Debugging (_adb-tls-connect) or TCP ADB (_adb._tcp) endpoint found. Ensure Wireless Debugging is ON and Wi-Fi is connected."
                failAdbState(msg)
                return@withContext Result.failure(SocketTimeoutException(msg))
            }

            val firstAttempt = connectAndVerifyEndpoint(firstEndpoint)
            if (firstAttempt.isSuccess) {
                return@withContext firstAttempt
            }

            val firstCause = unwrapException(firstAttempt.exceptionOrNull())
            if (firstCause !is ConnectException) {
                val msg = firstAttempt.exceptionOrNull()?.message
                    ?: formatAdbException("Auto-connect failed (${firstEndpoint.host}:${firstEndpoint.port})", firstCause ?: IllegalStateException("unknown error"))
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg, firstAttempt.exceptionOrNull()))
            }

            // Bounded single re-discovery retry if port rotated mid-connect (ECONNREFUSED).
            logger("ADB", LogLevel.WARN, "Port ${firstEndpoint.port} refused connection; performing one fresh mDNS re-discovery...")
            val refreshedEndpoint = discoverFreshConnectEndpoint(DISCOVERY_TIMEOUT_MS)
            if (refreshedEndpoint == null) {
                val msg = formatAdbException("Auto-connect failed after port rotation (${firstEndpoint.host}:${firstEndpoint.port})", firstCause)
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg, firstCause))
            }

            val retryAttempt = connectAndVerifyEndpoint(refreshedEndpoint)
            if (retryAttempt.isSuccess) {
                return@withContext retryAttempt
            }

            val msg = retryAttempt.exceptionOrNull()?.message
                ?: "Auto-connect failed at ${refreshedEndpoint.host}:${refreshedEndpoint.port}"
            failAdbState(msg)
            return@withContext Result.failure(IllegalStateException(msg, retryAttempt.exceptionOrNull()))
        } finally {
            _adbState.update { it.copy(isConnecting = false) }
        }
    }

    private suspend fun discoverFreshConnectEndpoint(timeoutMs: Long): DiscoveredEndpoint? {
        val waiter = CompletableDeferred<DiscoveredEndpoint>()
        pendingAutoConnectWaiter = waiter
        try {
            restartMdnsDiscovery()
            return withTimeoutOrNull(timeoutMs) {
                waiter.await()
            }
        } finally {
            if (pendingAutoConnectWaiter === waiter) {
                pendingAutoConnectWaiter = null
            }
        }
    }

    private suspend fun connectAndVerifyEndpoint(endpoint: DiscoveredEndpoint): Result<String> {
        return try {
            _adbState.update {
                it.copy(statusMessage = "Connecting to ${endpoint.host}:${endpoint.port} (${if (endpoint.isTls) "TLS" else "TCP"})...")
            }
            val ok = transport.connect(endpoint.host, endpoint.port)
            if (!ok || !transport.isConnected) {
                val msg = "ADB handshake failed at ${endpoint.host}:${endpoint.port} (connect() returned false)."
                Result.failure(IllegalStateException(msg))
            } else {
                verifyConnectedShell(endpoint.host, endpoint.port)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            runCatching { transport.disconnect() }
            val msg = formatAdbException("Connect failed (${endpoint.host}:${endpoint.port})", t)
            Result.failure(IllegalStateException(msg, t))
        }
    }

    suspend fun disconnectAdb() = withContext(Dispatchers.IO) {
        try {
            transport.disconnect()
            _adbState.update {
                it.copy(
                    isConnected = false,
                    connectedHost = "",
                    connectedPort = -1,
                    shellUid = -1,
                    statusMessage = "ADB disconnected",
                    lastError = null
                )
            }
            logger("ADB", LogLevel.INFO, "ADB disconnected cleanly")
        } catch (t: Throwable) {
            val msg = formatAdbException("Error disconnecting ADB", t)
            _adbState.update { it.copy(lastError = msg) }
            logger("ADB", LogLevel.ERROR, msg)
        }
    }

    private suspend fun verifyConnectedShell(host: String, port: Int): Result<String> {
        val probe = execShell("id -u", timeoutMs = 6000)
        if (!probe.isSuccess) {
            runCatching { transport.disconnect() }
            val msg = "ADB socket connected to $host:$port, but shell verification ('id -u') failed: ${probe.combinedOutput.ifEmpty { "exit=${probe.exitCode}" }}"
            failAdbState(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val uid = probe.stdout.trim().toIntOrNull()
        if (uid == null) {
            runCatching { transport.disconnect() }
            val msg = "Unexpected 'id -u' output from ADB shell: '${probe.stdout}'"
            failAdbState(msg)
            return Result.failure(IllegalStateException(msg))
        }
        if (uid != EXPECTED_ADB_SHELL_UID) {
            runCatching { transport.disconnect() }
            val msg = "ADB shell UID verification failed: expected UID $EXPECTED_ADB_SHELL_UID, got UID $uid"
            failAdbState(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val portInfo = if (port > 0) ":$port" else ""
        val msg = "ADB connected at $host$portInfo (UID $uid)"
        _adbState.update {
            it.copy(
                isConnected = true,
                connectedHost = host,
                connectedPort = port,
                shellUid = uid,
                statusMessage = msg,
                lastError = null
            )
        }
        logger("ADB", LogLevel.SUCCESS, msg)
        return Result.success(msg)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun execShell(command: String, timeoutMs: Long = 15_000L): ShellResult = withContext(Dispatchers.IO) {
        if (!transport.isConnected) {
            syncConnectionState()
            return@withContext ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = "Direct ADB is not connected"
            )
        }

        var stream: AdbStreamHandle? = null
        var usingV2 = true
        val legacyMarker = "__AF_EXIT_${System.nanoTime()}__"
        val timedOut = AtomicBoolean(false)
        val callerCancelled = AtomicBoolean(false)

        try {
            stream = try {
                transport.openStream(AdbShellV2Protocol.shellV2Destination(command))
            } catch (openErr: ConnectException) {
                // Fallback for legacy pre-Android 7 daemons that reject shell,v2,raw:
                usingV2 = false
                transport.openStream(AdbShellV2Protocol.legacyShellDestination(command, legacyMarker))
            }

            val activeStream = stream
            val result = coroutineScope {
                val readerJob = async(Dispatchers.IO) {
                    if (usingV2) {
                        if (!activeStream.isClosed && !activeStream.isPendingClose) {
                            AdbShellV2Protocol.tryCloseStdin(activeStream.openOutputStream())
                        }
                        AdbShellV2Protocol.readShellV2Result(activeStream.openInputStream())
                    } else {
                        val raw = activeStream.openInputStream().bufferedReader().use { it.readText() }
                        AdbShellV2Protocol.parseLegacyShellOutput(raw, legacyMarker)
                    }
                }
                val watchdog = launch {
                    delay(timeoutMs)
                    timedOut.set(true)
                    runCatching { activeStream.close() }
                }
                try {
                    suspendCancellableCoroutine { cont ->
                        cont.invokeOnCancellation {
                            if (!timedOut.get()) {
                                callerCancelled.set(true)
                            }
                            runCatching { activeStream.close() }
                            readerJob.cancel()
                        }
                        readerJob.invokeOnCompletion { err ->
                            if (cont.isActive) {
                                if (err != null) {
                                    cont.resumeWith(Result.failure(err))
                                } else {
                                    cont.resumeWith(Result.success(readerJob.getCompleted()))
                                }
                            }
                        }
                    }
                } finally {
                    watchdog.cancel()
                    readerJob.cancel()
                }
            }

            if (callerCancelled.get() || !currentCoroutineContext().isActive) {
                throw CancellationException("ADB shell command cancelled")
            }
            if (timedOut.get()) {
                return@withContext ShellResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "ADB command timed out after ${timeoutMs / 1000}s: $command"
                )
            }
            return@withContext result
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (callerCancelled.get() || !currentCoroutineContext().isActive) {
                throw CancellationException("ADB shell command cancelled", t)
            }
            if (timedOut.get()) {
                return@withContext ShellResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "ADB command timed out after ${timeoutMs / 1000}s: $command"
                )
            }
            val errMsg = formatAdbException("ADB exec failed", t)
            logger("ADB", LogLevel.ERROR, errMsg)
            syncConnectionState()
            return@withContext ShellResult(exitCode = -1, stdout = "", stderr = errMsg)
        } finally {
            runCatching { stream?.close() }
        }
    }

    private fun failAdbState(message: String) {
        val stillConnected = runCatching { transport.isConnected }.getOrDefault(false)
        _adbState.update { current ->
            current.copy(
                isConnected = stillConnected,
                connectedHost = if (stillConnected) current.connectedHost else "",
                connectedPort = if (stillConnected) current.connectedPort else -1,
                shellUid = if (stillConnected) current.shellUid else -1,
                statusMessage = message,
                lastError = message
            )
        }
        logger("ADB", LogLevel.ERROR, message)
    }

    internal fun unwrapException(t: Throwable?): Throwable? {
        var cur: Throwable? = t ?: return null
        val visited = mutableSetOf<Throwable>()
        while (cur != null && visited.add(cur)) {
            when (cur) {
                is AdbPairingRequiredException,
                is AdbAuthenticationFailedException,
                is ConnectException,
                is SocketTimeoutException,
                is UnknownHostException,
                is SSLException -> return cur
            }
            val cause = cur.cause ?: break
            cur = cause
        }
        return t
    }

    private fun formatAdbException(prefix: String, t: Throwable): String {
        val root = unwrapException(t) ?: t
        val detail = when (root) {
            is AdbPairingRequiredException ->
                "Device requires pairing first (AdbPairingRequiredException). Open Wireless Debugging -> 'Pair device with pairing code'."
            is AdbAuthenticationFailedException ->
                "ADB key rejected / unauthorized (AdbAuthenticationFailedException). Re-pair or accept 'Allow debugging' popup."
            is ConnectException ->
                "Connection refused (${root.message ?: "ECONNREFUSED"}). Verify Wireless Debugging is ON and port number matches."
            is SocketTimeoutException ->
                "Connection timed out (${root.message ?: "timeout"}). Check host IP/port and Wi-Fi connection."
            is UnknownHostException ->
                "Unreachable host (${root.message ?: "UnknownHostException"}). Check device IP and Wi-Fi."
            is SSLException ->
                "TLS handshake/pairing rejected (${root.message ?: "SSLException"}). Verify the 6-digit pairing code and pairing dialog."
            is EOFException ->
                "Connection closed unexpectedly (${root.message ?: "EOF"})."
            else -> {
                val msg = root.message ?: t.message
                if (msg.isNullOrBlank()) root.javaClass.simpleName else "${root.javaClass.simpleName}: $msg"
            }
        }
        return "$prefix — $detail"
    }

    private class AndroidMdnsDiscoveryHandle(
        context: Context,
        callbacks: AdbDiscoveryCallbacks
    ) : AdbDiscoveryHandle {
        private val delegate = AdbMdnsDiscovery(
            context = context,
            onPairingDiscovered = callbacks.onPairingDiscovered,
            onPairingLost = callbacks.onPairingLost,
            onConnectDiscovered = callbacks.onConnectDiscovered,
            onConnectLost = callbacks.onConnectLost,
            onNetworkChanged = callbacks.onNetworkChanged,
            onError = callbacks.onError
        )

        override fun start() = delegate.start()
        override fun restart() = delegate.restart()
        override fun stop() = delegate.stop()
    }

    private class LibAdbTransportBackend(
        private val context: Context,
        private val logger: (tag: String, level: LogLevel, message: String) -> Unit
    ) : AdbTransportBackend {

        private val managerLock = Any()
        @Volatile
        private var managerOrNull: AbsAdbConnectionManager? = null

        private fun getOrCreateManager(): AbsAdbConnectionManager {
            managerOrNull?.let { return it }
            return synchronized(managerLock) {
                managerOrNull ?: run {
                    val (privateKey, certificate) = AdbKeyStorage(
                        filesDir = context.filesDir,
                        logger = logger
                    ).loadOrCreateKeyPair()
                    val created = object : AbsAdbConnectionManager() {
                        override fun getPrivateKey(): PrivateKey = privateKey
                        override fun getCertificate(): Certificate = certificate
                        override fun getDeviceName(): String = "AirForce@${Build.MODEL}"
                    }.apply {
                        setApi(Build.VERSION.SDK_INT)
                        setTimeout(12, TimeUnit.SECONDS)
                        setThrowOnUnauthorised(false)
                    }
                    managerOrNull = created
                    created
                }
            }
        }

        override val isConnected: Boolean
            get() = managerOrNull?.isConnected == true

        override val hostAddress: String
            get() = managerOrNull?.hostAddress.orEmpty()

        override fun connect(host: String, port: Int): Boolean =
            getOrCreateManager().connect(host, port)

        override fun pair(host: String, port: Int, pairingCode: String): Boolean =
            getOrCreateManager().pair(host, port, pairingCode)

        override fun disconnect() {
            managerOrNull?.disconnect()
        }

        override fun openStream(destination: String): AdbStreamHandle {
            val stream: AdbStream = getOrCreateManager().openStream(destination)
            return object : AdbStreamHandle {
                override val isClosed: Boolean get() = stream.isClosed
                override val isPendingClose: Boolean get() = stream.isPendingClose
                override fun openInputStream(): InputStream = stream.openInputStream()
                override fun openOutputStream(): OutputStream = stream.openOutputStream()
                override fun close() = stream.close()
            }
        }
    }

    internal data class ResolvedEndpoint(
        val host: String,
        val port: Int
    )

    companion object {
        const val EXPECTED_ADB_SHELL_UID = 2000
        private const val DISCOVERY_TIMEOUT_MS = 6_000L

        internal fun parseHostAndPort(raw: String): Pair<String, Int>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val hostPart: String
            val portPart: String
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx <= 1 || closeIdx + 1 >= trimmed.length || trimmed[closeIdx + 1] != ':') {
                    return null
                }
                hostPart = trimmed.substring(1, closeIdx).trim()
                portPart = trimmed.substring(closeIdx + 2).trim()
            } else {
                val firstColon = trimmed.indexOf(':')
                val lastColon = trimmed.lastIndexOf(':')
                if (firstColon <= 0 || firstColon != lastColon) {
                    return null
                }
                hostPart = trimmed.substring(0, firstColon).trim()
                portPart = trimmed.substring(firstColon + 1).trim()
            }
            if (hostPart.isEmpty() || hostPart.any { it.isWhitespace() }) return null
            val port = portPart.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return hostPart to port
        }

        internal fun resolveDirectEndpoint(hostInput: String, portOrEndpointText: String): ResolvedEndpoint? {
            val trimmedTarget = portOrEndpointText.trim()
            val trimmedHost = hostInput.trim()
            val hostFromHostField = parseHostAndPort(trimmedHost)?.first ?: trimmedHost

            if (trimmedTarget.isEmpty()) {
                val parsedHostField = parseHostAndPort(trimmedHost) ?: return null
                return ResolvedEndpoint(parsedHostField.first, parsedHostField.second)
            }

            val parsedTarget = parseHostAndPort(trimmedTarget)
            if (parsedTarget != null) {
                return ResolvedEndpoint(parsedTarget.first, parsedTarget.second)
            }

            val port = trimmedTarget.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val host = hostFromHostField.ifEmpty { "127.0.0.1" }
            return ResolvedEndpoint(host, port)
        }
    }
}
