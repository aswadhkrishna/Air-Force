package com.airforce.boost.shell

import com.airforce.boost.model.AdbConnectionState

/**
 * Pure, testable state synchronization for the Wireless ADB connection panel.
 * Keeps discovered host/connect/pairing ports authoritative while protecting active user typing,
 * clearing stale mDNS values on discovery stop/loss, and keeping pairing & connect ports separate.
 */
data class AdbEndpointFormState(
    val hostInput: String = "127.0.0.1",
    val hostManualOverride: Boolean = false,
    val pairingPortInput: String = "",
    val pairingPortManualOverride: Boolean = false,
    val pairingCodeInput: String = "",
    val connectPortInput: String = "",
    val connectPortManualOverride: Boolean = false,
    val lastSyncedHost: String = "",
    val lastSyncedPairingPort: Int? = null,
    val lastSyncedConnectPort: Int? = null
) {
    fun withHostChanged(raw: String): AdbEndpointFormState {
        return copy(
            hostInput = raw,
            hostManualOverride = raw.isNotBlank()
        )
    }

    fun withPairingPortChanged(raw: String): AdbEndpointFormState {
        val digits = raw.filter { it.isDigit() }
        return copy(
            pairingPortInput = digits,
            pairingPortManualOverride = digits.isNotEmpty()
        )
    }

    fun withPairingCodeChanged(raw: String): AdbEndpointFormState {
        return copy(pairingCodeInput = raw.filter { it.isDigit() }.take(6))
    }

    fun withConnectPortChanged(raw: String): AdbEndpointFormState {
        val cleaned = raw.replace("\n", "").replace("\r", "")
        return copy(
            connectPortInput = cleaned,
            connectPortManualOverride = cleaned.isNotBlank()
        )
    }

    fun applyDiscoveredConnectPort(port: Int): AdbEndpointFormState {
        return copy(
            connectPortInput = port.toString(),
            connectPortManualOverride = false,
            lastSyncedConnectPort = port
        )
    }

    fun syncWithDiscovery(
        adbState: AdbConnectionState,
        hostFocused: Boolean = false,
        pairingPortFocused: Boolean = false,
        connectPortFocused: Boolean = false
    ): AdbEndpointFormState {
        var next = this

        val discoveredHost = adbState.discoveredHost.trim()
        next = if (discoveredHost.isNotEmpty()) {
            if (!hostFocused && (!next.hostManualOverride || discoveredHost != next.lastSyncedHost)) {
                next.copy(
                    hostInput = discoveredHost,
                    hostManualOverride = false,
                    lastSyncedHost = discoveredHost
                )
            } else {
                next
            }
        } else {
            if (!hostFocused && !next.hostManualOverride) {
                next.copy(
                    hostInput = "127.0.0.1",
                    lastSyncedHost = ""
                )
            } else {
                next
            }
        }

        val discoveredPairing = adbState.discoveredPairingPort?.takeIf { it in 1..65535 }
        next = if (discoveredPairing != null) {
            if (!pairingPortFocused && (!next.pairingPortManualOverride || discoveredPairing != next.lastSyncedPairingPort)) {
                next.copy(
                    pairingPortInput = discoveredPairing.toString(),
                    pairingPortManualOverride = false,
                    lastSyncedPairingPort = discoveredPairing
                )
            } else {
                next
            }
        } else {
            if (!pairingPortFocused && !next.pairingPortManualOverride) {
                next.copy(
                    pairingPortInput = "",
                    lastSyncedPairingPort = null
                )
            } else {
                next
            }
        }

        val discoveredConnect = adbState.discoveredConnectPort?.takeIf { it in 1..65535 }
        next = if (discoveredConnect != null) {
            if (!connectPortFocused && (!next.connectPortManualOverride || discoveredConnect != next.lastSyncedConnectPort)) {
                next.copy(
                    connectPortInput = discoveredConnect.toString(),
                    connectPortManualOverride = false,
                    lastSyncedConnectPort = discoveredConnect
                )
            } else {
                next
            }
        } else {
            if (!connectPortFocused && !next.connectPortManualOverride) {
                next.copy(
                    connectPortInput = "",
                    lastSyncedConnectPort = null
                )
            } else {
                next
            }
        }

        return next
    }
}
