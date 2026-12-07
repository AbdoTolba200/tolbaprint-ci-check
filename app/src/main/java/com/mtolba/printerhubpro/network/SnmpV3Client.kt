package com.mtolba.printerhubpro.network

/**
 * §51.9 SNMP v3 identity: the settings-side types only.
 *
 * The wire format, the key localization and the exchange are the engine's (`snmp_v3.rs`), reached
 * through `RustNetBridge.snmpV3Probe`. What is left here is what the settings screen and the device
 * record carry: the credentials, the auth mode, and the result shape.
 *
 * Scope, stated honestly: the engine implements authNoPriv (MD5 or SHA-1) and noAuthNoPriv, and
 * refuses authPriv, so a device that requires privacy reports a reason instead of silently failing.
 * The credential is sent only to a host the engine has accepted as a private-LAN printer.
 */
data class SnmpV3Credentials(
    val user: String = "",
    val authProtocol: SnmpV3Auth = SnmpV3Auth.NONE,
    val authPassphrase: String = ""
) {
    val isUsable: Boolean
        get() = user.isNotBlank() && (authProtocol == SnmpV3Auth.NONE || authPassphrase.length >= 8)
}

enum class SnmpV3Auth { NONE, MD5, SHA1 }

data class SnmpV3Result(
    val ok: Boolean = false,
    val engineId: String = "",
    val values: Map<String, String> = emptyMap(),
    val reason: String = ""
)
