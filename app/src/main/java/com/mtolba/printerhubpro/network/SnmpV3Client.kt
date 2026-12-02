package com.mtolba.printerhubpro.network

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * §51.9 SNMP v3 identity read (USM, noAuthNoPriv and authNoPriv).
 *
 * Why a second SNMP path: v1/v2c still runs through the native probe with a community
 * string, but a printer with SNMP v3 enabled answers nothing to a community request. Its
 * sysDescr, hrDeviceDescr and prtGeneralPrinterName are the most precise identity this app
 * can get, so a v3-only device must not fall back to "unknown".
 *
 * Scope, stated honestly:
 *  - authNoPriv (MD5 or SHA-1) and noAuthNoPriv are implemented;
 *  - authPriv (DES/AES encryption) is NOT implemented, so a device that requires privacy
 *    reports a reason instead of silently failing;
 *  - the wire format and key localization are unit-tested against the RFC 3414 vectors;
 *    the socket path can only be proven against a real printer.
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

/** Minimal BER writer, enough for the v3 message shape in RFC 3412/3414. */
object Ber {

    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val length = content.size
        when {
            length < 0x80 -> out.write(length)
            length < 0x100 -> { out.write(0x81); out.write(length) }
            length < 0x10000 -> { out.write(0x82); out.write(length shr 8); out.write(length and 0xFF) }
            else -> {
                out.write(0x83)
                out.write(length shr 16)
                out.write((length shr 8) and 0xFF)
                out.write(length and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    fun sequence(vararg parts: ByteArray): ByteArray =
        tlv(0x30, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    /** Minimal two's-complement INTEGER, sign byte kept. */
    fun integer(value: Int): ByteArray {
        val raw = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
        var start = 0
        while (start < 3) {
            val current = raw[start].toInt() and 0xFF
            val next = raw[start + 1].toInt() and 0xFF
            if (current == 0 && (next and 0x80) == 0) start++ else break
        }
        return tlv(0x02, raw.copyOfRange(start, 4))
    }

    fun octetString(value: ByteArray): ByteArray = tlv(0x04, value)

    fun octetString(value: String): ByteArray = octetString(value.toByteArray(Charsets.UTF_8))

    fun nullValue(): ByteArray = tlv(0x05, ByteArray(0))

    /**
     * Encodes a dotted OID. Every subidentifier is a base-128 varint, including the first
     * one: 40 * first + second, which is why 2.100 is two bytes and not one.
     */
    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').mapNotNull { it.toIntOrNull() }
        if (arcs.size < 2) return tlv(0x06, ByteArray(0))
        val out = ByteArrayOutputStream()
        writeSubidentifier(out, arcs[0] * 40 + arcs[1])
        arcs.drop(2).forEach { arc -> writeSubidentifier(out, arc) }
        return tlv(0x06, out.toByteArray())
    }

    /** Base-128 varint: leading bytes carry the high 7-bit groups with the top bit set. */
    private fun writeSubidentifier(out: ByteArrayOutputStream, subidentifier: Int) {
        val stack = ArrayDeque<Int>()
        var value = subidentifier
        stack.addFirst(value and 0x7F)
        value = value shr 7
        while (value > 0) {
            stack.addFirst((value and 0x7F) or 0x80)
            value = value shr 7
        }
        stack.forEach { out.write(it) }
    }
}

/** One TLV read back out of a BER buffer. */
data class BerElement(val tag: Int, val content: ByteArray, val end: Int)

object SnmpBerReader {

    fun read(bytes: ByteArray, offset: Int = 0): BerElement? {
        if (offset + 2 > bytes.size) return null
        val tag = bytes[offset].toInt() and 0xFF
        var position = offset + 1
        var length = bytes[position].toInt() and 0xFF
        position += 1
        if (length and 0x80 != 0) {
            val count = length and 0x7F
            if (count == 0 || position + count > bytes.size) return null
            length = 0
            repeat(count) {
                length = (length shl 8) or (bytes[position].toInt() and 0xFF)
                position += 1
            }
        }
        if (position + length > bytes.size) return null
        return BerElement(tag, bytes.copyOfRange(position, position + length), position + length)
    }

    fun children(content: ByteArray): List<BerElement> {
        val out = mutableListOf<BerElement>()
        var offset = 0
        while (offset < content.size) {
            val element = read(content, offset) ?: break
            out += element
            offset = element.end
        }
        return out
    }

    fun integerValue(element: BerElement?): Int {
        if (element == null) return 0
        var value = 0
        element.content.forEach { value = (value shl 8) or (it.toInt() and 0xFF) }
        return value
    }

    /**
     * Decodes a dotted OID. Every subidentifier is a base-128 varint, so the first one is
     * read as a varint too and split on its value: below 40 is 0.x, below 80 is 1.(x - 40),
     * anything else is 2.(x - 80). Reading the first byte alone only works while it is
     * below 0x80, which is the special case that hid the bug.
     */
    fun oidValue(element: BerElement?): String {
        if (element == null || element.content.isEmpty()) return ""
        val arcs = mutableListOf<Int>()
        var value = 0
        var firstSeen = false
        element.content.forEach { byte ->
            val b = byte.toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            if (b and 0x80 == 0) {
                if (!firstSeen) {
                    firstSeen = true
                    when {
                        value < 40 -> { arcs += 0; arcs += value }
                        value < 80 -> { arcs += 1; arcs += value - 40 }
                        else -> { arcs += 2; arcs += value - 80 }
                    }
                } else {
                    arcs += value
                }
                value = 0
            }
        }
        return arcs.joinToString(".")
    }

    fun stringValue(element: BerElement?): String {
        if (element == null) return ""
        return when (element.tag) {
            0x04 -> String(element.content, Charsets.UTF_8).trim()
            0x02, 0x41, 0x42, 0x43, 0x46 -> integerValue(element).toString()
            else -> ""
        }
    }
}

object SnmpV3Client {

    const val DEFAULT_PORT = 161
    private const val MSG_FLAG_AUTH = 0x01
    private const val MSG_FLAG_REPORTABLE = 0x04
    private const val SECURITY_MODEL_USM = 3
    private const val MAX_MSG_SIZE = 65507

    val IDENTITY_OIDS: Map<String, String> = linkedMapOf(
        "sysDescr" to "1.3.6.1.2.1.1.1.0",
        "sysObjectID" to "1.3.6.1.2.1.1.2.0",
        "hrDeviceDescr" to "1.3.6.1.2.1.25.3.2.1.3.1",
        "prtGeneralPrinterName" to "1.3.6.1.2.1.43.5.1.1.16.1"
    )

    /** RFC 3414 A.2: the passphrase is hashed into a 1 MB repeated stream. */
    fun passwordKey(passphrase: String, auth: SnmpV3Auth): ByteArray {
        val digest = digestFor(auth) ?: return ByteArray(0)
        val bytes = passphrase.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return ByteArray(0)
        val chunk = ByteArray(64)
        var position = 0
        repeat(1_048_576) {
            chunk[position % 64] = bytes[position % bytes.size]
            position += 1
            if (position % 64 == 0) digest.update(chunk)
        }
        return digest.digest()
    }

    /** RFC 3414 A.2: Kul = H(Ku || engineID || Ku). */
    fun localizedKey(passphrase: String, engineId: ByteArray, auth: SnmpV3Auth): ByteArray {
        val digest = digestFor(auth) ?: return ByteArray(0)
        val ku = passwordKey(passphrase, auth)
        if (ku.isEmpty()) return ByteArray(0)
        digest.update(ku)
        digest.update(engineId)
        digest.update(ku)
        return digest.digest()
    }

    /** RFC 3414 7.3: HMAC over the message, truncated to 12 bytes. */
    fun authParameter(auth: SnmpV3Auth, localizedKey: ByteArray, message: ByteArray): ByteArray {
        val algorithm = when (auth) {
            SnmpV3Auth.MD5 -> "HmacMD5"
            SnmpV3Auth.SHA1 -> "HmacSHA1"
            SnmpV3Auth.NONE -> return ByteArray(0)
        }
        val mac = Mac.getInstance(algorithm)
        mac.init(SecretKeySpec(localizedKey, algorithm))
        return mac.doFinal(message).copyOf(12)
    }

    private fun digestFor(auth: SnmpV3Auth): MessageDigest? = when (auth) {
        SnmpV3Auth.MD5 -> MessageDigest.getInstance("MD5")
        SnmpV3Auth.SHA1 -> MessageDigest.getInstance("SHA-1")
        SnmpV3Auth.NONE -> null
    }

    /** The whole v3 GetRequest, with the auth field computed over the zeroed message. */
    fun buildGetRequest(
        msgId: Int,
        engineId: ByteArray,
        engineBoots: Int,
        engineTime: Int,
        credentials: SnmpV3Credentials,
        oids: List<String> = IDENTITY_OIDS.values.toList(),
        reportable: Boolean = true,
        requestId: Int = msgId
    ): ByteArray {
        val authenticated = credentials.authProtocol != SnmpV3Auth.NONE && engineId.isNotEmpty()
        val authKey = if (authenticated) {
            localizedKey(credentials.authPassphrase, engineId, credentials.authProtocol)
        } else {
            ByteArray(0)
        }
        val varbinds = oids.map { oid -> Ber.sequence(Ber.oid(oid), Ber.nullValue()) }
            .fold(ByteArray(0)) { acc, part -> acc + part }
        val pdu = Ber.tlv(
            0xA0,
            Ber.integer(requestId) + Ber.integer(0) + Ber.integer(0) + Ber.sequence(varbinds)
        )
        val scopedPdu = Ber.sequence(Ber.octetString(engineId), Ber.octetString(""), pdu)

        fun assemble(authField: ByteArray): ByteArray {
            val usm = Ber.sequence(
                Ber.octetString(engineId),
                Ber.integer(engineBoots),
                Ber.integer(engineTime),
                Ber.octetString(credentials.user),
                Ber.octetString(authField),
                Ber.octetString(ByteArray(0))
            )
            var flags = 0
            if (authenticated) flags = flags or MSG_FLAG_AUTH
            if (reportable) flags = flags or MSG_FLAG_REPORTABLE
            val globalData = Ber.sequence(
                Ber.integer(msgId),
                Ber.integer(MAX_MSG_SIZE),
                Ber.octetString(byteArrayOf(flags.toByte())),
                Ber.integer(SECURITY_MODEL_USM)
            )
            return Ber.sequence(Ber.integer(3), globalData, Ber.octetString(usm), scopedPdu)
        }

        if (authKey.isEmpty()) return assemble(ByteArray(0))
        val computed = authParameter(credentials.authProtocol, authKey, assemble(ByteArray(12)))
        return assemble(computed)
    }

    data class ParsedResponse(
        val engineId: ByteArray = ByteArray(0),
        val engineBoots: Int = 0,
        val engineTime: Int = 0,
        val values: Map<String, String> = emptyMap(),
        val isReport: Boolean = false,
        val reason: String = ""
    )

    /** Reads a response: engine id, the values it carried, and what kind of PDU it was. */
    fun parseResponse(bytes: ByteArray): ParsedResponse {
        val outer = SnmpBerReader.read(bytes) ?: return ParsedResponse(reason = "not a BER message")
        if (outer.tag != 0x30) return ParsedResponse(reason = "not a sequence")
        val parts = SnmpBerReader.children(outer.content)
        if (parts.size < 4) return ParsedResponse(reason = "short v3 message")
        val version = SnmpBerReader.integerValue(parts[0])
        if (version != 3) return ParsedResponse(reason = "not SNMP v3 (version $version)")
        val securityParameters = SnmpBerReader.read(parts[2].content)
        val usm = securityParameters?.let { SnmpBerReader.children(it.content) }.orEmpty()
        val engineId = usm.getOrNull(0)?.content ?: ByteArray(0)
        val boots = SnmpBerReader.integerValue(usm.getOrNull(1))
        val time = SnmpBerReader.integerValue(usm.getOrNull(2))

        // parts[3] is the scoped PDU sequence itself; its content is the sequence body.
        if (parts[3].tag != 0x30) {
            return ParsedResponse(reason = "scoped PDU is not a sequence", engineId = engineId)
        }
        val scopedParts = SnmpBerReader.children(parts[3].content)
        val pdu = scopedParts.lastOrNull()
            ?: return ParsedResponse(reason = "empty scoped PDU", engineId = engineId)
        val isReport = pdu.tag == 0xA8
        val pduParts = SnmpBerReader.children(pdu.content)
        val varbinds = pduParts.lastOrNull()
        val values = linkedMapOf<String, String>()
        if (varbinds != null) {
            SnmpBerReader.children(varbinds.content).forEach { varbind ->
                val pair = SnmpBerReader.children(varbind.content)
                val oid = SnmpBerReader.oidValue(pair.getOrNull(0))
                val value = SnmpBerReader.stringValue(pair.getOrNull(1))
                if (oid.isNotBlank()) values[oid] = value
            }
        }
        return ParsedResponse(
            engineId = engineId,
            engineBoots = boots,
            engineTime = time,
            values = values,
            isReport = isReport,
            reason = if (isReport) "device answered with a REPORT" else ""
        )
    }

    /**
     * Full exchange: discover the engine id, then read the identity OIDs.
     * Never throws; every failure comes back as `reason`.
     */
    fun probe(
        host: String,
        credentials: SnmpV3Credentials,
        timeoutMs: Int = 1500,
        port: Int = DEFAULT_PORT
    ): SnmpV3Result {
        if (!credentials.isUsable) return SnmpV3Result(reason = "SNMP v3 credentials incomplete")
        return runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs.coerceIn(300, 5000)
                val address = InetAddress.getByName(host)

                fun exchange(payload: ByteArray): ParsedResponse? {
                    socket.send(DatagramPacket(payload, payload.size, address, port))
                    val buffer = ByteArray(2048)
                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    return parseResponse(buffer.copyOfRange(0, response.length))
                }

                // Engine discovery: empty engine id, no auth, reportable.
                val discovery = exchange(
                    buildGetRequest(
                        msgId = (System.nanoTime() and 0x7FFFFFFF).toInt(),
                        engineId = ByteArray(0),
                        engineBoots = 0,
                        engineTime = 0,
                        credentials = credentials.copy(authProtocol = SnmpV3Auth.NONE, authPassphrase = ""),
                        oids = emptyList()
                    )
                ) ?: return@runCatching SnmpV3Result(reason = "no response to engine discovery")

                if (discovery.engineId.isEmpty()) {
                    return@runCatching SnmpV3Result(reason = "device did not return an engine id")
                }

                val response = exchange(
                    buildGetRequest(
                        msgId = (System.nanoTime() and 0x7FFFFFFF).toInt(),
                        engineId = discovery.engineId,
                        engineBoots = discovery.engineBoots,
                        engineTime = discovery.engineTime,
                        credentials = credentials
                    )
                ) ?: return@runCatching SnmpV3Result(reason = "no response to identity request")

                val named = linkedMapOf<String, String>()
                IDENTITY_OIDS.forEach { (name, oid) ->
                    val value = response.values[oid].orEmpty()
                    if (value.isNotBlank()) named[name] = value
                }
                SnmpV3Result(
                    ok = named.isNotEmpty(),
                    engineId = discovery.engineId.joinToString("") { String.format(Locale.US, "%02x", it) },
                    values = named,
                    reason = when {
                        named.isNotEmpty() -> ""
                        response.isReport -> "device answered with a REPORT (check user/auth)"
                        else -> "device answered without identity values"
                    }
                )
            }
        }.getOrElse { error ->
            SnmpV3Result(reason = "SNMP v3 exchange failed: ${error.javaClass.simpleName}")
        }
    }
}
