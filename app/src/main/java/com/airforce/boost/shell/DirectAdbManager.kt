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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Built-in on-device Wireless ADB & TCP ADB engine powered by libadb-android + Conscrypt TLSv1.3.
 * Persists an RSA 2048-bit keypair and X.509 cert in app-private filesDir so pairing survives restarts.
 */
class DirectAdbManager(
    private val context: Context,
    private val logger: (tag: String, level: LogLevel, message: String) -> Unit
) : AbsAdbConnectionManager() {

    private val _adbState = MutableStateFlow(AdbConnectionState())
    val adbState: StateFlow<AdbConnectionState> = _adbState.asStateFlow()

    private val privateKey: PrivateKey
    private val certificate: Certificate
    private var mdnsDiscovery: AdbMdnsDiscovery? = null

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(12, TimeUnit.SECONDS)
        setThrowOnUnauthorised(false)

        val loadedOrCreated = loadOrCreateKeyPair()
        privateKey = loadedOrCreated.first
        certificate = loadedOrCreated.second
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = certificate

    override fun getDeviceName(): String = "AirForce@${Build.MODEL}"

    fun startMdnsDiscovery() {
        if (mdnsDiscovery != null) return
        _adbState.update { it.copy(isScanningMdns = true, lastError = null) }
        val discovery = AdbMdnsDiscovery(
            context = context,
            onPairingDiscovered = { host, port ->
                _adbState.update {
                    it.copy(
                        discoveredHost = host,
                        discoveredPairingPort = port
                    )
                }
                logger("ADB-mDNS", LogLevel.INFO, "Detected Wireless Pairing service at $host:$port")
            },
            onConnectDiscovered = { host, port ->
                _adbState.update {
                    it.copy(
                        discoveredHost = host,
                        discoveredConnectPort = port
                    )
                }
                logger("ADB-mDNS", LogLevel.INFO, "Detected ADB Connect service at $host:$port")
            },
            onError = { errMsg ->
                _adbState.update { it.copy(lastError = errMsg) }
                logger("ADB-mDNS", LogLevel.WARN, errMsg)
            }
        )
        mdnsDiscovery = discovery
        discovery.start()
    }

    fun stopMdnsDiscovery() {
        mdnsDiscovery?.stop()
        mdnsDiscovery = null
        _adbState.update { it.copy(isScanningMdns = false) }
    }

    fun syncConnectionState() {
        val connected = runCatching { isConnected }.getOrDefault(false)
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
            val msg = "Invalid pairing code '$pairingCodeInput'. Enter the exact 6-digit Wi-Fi pairing code."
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
            val paired = pair(host, port, code)
            if (!paired) {
                val msg = "Pairing returned false for $host:$port. Verify the 6-digit code and that Wireless Debugging pairing dialog is still open."
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            logger("ADB", LogLevel.SUCCESS, "Wireless ADB paired with $host:$port")
        } catch (t: Throwable) {
            val msg = formatAdbException("Pairing failed at $host:$port", t)
            failAdbState(msg)
            return@withContext Result.failure(IllegalStateException(msg, t))
        } finally {
            _adbState.update { it.copy(isPairing = false) }
        }

        val explicitConnectPort = connectPortText.trim().toIntOrNull()
        if (explicitConnectPort != null) {
            return@withContext connectDirect(host, explicitConnectPort.toString())
        }

        val discoveredPort = _adbState.value.discoveredConnectPort
        if (discoveredPort != null && discoveredPort in 1..65535) {
            val discoveredHost = _adbState.value.discoveredHost.ifEmpty { host }
            val directRes = connectDirect(discoveredHost, discoveredPort.toString())
            if (directRes.isSuccess) return@withContext directRes
        }

        return@withContext autoConnect()
    }

    suspend fun connectDirect(hostInput: String, portText: String): Result<String> = withContext(Dispatchers.IO) {
        val host = hostInput.trim().ifEmpty { "127.0.0.1" }
        val port = portText.trim().toIntOrNull()

        if (port == null || port !in 1..65535) {
            val msg = "Invalid connect port '$portText'. Enter the Wireless Debugging port (or 5555 for TCP ADB)."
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
            if (isConnected) {
                runCatching { disconnect() }
            }
            val ok = connect(host, port)
            if (!ok || !isConnected) {
                val msg = "ADB handshake failed at $host:$port (connect() returned false)."
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            return@withContext verifyConnectedShell(host, port)
        } catch (t: Throwable) {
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
                statusMessage = "Discovering Wireless/TCP ADB via mDNS..."
            )
        }
        logger("ADB", LogLevel.INFO, "Auto-discovering ADB daemon (_adb-tls-connect / _adb._tcp)...")

        try {
            if (isConnected) {
                runCatching { disconnect() }
            }

            var tlsError: Throwable? = null
            val tlsConnected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    connectTls(context, 6000)
                } catch (e: AdbPairingRequiredException) {
                    val msg = "Pairing required: device does not trust Air-Force's ADB key yet. Open Wireless Debugging -> 'Pair device with pairing code' and pair first."
                    failAdbState(msg)
                    return@withContext Result.failure(IllegalStateException(msg, e))
                } catch (t: Throwable) {
                    tlsError = t
                    false
                }
            } else {
                false
            }

            if (tlsConnected && isConnected) {
                val port = _adbState.value.discoveredConnectPort ?: 0
                return@withContext verifyConnectedShell(hostAddress, port)
            }

            val tcpConnected = try {
                connectTcp(context, 4000)
            } catch (t: Throwable) {
                val primary = tlsError ?: t
                val msg = formatAdbException(
                    "Auto-connect failed (TLS & TCP mDNS found no active ADB daemon; ensure Wireless Debugging is ON and Wi-Fi is connected, or enter IP:Port manually)",
                    primary
                )
                failAdbState(msg)
                return@withContext Result.failure(IllegalStateException(msg, primary))
            }

            if (tcpConnected && isConnected) {
                val port = _adbState.value.discoveredConnectPort ?: 5555
                return@withContext verifyConnectedShell(hostAddress, port)
            }

            val msg = formatAdbException(
                "No ADB daemon connected via auto-discovery",
                tlsError ?: IllegalStateException("connectTls/connectTcp returned false")
            )
            failAdbState(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        } finally {
            _adbState.update { it.copy(isConnecting = false) }
        }
    }

    suspend fun disconnectAdb() = withContext(Dispatchers.IO) {
        try {
            disconnect()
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
            runCatching { disconnect() }
            val msg = "ADB socket connected to $host:$port, but shell verification ('id -u') failed: ${probe.combinedOutput.ifEmpty { "exit=${probe.exitCode}" }}"
            failAdbState(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val uid = probe.stdout.trim().toIntOrNull()
        if (uid == null) {
            runCatching { disconnect() }
            val msg = "Unexpected 'id -u' output from ADB shell: '${probe.stdout}'"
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

    suspend fun execShell(command: String, timeoutMs: Long = 15_000L): ShellResult = withContext(Dispatchers.IO) {
        if (!isConnected) {
            syncConnectionState()
            return@withContext ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = "Direct ADB is not connected"
            )
        }

        val marker = "__AF_EXIT_${System.nanoTime()}__"
        val escaped = command.replace("'", "'\"'\"'")
        val wrapped = "shell:sh -c '$escaped' 2>&1; printf '\\n$marker:%d\\n' \$?"

        var stream: AdbStream? = null
        try {
            stream = openStream(wrapped)
            val activeStream = stream
            val timedOut = AtomicBoolean(false)
            val rawOutput = coroutineScope {
                val watchdog = launch {
                    delay(timeoutMs)
                    timedOut.set(true)
                    runCatching { activeStream.close() }
                }
                try {
                    activeStream.openInputStream().bufferedReader().use { reader ->
                        reader.readText()
                    }
                } finally {
                    watchdog.cancel()
                }
            }

            if (timedOut.get()) {
                return@withContext ShellResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "ADB command timed out after ${timeoutMs / 1000}s: $command"
                )
            }

            val normalized = rawOutput.replace("\r\n", "\n")
            val lines = normalized.lines()
            val markerPrefix = "$marker:"
            val markerIdx = lines.indexOfLast { it.startsWith(markerPrefix) }
            if (markerIdx == -1) {
                return@withContext ShellResult(
                    exitCode = -1,
                    stdout = normalized.trimEnd(),
                    stderr = "ADB stream closed without exit code marker"
                )
            }

            val exitCode = lines[markerIdx].removePrefix(markerPrefix).trim().toIntOrNull() ?: -1
            val payload = lines.take(markerIdx).joinToString("\n").trimEnd()
            if (exitCode == 0) {
                ShellResult(exitCode = 0, stdout = payload, stderr = "")
            } else {
                ShellResult(
                    exitCode = exitCode,
                    stdout = "",
                    stderr = payload.ifEmpty { "ADB shell command exited with code $exitCode" }
                )
            }
        } catch (t: Throwable) {
            val errMsg = formatAdbException("ADB exec failed", t)
            logger("ADB", LogLevel.ERROR, errMsg)
            syncConnectionState()
            ShellResult(exitCode = -1, stdout = "", stderr = errMsg)
        } finally {
            runCatching { stream?.close() }
        }
    }

    private fun failAdbState(message: String) {
        _adbState.update {
            it.copy(
                isConnected = runCatching { isConnected }.getOrDefault(false),
                statusMessage = message,
                lastError = message
            )
        }
        logger("ADB", LogLevel.ERROR, message)
    }

    private fun formatAdbException(prefix: String, t: Throwable): String {
        val detail = when (t) {
            is AdbPairingRequiredException ->
                "Device requires pairing first (AdbPairingRequiredException)"
            is AdbAuthenticationFailedException ->
                "ADB key rejected / unauthorized (AdbAuthenticationFailedException). Re-pair or accept 'Allow debugging' popup."
            is ConnectException ->
                "Connection refused (${t.message}). Verify Wireless Debugging is ON and port number matches."
            is SocketTimeoutException ->
                "Connection timed out (${t.message}). Check host IP/port and Wi-Fi connection."
            is SSLException ->
                "TLS handshake/pairing rejected (${t.message}). Verify the 6-digit pairing code and port."
            else ->
                "${t.javaClass.simpleName}: ${t.message ?: "unknown error"}"
        }
        return "$prefix — $detail"
    }

    private fun loadOrCreateKeyPair(): Pair<PrivateKey, Certificate> {
        val keyFile = File(context.filesDir, "adb_private.pk8")
        val certFile = File(context.filesDir, "adb_cert.der")

        if (keyFile.exists() && certFile.exists()) {
            val loaded = runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                priv to cert
            }.onFailure { err ->
                logger("ADB", LogLevel.WARN, "Failed to load saved ADB keypair (${err.message}); regenerating.")
            }.getOrNull()
            if (loaded != null) return loaded
        }

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val kp = keyGen.generateKeyPair()

        val subject = X500Name("CN=AirForce,O=AirForceBoost")
        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        val notAfter = Date(System.currentTimeMillis() + 3650L * 86_400_000L)
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            kp.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        runCatching {
            keyFile.writeBytes(kp.private.encoded)
            certFile.writeBytes(cert.encoded)
        }.onFailure { err ->
            logger("ADB", LogLevel.WARN, "Could not persist ADB keypair to filesDir: ${err.message}")
        }

        return kp.private to cert
    }
}
