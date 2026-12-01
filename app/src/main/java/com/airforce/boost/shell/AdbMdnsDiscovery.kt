package com.airforce.boost.shell

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.ArrayDeque
import java.util.Collections

/**
 * Discovers local Wireless Debugging pairing/connect ports and TCP ADB ports via Android NsdManager.
 * - Serializes resolveService() requests to prevent FAILURE_ALREADY_ACTIVE drops.
 * - Tracks service loss (onServiceLost) and clears stale ports.
 * - Keeps pairing (_adb-tls-pairing._tcp) strictly separate from connect (_adb-tls-connect._tcp / _adb._tcp).
 * - Watches ConnectivityManager network/link changes to refresh discovery automatically.
 */
class AdbMdnsDiscovery(
    context: Context,
    private val onPairingDiscovered: (host: String, port: Int) -> Unit,
    private val onPairingLost: () -> Unit = {},
    private val onConnectDiscovered: (host: String, port: Int, isTls: Boolean) -> Unit,
    private val onConnectLost: () -> Unit = {},
    private val onNetworkChanged: () -> Unit = {},
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolveQueue = ArrayDeque<PendingResolve>()
    private var resolveInFlight = false
    private var resolveGeneration = 0L
    private var lastKnownLinkAddresses: Set<String> = emptySet()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var pairingServiceName: String? = null
    private var tlsConnectEndpoint: ResolvedEndpoint? = null
    private var tcpConnectEndpoint: ResolvedEndpoint? = null

    @Volatile
    private var running = false

    private data class PendingResolve(
        val serviceInfo: NsdServiceInfo,
        val serviceType: String,
        val attempts: Int = 0
    )

    private data class ResolvedEndpoint(
        val serviceName: String,
        val host: String,
        val port: Int,
        val isTls: Boolean
    )

    fun start() {
        synchronized(lock) {
            if (running) return
            val manager = nsdManager
            if (manager == null) {
                onError("Android NsdManager service is unavailable on this device.")
                return
            }
            running = true
            resolveGeneration++
            resolveInFlight = false
            resolveQueue.clear()
            pairingServiceName = null
            tlsConnectEndpoint = null
            tcpConnectEndpoint = null
            startDiscoveryLocked(manager)
            registerNetworkCallbackLocked()
        }
    }

    fun restart() {
        synchronized(lock) {
            val manager = nsdManager ?: return
            stopDiscoveryListenersLocked(manager)
            resolveGeneration++
            resolveInFlight = false
            resolveQueue.clear()
            pairingServiceName = null
            tlsConnectEndpoint = null
            tcpConnectEndpoint = null
            if (running) {
                startDiscoveryLocked(manager)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            resolveGeneration++
            resolveInFlight = false
            resolveQueue.clear()
            pairingServiceName = null
            tlsConnectEndpoint = null
            tcpConnectEndpoint = null
            unregisterNetworkCallbackLocked()
            val manager = nsdManager ?: return
            stopDiscoveryListenersLocked(manager)
        }
    }

    private fun startDiscoveryLocked(manager: NsdManager) {
        startServiceDiscovery(manager, SERVICE_TLS_PAIRING)
        startServiceDiscovery(manager, SERVICE_TLS_CONNECT)
        startServiceDiscovery(manager, SERVICE_ADB_TCP)
    }

    private fun stopDiscoveryListenersLocked(manager: NsdManager) {
        activeListeners.forEach { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        activeListeners.clear()
    }

    private fun startServiceDiscovery(
        manager: NsdManager,
        serviceType: String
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
                enqueueResolve(PendingResolve(serviceInfo, serviceType))
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (!running) return
                handleServiceLost(serviceType, serviceInfo.serviceName)
            }
        }

        try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            activeListeners += listener
        } catch (t: Throwable) {
            onError("Failed to start mDNS for $serviceType: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun handleServiceLost(serviceType: String, lostName: String?) {
        var lostPairing = false
        var fallbackConnect: ResolvedEndpoint? = null
        var lostConnect = false

        synchronized(lock) {
            when (serviceType) {
                SERVICE_TLS_PAIRING -> {
                    if (pairingServiceName == null || pairingServiceName == lostName) {
                        pairingServiceName = null
                        lostPairing = true
                    }
                }
                SERVICE_TLS_CONNECT -> {
                    if (tlsConnectEndpoint != null && (lostName == null || tlsConnectEndpoint?.serviceName == lostName)) {
                        tlsConnectEndpoint = null
                        fallbackConnect = tcpConnectEndpoint
                        if (fallbackConnect == null) {
                            lostConnect = true
                        }
                    }
                }
                SERVICE_ADB_TCP -> {
                    if (tcpConnectEndpoint != null && (lostName == null || tcpConnectEndpoint?.serviceName == lostName)) {
                        tcpConnectEndpoint = null
                        if (tlsConnectEndpoint == null) {
                            lostConnect = true
                        }
                    }
                }
            }
        }

        if (lostPairing) {
            onPairingLost()
        }
        fallbackConnect?.let { endpoint ->
            onConnectDiscovered(endpoint.host, endpoint.port, endpoint.isTls)
        }
        if (lostConnect) {
            onConnectLost()
        }
    }

    private fun enqueueResolve(item: PendingResolve) {
        synchronized(lock) {
            if (!running) return
            resolveQueue.addLast(item)
            drainResolveQueueLocked()
        }
    }

    private fun drainResolveQueueLocked() {
        if (!running || resolveInFlight) return
        val next = resolveQueue.pollFirst() ?: return
        val manager = nsdManager ?: return
        resolveInFlight = true
        val gen = resolveGeneration

        val timeoutRunnable = Runnable {
            synchronized(lock) {
                if (resolveInFlight && resolveGeneration == gen) {
                    resolveInFlight = false
                    drainResolveQueueLocked()
                }
            }
        }
        mainHandler.postDelayed(timeoutRunnable, RESOLVE_TIMEOUT_MS)

        resolveServiceCompat(manager, next, onComplete = { retryItem ->
            mainHandler.removeCallbacks(timeoutRunnable)
            synchronized(lock) {
                if (resolveGeneration == gen) {
                    resolveInFlight = false
                    if (retryItem != null && running) {
                        mainHandler.postDelayed({ enqueueResolve(retryItem) }, RESOLVE_RETRY_DELAY_MS)
                    } else {
                        drainResolveQueueLocked()
                    }
                }
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(
        manager: NsdManager,
        item: PendingResolve,
        onComplete: (retryItem: PendingResolve?) -> Unit
    ) {
        try {
            manager.resolveService(item.serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && item.attempts < MAX_RESOLVE_RETRIES) {
                        onComplete(item.copy(attempts = item.attempts + 1))
                        return
                    }
                    if (errorCode != NsdManager.FAILURE_ALREADY_ACTIVE) {
                        onError("mDNS resolve failed for ${info.serviceName}: ${nsdErrorName(errorCode)}")
                    }
                    onComplete(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    try {
                        if (running) {
                            val host = extractHostAddress(info)
                            val port = info.port
                            if (host != null && port in 1..65535 && isLocalInterfaceAddress(host)) {
                                dispatchResolved(item.serviceType, info.serviceName, host, port)
                            }
                        }
                    } finally {
                        onComplete(null)
                    }
                }
            })
        } catch (t: Throwable) {
            onError("mDNS resolve error: ${t.message ?: t.javaClass.simpleName}")
            onComplete(null)
        }
    }

    private fun dispatchResolved(
        serviceType: String,
        serviceName: String,
        host: String,
        port: Int
    ) {
        when (serviceType) {
            SERVICE_TLS_PAIRING -> {
                synchronized(lock) {
                    pairingServiceName = serviceName
                }
                onPairingDiscovered(host, port)
            }
            SERVICE_TLS_CONNECT -> {
                val endpoint = ResolvedEndpoint(serviceName, host, port, isTls = true)
                synchronized(lock) {
                    tlsConnectEndpoint = endpoint
                }
                onConnectDiscovered(host, port, true)
            }
            SERVICE_ADB_TCP -> {
                var shouldEmit = false
                synchronized(lock) {
                    tcpConnectEndpoint = ResolvedEndpoint(serviceName, host, port, isTls = false)
                    shouldEmit = (tlsConnectEndpoint == null)
                }
                if (shouldEmit) {
                    onConnectDiscovered(host, port, false)
                }
            }
        }
    }

    private fun registerNetworkCallbackLocked() {
        val cm = connectivityManager ?: return
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val currentAddrs = extractLinkAddresses(cm.getLinkProperties(network))
                val changed = synchronized(lock) {
                    val prev = lastKnownLinkAddresses
                    lastKnownLinkAddresses = currentAddrs
                    prev.isNotEmpty() && prev != currentAddrs
                }
                if (changed && running) {
                    onNetworkChanged()
                    restart()
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val currentAddrs = extractLinkAddresses(linkProperties)
                val changed = synchronized(lock) {
                    val prev = lastKnownLinkAddresses
                    lastKnownLinkAddresses = currentAddrs
                    prev.isNotEmpty() && prev != currentAddrs
                }
                if (changed && running) {
                    onNetworkChanged()
                    restart()
                }
            }

            override fun onLost(network: Network) {
                if (running) {
                    onNetworkChanged()
                }
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallbackLocked() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
        lastKnownLinkAddresses = emptySet()
    }

    private fun extractLinkAddresses(lp: LinkProperties?): Set<String> {
        if (lp == null) return emptySet()
        return lp.linkAddresses.mapNotNull { it.address.hostAddress?.substringBefore('%') }.toSet()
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
        }.getOrDefault(false)
    }

    private fun nsdErrorName(code: Int): String = when (code) {
        NsdManager.FAILURE_INTERNAL_ERROR -> "FAILURE_INTERNAL_ERROR ($code)"
        NsdManager.FAILURE_ALREADY_ACTIVE -> "FAILURE_ALREADY_ACTIVE ($code)"
        NsdManager.FAILURE_MAX_LIMIT -> "FAILURE_MAX_LIMIT ($code)"
        else -> "errorCode=$code"
    }

    companion object {
        private const val TAG = "AdbMdnsDiscovery"
        const val SERVICE_TLS_PAIRING = "_adb-tls-pairing._tcp"
        const val SERVICE_TLS_CONNECT = "_adb-tls-connect._tcp"
        const val SERVICE_ADB_TCP = "_adb._tcp"
        private const val RESOLVE_TIMEOUT_MS = 2500L
        private const val RESOLVE_RETRY_DELAY_MS = 160L
        private const val MAX_RESOLVE_RETRIES = 3
    }
}
