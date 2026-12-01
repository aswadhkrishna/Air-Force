package com.airforce.boost.shell

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

/**
 * Discovers local Wireless Debugging pairing/connect ports and TCP ADB ports via Android NsdManager,
 * surfacing real NsdManager failure codes instead of silently ignoring them.
 */
class AdbMdnsDiscovery(
    context: Context,
    private val onPairingDiscovered: (host: String, port: Int) -> Unit,
    private val onConnectDiscovered: (host: String, port: Int) -> Unit,
    private val onError: (String) -> Unit
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val lock = Any()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    @Volatile
    private var running = false

    fun start() {
        synchronized(lock) {
            if (running) return
            val manager = nsdManager
            if (manager == null) {
                onError("Android NsdManager service is unavailable on this device.")
                return
            }
            running = true
            startServiceDiscovery(manager, SERVICE_TLS_PAIRING) { host, port ->
                onPairingDiscovered(host, port)
            }
            startServiceDiscovery(manager, SERVICE_TLS_CONNECT) { host, port ->
                onConnectDiscovered(host, port)
            }
            startServiceDiscovery(manager, SERVICE_ADB_TCP) { host, port ->
                onConnectDiscovered(host, port)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            val manager = nsdManager ?: return
            activeListeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            activeListeners.clear()
        }
    }

    private fun startServiceDiscovery(
        manager: NsdManager,
        serviceType: String,
        onResolvedLocal: (host: String, port: Int) -> Unit
    ) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onStartDiscoveryFailed(regType: String, errorCode: Int) {
                onError("mDNS discovery failed for $regType (${nsdErrorName(errorCode)})")
            }

            override fun onDiscoveryStopped(regType: String) {}

            override fun onStopDiscoveryFailed(regType: String, errorCode: Int) {
                Log.w(TAG, "stopServiceDiscovery failed for $regType: $errorCode")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!running) return
                resolveServiceCompat(manager, serviceInfo, onResolvedLocal)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }

        try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            activeListeners += listener
        } catch (t: Throwable) {
            onError("Failed to start mDNS for $serviceType: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onResolvedLocal: (host: String, port: Int) -> Unit
    ) {
        try {
            manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (errorCode != NsdManager.FAILURE_ALREADY_ACTIVE) {
                        onError("mDNS resolve failed for ${info.serviceName}: ${nsdErrorName(errorCode)}")
                    }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (!running) return
                    val host = extractHostAddress(info) ?: return
                    val port = info.port
                    if (port in 1..65535 && isLocalInterfaceAddress(host)) {
                        onResolvedLocal(host, port)
                    }
                }
            })
        } catch (t: Throwable) {
            onError("mDNS resolve error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun extractHostAddress(info: NsdServiceInfo): String? {
        val addr: InetAddress? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull() ?: info.host
        } else {
            info.host
        }
        return addr?.hostAddress?.substringBefore('%')
    }

    private fun isLocalInterfaceAddress(hostIp: String): Boolean {
        if (hostIp == "127.0.0.1" || hostIp == "::1") return true
        return runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces()).any { iface ->
                Collections.list(iface.inetAddresses).any { addr ->
                    addr.hostAddress?.substringBefore('%') == hostIp
                }
            }
        }.getOrDefault(true)
    }

    private fun nsdErrorName(code: Int): String = when (code) {
        NsdManager.FAILURE_INTERNAL_ERROR -> "FAILURE_INTERNAL_ERROR ($code)"
        NsdManager.FAILURE_ALREADY_ACTIVE -> "FAILURE_ALREADY_ACTIVE ($code)"
        NsdManager.FAILURE_MAX_LIMIT -> "FAILURE_MAX_LIMIT ($code)"
        else -> "errorCode=$code"
    }

    companion object {
        private const val TAG = "AdbMdnsDiscovery"
        private const val SERVICE_TLS_PAIRING = "_adb-tls-pairing._tcp"
        private const val SERVICE_TLS_CONNECT = "_adb-tls-connect._tcp"
        private const val SERVICE_ADB_TCP = "_adb._tcp"
    }
}
