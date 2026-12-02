package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.9: SNMP v3 identity read. The key localization and the message shape are checked
 * against RFC 3414's own published values, not against this implementation's output.
 */
class SnmpV3ClientTest {

    private val rfcEngineId = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { String.format("%02x", it) }

    /** Literal bytes, so the decoder is checked against a document and not against the encoder. */
    private fun bytes(vararg values: Int): ByteArray = values.map { it.toByte() }.toByteArray()

    @Test
    fun rfc3414Md5KeysMatchThePublishedVectors() {
        // RFC 3414 A.3.1: passphrase "maplesyrup", engineID ...0002.
        assertEquals(
            "9faf3283884e92834ebc9847d8edd963",
            hex(SnmpV3Client.passwordKey("maplesyrup", SnmpV3Auth.MD5))
        )
        assertEquals(
            "526f5eed9fcce26f8964c2930787d82b",
            hex(SnmpV3Client.localizedKey("maplesyrup", rfcEngineId, SnmpV3Auth.MD5))
        )
    }

    @Test
    fun rfc3414Sha1LocalisedKeyMatchesThePublishedVector() {
        assertEquals(
            "6695febc9288e36282235fc7151f128497b38f3f",
            hex(SnmpV3Client.localizedKey("maplesyrup", rfcEngineId, SnmpV3Auth.SHA1))
        )
    }

    @Test
    fun aShortPassphraseIsRefusedBeforeAnyNetworkCall() {
        val result = SnmpV3Client.probe(
            host = "192.168.1.42",
            credentials = SnmpV3Credentials(user = "monitor", authProtocol = SnmpV3Auth.SHA1, authPassphrase = "short")
        )
        assertFalse(result.ok)
        assertTrue(result.reason.contains("incomplete"))
    }

    @Test
    fun integersUseMinimalTwosComplementEncoding() {
        assertEquals("020100", hex(Ber.integer(0)))
        assertEquals("020103", hex(Ber.integer(3)))
        assertEquals("02020080", hex(Ber.integer(128)))
        assertEquals("020200ff", hex(Ber.integer(255)))
        assertEquals("02020100", hex(Ber.integer(256)))
    }

    @Test
    fun oidEncodingMatchesTheKnownBytesForSysDescr() {
        assertEquals("06082b06010201010100", hex(Ber.oid("1.3.6.1.2.1.1.1.0")))
        assertEquals("06082b06010201010200", hex(Ber.oid("1.3.6.1.2.1.1.2.0")))
    }

    /**
     * The varint fix must not move a single byte for an OID the app actually sends. These
     * four are captured from the encoder as it stood before the fix.
     */
    @Test
    fun theIdentityOidsEncodeToTheSameBytesAsBeforeTheVarintFix() {
        assertEquals("06082b06010201010100", hex(Ber.oid(SnmpV3Client.IDENTITY_OIDS.getValue("sysDescr"))))
        assertEquals("06082b06010201010200", hex(Ber.oid(SnmpV3Client.IDENTITY_OIDS.getValue("sysObjectID"))))
        assertEquals("060b2b06010201190302010301", hex(Ber.oid(SnmpV3Client.IDENTITY_OIDS.getValue("hrDeviceDescr"))))
        assertEquals("060b2b060102012b0501011001", hex(Ber.oid(SnmpV3Client.IDENTITY_OIDS.getValue("prtGeneralPrinterName"))))
    }

    @Test
    fun anArcAboveOneTwentySevenIsEncodedAsAVarint() {
        // 1.3.6.1.4.1.9999: 9999 = 78 * 128 + 15, so the last subidentifier is 0xCE 0x0F.
        val oid = "1.3.6.1.4.1.9999"
        assertEquals("06072b06010401ce0f", hex(Ber.oid(oid)))
        assertEquals(
            oid,
            SnmpBerReader.oidValue(
                SnmpBerReader.read(bytes(0x06, 0x07, 0x2b, 0x06, 0x01, 0x04, 0x01, 0xce, 0x0f))
            )
        )
        // 2435 = 19 * 128 + 3, the shape a vendor enterprise number takes.
        assertEquals("06072b060104019303", hex(Ber.oid("1.3.6.1.4.1.2435")))
    }

    @Test
    fun aTwoArcOidSplitsOnTheSubidentifierValueNotTheFirstByte() {
        // 2.100 packs to 40 * 2 + 100 = 180 = 1 * 128 + 52, so 0x81 0x34, not one byte.
        assertEquals("0603813403", hex(Ber.oid("2.100.3")))
        assertEquals(
            "2.100.3",
            SnmpBerReader.oidValue(SnmpBerReader.read(bytes(0x06, 0x03, 0x81, 0x34, 0x03)))
        )
        // 2.48 is the first 2.x arc that needs a second byte: 40 * 2 + 48 = 128.
        assertEquals("0603810033", hex(Ber.oid("2.48.51")))
        assertEquals(
            "2.48.51",
            SnmpBerReader.oidValue(SnmpBerReader.read(bytes(0x06, 0x03, 0x81, 0x00, 0x33)))
        )
        // The split is on the value, so 0.x, 1.x and 2.x all decode from one rule.
        assertEquals("0.39", SnmpBerReader.oidValue(SnmpBerReader.read(bytes(0x06, 0x01, 0x27))))
        assertEquals("1.39", SnmpBerReader.oidValue(SnmpBerReader.read(bytes(0x06, 0x01, 0x4f))))
        assertEquals("2.39", SnmpBerReader.oidValue(SnmpBerReader.read(bytes(0x06, 0x01, 0x77))))
    }

    @Test
    fun everyIdentityOidSurvivesAnEncodeDecodeRoundTrip() {
        SnmpV3Client.IDENTITY_OIDS.forEach { (_, oid) ->
            val encoded = Ber.oid(oid)
            val decoded = SnmpBerReader.read(encoded)
            assertEquals(0x06, decoded?.tag)
            assertEquals(oid, SnmpBerReader.oidValue(decoded))
        }
    }

    @Test
    fun anAuthenticatedRequestSetsTheAuthFlagAndCarriesTwelveBytes() {
        val message = SnmpV3Client.buildGetRequest(
            msgId = 7,
            engineId = rfcEngineId,
            engineBoots = 1,
            engineTime = 100,
            credentials = SnmpV3Credentials("monitor", SnmpV3Auth.SHA1, "maplesyrup")
        )
        val parts = SnmpBerReader.children(SnmpBerReader.read(message)!!.content)
        assertEquals(3, SnmpBerReader.integerValue(parts[0]))
        val flags = SnmpBerReader.children(parts[1].content)[2].content[0].toInt() and 0xFF
        assertTrue("auth flag must be set", flags and 0x01 != 0)
        assertTrue("reportable flag must be set", flags and 0x04 != 0)
        val usm = SnmpBerReader.children(SnmpBerReader.read(parts[2].content)!!.content)
        assertEquals("monitor", String(usm[3].content, Charsets.UTF_8))
        assertEquals(12, usm[4].content.size)
        assertTrue("auth parameter must not be all zeros", usm[4].content.any { it.toInt() != 0 })
    }

    @Test
    fun aNoAuthRequestLeavesTheAuthFieldEmptyAndTheFlagClear() {
        val message = SnmpV3Client.buildGetRequest(
            msgId = 9,
            engineId = rfcEngineId,
            engineBoots = 0,
            engineTime = 0,
            credentials = SnmpV3Credentials("monitor", SnmpV3Auth.NONE, "")
        )
        val parts = SnmpBerReader.children(SnmpBerReader.read(message)!!.content)
        val flags = SnmpBerReader.children(parts[1].content)[2].content[0].toInt() and 0xFF
        assertEquals(0x04, flags)
        val usm = SnmpBerReader.children(SnmpBerReader.read(parts[2].content)!!.content)
        assertEquals(0, usm[4].content.size)
    }

    @Test
    fun engineDiscoveryAsksWithAnEmptyEngineIdAndNoVarbinds() {
        val message = SnmpV3Client.buildGetRequest(
            msgId = 11,
            engineId = ByteArray(0),
            engineBoots = 0,
            engineTime = 0,
            credentials = SnmpV3Credentials("monitor", SnmpV3Auth.SHA1, "maplesyrup"),
            oids = emptyList()
        )
        val parts = SnmpBerReader.children(SnmpBerReader.read(message)!!.content)
        val usm = SnmpBerReader.children(SnmpBerReader.read(parts[2].content)!!.content)
        assertEquals(0, usm[0].content.size)
        // No engine id yet means no localized key, so the auth field stays empty even
        // though a passphrase is configured.
        assertEquals(0, usm[4].content.size)
        val scoped = SnmpBerReader.children(parts[3].content)
        val pdu = SnmpBerReader.children(scoped.last().content)
        assertEquals(0xA0, scoped.last().tag)
        val varbinds = SnmpBerReader.children(pdu.last().content)
        assertEquals(0, varbinds.size)
    }

    @Test
    fun aResponseIsParsedIntoNamedIdentityValues() {
        // Build a GetResponse with this client's own writer, then read it back.
        fun varbind(oid: String, value: String): ByteArray =
            Ber.sequence(Ber.oid(oid), Ber.octetString(value))
        val varbinds = Ber.sequence(
            varbind("1.3.6.1.2.1.1.1.0", "Brother NC-8800W"),
            varbind("1.3.6.1.2.1.43.5.1.1.16.1", "Office Printer")
        )
        val pdu = Ber.tlv(0xA2, Ber.integer(5) + Ber.integer(0) + Ber.integer(0) + varbinds)
        val scoped = Ber.sequence(Ber.octetString(rfcEngineId), Ber.octetString(""), pdu)
        val usm = Ber.sequence(
            Ber.octetString(rfcEngineId),
            Ber.integer(2),
            Ber.integer(345),
            Ber.octetString("monitor"),
            Ber.octetString(ByteArray(12)),
            Ber.octetString(ByteArray(0))
        )
        val globalData = Ber.sequence(
            Ber.integer(21),
            Ber.integer(65507),
            Ber.octetString(byteArrayOf(0x05)),
            Ber.integer(3)
        )
        val message = Ber.sequence(Ber.integer(3), globalData, Ber.octetString(usm), scoped)

        val parsed = SnmpV3Client.parseResponse(message)
        assertFalse(parsed.isReport)
        assertEquals(2, parsed.engineBoots)
        assertEquals(345, parsed.engineTime)
        assertEquals("Brother NC-8800W", parsed.values["1.3.6.1.2.1.1.1.0"])
        assertEquals("Office Printer", parsed.values["1.3.6.1.2.1.43.5.1.1.16.1"])
        assertEquals(hex(rfcEngineId), hex(parsed.engineId))
    }

    @Test
    fun aReportPduIsRecognisedAsAReport() {
        val pdu = Ber.tlv(0xA8, Ber.integer(1) + Ber.integer(0) + Ber.integer(0) + Ber.sequence(ByteArray(0)))
        val scoped = Ber.sequence(Ber.octetString(rfcEngineId), Ber.octetString(""), pdu)
        val usm = Ber.sequence(
            Ber.octetString(rfcEngineId),
            Ber.integer(0),
            Ber.integer(0),
            Ber.octetString(""),
            Ber.octetString(ByteArray(0)),
            Ber.octetString(ByteArray(0))
        )
        val globalData = Ber.sequence(Ber.integer(1), Ber.integer(65507), Ber.octetString(byteArrayOf(0x04)), Ber.integer(3))
        val message = Ber.sequence(Ber.integer(3), globalData, Ber.octetString(usm), scoped)
        assertTrue(SnmpV3Client.parseResponse(message).isReport)
    }

    @Test
    fun aV1MessageIsRejectedInsteadOfMisread() {
        val v1 = Ber.sequence(
            Ber.integer(1),
            Ber.octetString("public"),
            Ber.tlv(0xA0, Ber.integer(1) + Ber.integer(0) + Ber.integer(0) + Ber.sequence(ByteArray(0)))
        )
        val parsed = SnmpV3Client.parseResponse(v1)
        assertTrue(parsed.reason.isNotBlank())
        assertTrue(parsed.values.isEmpty())
    }
}
