package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §51 rules, exercised on the pure evaluation layer (no sockets, no Android):
 * confidence bands (§51.14-§51.16), the "never one signal" rule (§51.2), evidence
 * retention (§51.3), contradiction handling (§51.17) and the two worked examples the
 * spec spells out (§51.27 port-prior + printer MAC, §51.28 non-printer).
 */
class DiscoveryFingerprintTest {

    private val at = 1_764_000_000_000L

    @Test
    fun ippAloneIsACandidateAndNeverConfirmed() {
        // §51.2: one layer (protocol) can never reach the confirmed band, even when the
        // device answered real IPP printer attributes.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.20",
                observedAtMs = at,
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true
            )
        )
        assertEquals(DiscoveryFingerprint.MAX_SCORE_WITHOUT_CROSS_LAYER, verdict.confidence)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, verdict.band)
        assertFalse(verdict.isConfirmedPrinter)
        assertTrue(verdict.needsActiveVerification)
    }

    @Test
    fun ippPlusSnmpIdentityIsConfirmed() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.21",
                observedAtMs = at,
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                snmpSysDescr = "HP LaserJet M404dn",
                snmpPrinterName = "HP LaserJet M404dn"
            )
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER, verdict.band)
        assertTrue(verdict.isConfirmedPrinter)
        assertEquals(100, verdict.confidence)
        assertTrue(verdict.mayBeOfferedForPrinting)
    }

    @Test
    fun portPriorWithPrinterVendorMacIsCandidateNotConfirmed() {
        // §51.27 exactly: answers on 9100 only, MAC belongs to a printer vendor.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.30",
                observedAtMs = at,
                macAddress = "3C:52:82:11:22:33",
                macVendor = "HP",
                openPorts = listOf(9100),
                respondingPorts = emptyList()
            )
        )
        assertEquals(DeviceBand.PRINTER_CANDIDATE, verdict.band)
        assertFalse(verdict.isConfirmedPrinter)
        assertTrue(verdict.confidence in DiscoveryFingerprint.CANDIDATE_THRESHOLD..DiscoveryFingerprint.MAX_SCORE_WITHOUT_CROSS_LAYER)
    }

    @Test
    fun openPortWithoutAnyResponseIsAnUnknownDevice() {
        // §51.5: an open TCP port is not proof that a protocol works.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(ip = "192.168.1.31", observedAtMs = at, openPorts = listOf(9100))
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertFalse(verdict.mayBeOfferedForPrinting)
    }

    @Test
    fun unknownDeviceStillHasAVerdictAndNoTypeClaim() {
        // §51.29: a completely silent device is still listed, with no claim about its type.
        val verdict = DiscoveryFingerprint.evaluate(FingerprintSignals(ip = "192.168.1.32", observedAtMs = at))
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertEquals(0, verdict.confidence)
        assertTrue(verdict.evidence.isEmpty())
        assertEquals("جهاز غير معروف", DiscoveryFingerprint.bandLabel(verdict))
        assertTrue(verdict.needsActiveVerification)
    }

    @Test
    fun nasIsNeverPresentedAsAPrinter() {
        // §51.28: a file server is not a printer in any state.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.40",
                observedAtMs = at,
                openPorts = listOf(80, 443, 9100),
                respondingPorts = listOf(80, 443),
                httpTitle = "DiskStation Manager",
                snmpSysDescr = "Synology NAS file server",
                macVendor = "Synology"
            )
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertTrue(verdict.looksLikeNonPrinter)
        assertFalse(verdict.mayBeOfferedForPrinting)
        assertFalse(verdict.evidence.isEmpty())
    }

    @Test
    fun contradictingSignalsAreReportedNotSilentlyResolved() {
        // §51.17: printer-vendor MAC against a router's own identity.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.1",
                observedAtMs = at,
                macVendor = "HP",
                macAddress = "3C:52:82:AA:BB:CC",
                openPorts = listOf(80),
                respondingPorts = listOf(80),
                httpTitle = "Router Admin Console"
            )
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertTrue(verdict.contradictions.isNotEmpty())
        assertTrue(verdict.looksLikeNonPrinter)
        assertTrue(verdict.confidence < 30)
    }

    @Test
    fun mdnsPrintingServicePlusOpenPortAndWebTitleIsACandidate() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.50",
                observedAtMs = at,
                openPorts = listOf(631, 80),
                respondingPorts = listOf(631, 80),
                httpTitle = "HP LaserJet Pro MFP M428",
                mdnsServiceTypes = listOf("_ipp._tcp.", "_pdl-datastream._tcp."),
                mdnsTxtModel = "HP LaserJet Pro MFP M428"
            )
        )
        assertEquals(DeviceBand.PRINTER_CANDIDATE, verdict.band)
        assertTrue(verdict.confidence >= DiscoveryFingerprint.CANDIDATE_THRESHOLD)
    }

    @Test
    fun ssdpPrinterDeviceTypePlusMacAndPortIsConfirmed() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.51",
                observedAtMs = at,
                macVendor = "Brother",
                macAddress = "00:80:77:11:22:33",
                openPorts = listOf(9100),
                ssdpDeviceType = "urn:schemas-upnp-org:device:Printer:1",
                ssdpManufacturer = "Brother",
                ssdpModelName = "Brother HL-L2350DW"
            )
        )
        // Three independent layers (protocol prior, MAC OUI, SSDP) clear §51.14.
        assertEquals(DeviceBand.CONFIRMED_PRINTER, verdict.band)
        assertTrue(verdict.evidence.any { it.layer == FingerprintLayer.SSDP })
    }

    @Test
    fun oneLayerCanNeverReachTheConfirmedBand() {
        // Protocol-only pile-up: IPP + LPD + open ports, no second layer.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.60",
                observedAtMs = at,
                openPorts = listOf(631, 515),
                respondingPorts = listOf(631, 515),
                ippAttributesAnswered = true,
                lpdAcked = true
            )
        )
        assertEquals(DiscoveryFingerprint.MAX_SCORE_WITHOUT_CROSS_LAYER, verdict.confidence)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, verdict.band)
    }

    @Test
    fun everyEvidenceItemKeepsItsSourceAndTime() {
        // §51.3: source + observation time travel with each piece of evidence.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.70",
                observedAtMs = at,
                macVendor = "Canon",
                macAddress = "00:1E:8F:01:02:03",
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                snmpSysDescr = "Canon iR-ADV C5535"
            )
        )
        assertTrue(verdict.evidence.isNotEmpty())
        verdict.evidence.forEach { item ->
            assertTrue(item.source.isNotBlank())
            assertTrue(item.claim.isNotBlank())
            assertEquals(at, item.observedAtMs)
            assertTrue(item.weight > 0)
        }
    }

    @Test
    fun cardLabelsUseTheSpecWording() {
        val confirmed = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.80",
                observedAtMs = at,
                macVendor = "Epson",
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                snmpPrinterName = "EPSON WF-3820",
                httpTitle = "EPSON Web Config"
            )
        )
        assertEquals("طابعة مؤكدة", DiscoveryFingerprint.bandLabel(confirmed))
        assertTrue(DiscoveryFingerprint.summaryLine(confirmed).contains("ثقة 100%"))
    }

    @Test
    fun evidenceJsonCarriesBandConfidenceAndContradictions() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.90",
                observedAtMs = at,
                openPorts = listOf(9100),
                macVendor = "Brother",
                httpTitle = "IP Camera 4K"
            )
        )
        val json = DiscoveryFingerprint.evidenceJson(verdict)
        assertTrue(json.contains("\"band\":\"UNKNOWN_DEVICE\""))
        assertTrue(json.contains("\"confidence\":"))
        assertTrue(json.contains("\"evidence\":["))
        assertTrue(json.contains("\"contradictions\":["))
        assertTrue(json.contains("camera"))
    }

    @Test
    fun callerSuppliedNonPrinterTokenIsHonoured() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.91",
                observedAtMs = at,
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                nonPrinterTokens = listOf("smart tv")
            )
        )
        assertTrue(verdict.contradictions.any { it.contains("smart tv") })
        assertFalse(verdict.mayBeOfferedForPrinting)
    }

    @Test
    fun aStoredProfileGivesBackTheEvidenceBehindItsClassification() {
        // 51.22: the stored profile text is the only thing the "why did it show up" button has.
        // It must read back into the same evidence, source and time that evaluate produced.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.21",
                observedAtMs = at,
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                snmpSysDescr = "HP LaserJet M404dn \"office\"",
                snmpPrinterName = "HP LaserJet M404dn"
            )
        )
        val stored = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.evidenceJson(verdict))
        assertTrue("a stored verdict must be read back", stored != null)
        assertEquals(verdict.band, stored!!.band)
        assertEquals(verdict.confidence, stored.confidence)
        assertEquals(verdict.evidence, stored.evidence)
        assertEquals(verdict.contradictions, stored.contradictions)
        val explanation = DiscoveryFingerprint.explainClassification(stored, java.util.TimeZone.getTimeZone("UTC"))
        assertEquals(verdict.evidence.size, explanation.evidence.size)
        assertTrue(explanation.evidence.all { it.source.isNotBlank() && it.readAtText.isNotBlank() })
        assertTrue(explanation.evidence.any { it.claim.contains("\"office\"") })
    }

    @Test
    fun aStoredContradictionAndANonPrinterLabelSurviveTheRoundTrip() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.40",
                observedAtMs = at,
                openPorts = listOf(80, 443, 9100),
                respondingPorts = listOf(80, 443),
                httpTitle = "DiskStation Manager",
                snmpSysDescr = "Synology NAS file server",
                macVendor = "Synology"
            )
        )
        val stored = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.evidenceJson(verdict))!!
        assertEquals(verdict.looksLikeNonPrinter, stored.looksLikeNonPrinter)
        assertEquals(verdict.contradictions, stored.contradictions)
        assertFalse(stored.mayBeOfferedForPrinting)
    }

    @Test
    fun aProfileWithNoStoredVerdictHasNothingToExplain() {
        assertEquals(null, DiscoveryFingerprint.storedVerdict(""))
        assertEquals(null, DiscoveryFingerprint.storedVerdict("{\"note\":\"no band here\"}"))
    }
}
/**
 * The probe-to-signal mapping (§51.5/§51.6) and the profile round-trip (§51.3) that the
 * LAN scan depends on. Kept next to the rules they feed so they run on the JVM.
 */
class DiscoveryFingerprintSignalsTest {

    private val at = 1_764_000_000_000L

    private fun probeSignals(
        protocol: String = "",
        confidence: Int = 0,
        banner: String = "",
        httpAnswered: Boolean = false,
        web80: Boolean = true,
        snmpAnswered: Boolean = false,
        body: String = "",
        txt: List<String> = emptyList()
    ) = DiscoveryFingerprint.signalsFromProbe(
        ip = "192.168.1.10",
        observedAtMs = at,
        openPorts = listOf(631, 9100, 80),
        httpAnswered = httpAnswered,
        web80 = web80,
        web443 = false,
        snmpAnswered = snmpAnswered,
        protocol = protocol,
        protocolConfidence = confidence,
        protocolBanner = banner,
        httpTitle = "",
        httpServer = "",
        httpBody = body,
        snmpSysDescr = "",
        snmpModel = "",
        snmpPrinterName = "",
        macAddress = "",
        macVendor = "",
        mdnsServiceType = "",
        mdnsTxtRecords = txt,
        reverseDnsName = ""
    )

    @Test
    fun ippAnswerBecomesProtocolEvidence() {
        val signals = probeSignals(protocol = "ipp", confidence = 92)
        assertTrue(signals.ippAttributesAnswered)
        assertFalse(signals.lpdAcked)
        assertFalse(signals.rawGreetingHasPjl)
    }

    @Test
    fun weakProtocolAnswerIsNotAdopted() {
        // §51.5: below the evidence bar the protocol stays unproven.
        val signals = probeSignals(protocol = "ipp", confidence = 41)
        assertFalse(signals.ippAttributesAnswered)
    }

    @Test
    fun pjlBannerOnTheRawChannelIsBannerEvidence() {
        val signals = probeSignals(
            protocol = "raw-jetdirect-candidate",
            confidence = 85,
            banner = "@PJL INFO ID\r\nHP LaserJet"
        )
        assertTrue(signals.rawGreetingHasPjl)
    }

    @Test
    fun httpAnswerMarksThePortThatAnswered() {
        val signals = probeSignals(httpAnswered = true, web80 = true, snmpAnswered = true)
        assertTrue(signals.respondingPorts.contains(80))
        assertTrue(signals.respondingPorts.contains(161))
        assertFalse(signals.respondingPorts.contains(9100))
    }

    @Test
    fun printerWordingInTheBodyIsDetected() {
        assertTrue(probeSignals(body = "Welcome to the LaserJet web console").httpBodyHasPrinterKeywords)
        assertFalse(probeSignals(body = "Welcome to your new router").httpBodyHasPrinterKeywords)
    }

    @Test
    fun mdnsTxtCarriesTheModel() {
        val signals = probeSignals(txt = listOf("rp=/ipp/print", "ty=HP LaserJet M404dn"))
        assertEquals("HP LaserJet M404dn", signals.mdnsTxtModel)
    }

    @Test
    fun storedBandRoundTripsThroughTheProfileJson() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(ip = "192.168.1.11", observedAtMs = at, openPorts = listOf(9100))
        )
        val json = DiscoveryFingerprint.evidenceJson(verdict)
        assertEquals(verdict.band, DiscoveryFingerprint.bandOf(json))
    }

    @Test
    fun profileWithoutAFingerprintHasNoBand() {
        assertEquals(null, DiscoveryFingerprint.bandOf("{}"))
        assertEquals(null, DiscoveryFingerprint.bandOf(""))
    }

    @Test
    fun anAnnouncedPrintServiceIsListedButNeverAsAProvenProtocol() {
        // §51.29/§51.21: an mDNS announcement is a sign of life - a host answered the network -
        // so the host is listed; it is not proof that a protocol works, so the listing makes no
        // printer claim, and the row carries a real band instead of none.
        val signals = DiscoveryFingerprint.signalsFromAnnouncement(
            ip = "192.168.1.60",
            observedAtMs = 1_764_000_000_000L,
            serviceType = "_ipp._tcp.",
            txtRecords = listOf("ty=OfficeJet"),
            advertisedPort = 631,
            advertisedPortOpen = false
        )
        val verdict = DiscoveryFingerprint.evaluate(signals)
        assertFalse(verdict.isConfirmedPrinter)
        assertTrue(verdict.confidence < DiscoveryFingerprint.CONFIRMED_THRESHOLD)
        assertTrue(DiscoveryFingerprint.listingFor(verdict, hasSignOfLife = true) != DeviceListing.HIDDEN)
        // §51.21: the card reads the band out of this JSON. A missing band used to be read as a
        // proven service, so the round trip has to hold for an announced-only candidate.
        assertEquals(verdict.band, DiscoveryFingerprint.bandOf(DiscoveryFingerprint.evidenceJson(verdict)))
    }

    @Test
    fun anAnnouncedServiceThatAnsweredItsPortIsStillNotConfirmed() {
        // §51.29/§51.2: a port that accepted a connection is one layer, so it stays below the
        // confirmed band even when the announced service type matches the open port.
        val signals = DiscoveryFingerprint.signalsFromAnnouncement(
            ip = "192.168.1.61",
            observedAtMs = 1_764_000_000_000L,
            serviceType = "_pdl-datastream._tcp.",
            txtRecords = emptyList(),
            advertisedPort = 9100,
            advertisedPortOpen = true
        )
        val verdict = DiscoveryFingerprint.evaluate(signals)
        assertFalse(verdict.isConfirmedPrinter)
        assertTrue(DiscoveryFingerprint.listingFor(verdict, hasSignOfLife = true) != DeviceListing.HIDDEN)
    }

    @Test
    fun aRowWithoutABandHasNoLabel() {
        // §51.21: no stored verdict and no correction means no band, so the card has nothing
        // to show. The label is never guessed from a score.
        assertEquals(null, DiscoveryFingerprint.bandForRow("", 0L, "{}"))
    }

    @Test
    fun aStoredVerdictGivesTheCoreLabel() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.70",
                observedAtMs = 1_764_000_000_000L,
                mdnsServiceTypes = listOf("_ipp._tcp.")
            )
        )
        val band = DiscoveryFingerprint.bandForRow("", 0L, DiscoveryFingerprint.evidenceJson(verdict))
        assertEquals(verdict.band, band)
        assertEquals(verdict.band.arabicLabel, band?.arabicLabel)
    }

    @Test
    fun aUserCorrectionOutranksTheMachineBand() {
        // §51.24: the band the user chose is the one the row is shown with.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.71",
                observedAtMs = 1_764_000_000_000L,
                mdnsServiceTypes = listOf("_ipp._tcp.")
            )
        )
        val band = DiscoveryFingerprint.bandForRow(
            DeviceBand.CONFIRMED_PRINTER.arabicLabel,
            1_764_000_000_000L,
            DiscoveryFingerprint.evidenceJson(verdict)
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER, band)
    }

    @Test
    fun theCertificateSubjectIsItsOwnEvidence() {
        // 51.8: CN/O from the certificate the device presented is a signal like any other.
        // TlsIdentityReaderTest covers the subject parser; this pins the evidence line it
        // produces, which nothing exercised before.
        val signals = DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.72",
            observedAtMs = at,
            openPorts = listOf(443),
            httpAnswered = true,
            web80 = false,
            web443 = true,
            snmpAnswered = false,
            protocol = "",
            protocolConfidence = 0,
            protocolBanner = "",
            httpTitle = "",
            httpServer = "",
            httpBody = "",
            snmpSysDescr = "",
            snmpModel = "",
            snmpPrinterName = "",
            macAddress = "",
            macVendor = "",
            mdnsServiceType = "",
            mdnsTxtRecords = emptyList(),
            reverseDnsName = "",
            tlsCommonName = "HP LaserJet M404dn",
            tlsOrganization = "Hewlett-Packard"
        )
        val verdict = DiscoveryFingerprint.evaluate(signals)
        val tls = verdict.evidence.filter { it.layer == FingerprintLayer.TLS }
        assertEquals("the certificate subject must be one evidence line", 1, tls.size)
        assertEquals(15, tls.first().weight)
        assertTrue(tls.first().source.isNotBlank())
        assertEquals(at, tls.first().observedAtMs)
    }

    @Test
    fun aDeviceThatOnlySpeaksAVendorProtocolStaysUnknown() {
        // 51.1: the device the user can see on the desk that no standard protocol answers.
        // A vendor protocol on a non-standard port is a sign of life and nothing else: it is
        // listed, it carries no type claim, and it is never offered for printing.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.73",
                observedAtMs = at,
                openPorts = listOf(3000),
                respondingPorts = listOf(3000)
            )
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertEquals(0, verdict.confidence)
        assertTrue("no layer answered, so there is no evidence to claim", verdict.evidence.isEmpty())
        assertFalse(verdict.mayBeOfferedForPrinting)
        assertEquals(DeviceAction.IGNORE, verdict.primaryAction)
        assertEquals(DeviceListing.LISTED_UNKNOWN, DiscoveryFingerprint.listingFor(verdict, true))
    }

    private fun verified(stored: String, protocol: String, port: Int, proven: Boolean = true, atMs: Long = at + 5_000) =
        DiscoveryFingerprint.applyVerification(
            stored,
            DiscoveryFingerprint.VerificationAnswer(port = port, answered = proven, proven = proven, protocol = protocol),
            atMs
        )

    @Test
    fun aProvenVerificationCanPromoteACandidateAndTheBandComesFromTheEvidence() {
        // 51.15: MAC of a printer vendor alone is unknown; a proven IPP answer is a second layer.
        val stored = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(ip = "192.168.1.50", observedAtMs = at, macVendor = "HP", macAddress = "3C:52:82:11:22:33")
            )
        )
        val after = DiscoveryFingerprint.storedVerdict(verified(stored, "IPP", 631))!!
        assertEquals(85, after.confidence)
        assertEquals(DeviceBand.CONFIRMED_PRINTER, after.band)
        val added = after.evidence.single { it.source.startsWith("Active verification") }
        assertEquals(at + 5_000, added.observedAtMs)
        assertTrue(added.source.contains("631"))
        val mac = after.evidence.single { it.layer == FingerprintLayer.MAC_OUI }
        assertEquals("the MAC line keeps the time it was first read", at, mac.observedAtMs)
    }

    @Test
    fun aVerificationThatProvedNothingLeavesTheStoredEvidenceUntouched() {
        val stored = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(ip = "192.168.1.51", observedAtMs = at, macVendor = "HP", openPorts = listOf(9100))
            )
        )
        assertEquals(stored, verified(stored, "", 9100, proven = false))
    }

    @Test
    fun aRawAnswerReplacesThePortPriorInsteadOfCountingThePortTwice() {
        // 51.27: HP MAC + 9100 is a candidate. A proven raw answer must not push it to confirmed
        // by adding to the "connection only" line for the same port.
        val stored = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(
                    ip = "192.168.1.52", observedAtMs = at, macVendor = "HP",
                    macAddress = "3C:52:82:11:22:33", openPorts = listOf(9100)
                )
            )
        )
        val after = DiscoveryFingerprint.storedVerdict(verified(stored, "RAW", 9100))!!
        assertFalse(after.evidence.any { it.claim.startsWith("Print-range ports accept a connection only") })
        assertEquals(60, after.confidence)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, after.band)
    }

    @Test
    fun aContradictionStaysListedAndStillCostsScoreAfterAProvenAnswer() {
        val before = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.1", observedAtMs = at, macVendor = "HP", macAddress = "3C:52:82:AA:BB:CC",
                openPorts = listOf(80), respondingPorts = listOf(80), httpTitle = "Router Admin Console"
            )
        )
        assertTrue(before.contradictions.isNotEmpty())
        val after = DiscoveryFingerprint.storedVerdict(verified(DiscoveryFingerprint.evidenceJson(before), "IPP", 631))!!
        assertEquals(before.contradictions, after.contradictions)
        assertFalse("a contradicted device is not promoted to confirmed", after.band == DeviceBand.CONFIRMED_PRINTER)
        assertFalse(after.looksLikeNonPrinter)
    }

    @Test
    fun recordedProbesSurviveAVerification() {
        val base = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(FingerprintSignals(ip = "192.168.1.53", observedAtMs = at, macVendor = "HP"))
        )
        val stored = base.dropLast(1) +
            ",\"probes\":[{\"kind\":\"HTTP_READ\",\"attempt\":1,\"result\":\"ok\",\"durationMs\":12}]}"
        val out = verified(stored, "IPP", 631)
        assertTrue(out.contains("\"probes\":[{\"kind\":\"HTTP_READ\""))
        assertTrue(out.endsWith("}"))
        assertTrue(DiscoveryFingerprint.storedVerdict(out) != null)
    }

    private fun macOnly(vendor: String = "HP", at0: Long = at) = DiscoveryFingerprint.evidenceJson(
        DiscoveryFingerprint.evaluate(
            FingerprintSignals(ip = "192.168.1.60", observedAtMs = at0, macVendor = vendor, macAddress = "3C:52:82:11:22:33")
        )
    )

    private fun verifiedOnce(json: String, protocol: String = "IPP", port: Int = 631) =
        DiscoveryFingerprint.applyVerification(
            json,
            DiscoveryFingerprint.VerificationAnswer(port = port, answered = true, proven = true, protocol = protocol),
            at + 5_000
        )

    @Test
    fun aVerifiedDeviceStaysVerifiedAfterTheNextScan() {
        val stored = verifiedOnce(macOnly())
        assertEquals(DeviceBand.CONFIRMED_PRINTER, DiscoveryFingerprint.storedVerdict(stored)!!.band)
        val fresh = macOnly(at0 = at + 60_000)
        // Before the fix this was the whole behaviour: the fresh text wins and the proof is gone.
        assertEquals(
            DeviceBand.UNKNOWN_DEVICE,
            DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.carryForwardJson(stored, fresh))!!.band
        )
        val merged = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.mergeScanKeepingVerification(stored, fresh))!!
        assertEquals(DeviceBand.CONFIRMED_PRINTER, merged.band)
        assertEquals(85, merged.confidence)
        val line = merged.evidence.single { it.source.startsWith("Active verification") }
        assertEquals("the verification keeps the time it was made", at + 5_000, line.observedAtMs)
    }

    @Test
    fun withoutAVerificationTheMergeIsTheOldCarryForward() {
        val previous = macOnly()
        val fresh = macOnly(at0 = at + 60_000)
        assertEquals(
            DiscoveryFingerprint.carryForwardJson(previous, fresh),
            DiscoveryFingerprint.mergeScanKeepingVerification(previous, fresh)
        )
        assertEquals(fresh, DiscoveryFingerprint.mergeScanKeepingVerification("", fresh))
        assertEquals(previous, DiscoveryFingerprint.mergeScanKeepingVerification(previous, ""))
    }

    @Test
    fun aFreshScanThatProvedTheProtocolItselfIsNotCountedTwice() {
        val stored = verifiedOnce(macOnly())
        val fresh = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(
                    ip = "192.168.1.60", observedAtMs = at + 60_000, macVendor = "HP", macAddress = "3C:52:82:11:22:33",
                    openPorts = listOf(631), respondingPorts = listOf(631), ippAttributesAnswered = true
                )
            )
        )
        val merged = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.mergeScanKeepingVerification(stored, fresh))!!
        assertFalse(merged.evidence.any { it.source.startsWith("Active verification") })
        assertEquals(DiscoveryFingerprint.storedVerdict(fresh)!!.confidence, merged.confidence)
    }

    @Test
    fun aFreshPortPriorDoesNotStackOnAKeptVerification() {
        // 51.27: HP MAC + 9100 only. Verified as RAW earlier: 30 (MAC) + 30 (answer) = 60.
        // Keeping the fresh "connection only" line too would make 85 and confirm it.
        val first = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(ip = "192.168.1.61", observedAtMs = at, macVendor = "HP", openPorts = listOf(9100))
            )
        )
        val stored = verifiedOnce(first, protocol = "RAW", port = 9100)
        val fresh = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(ip = "192.168.1.61", observedAtMs = at + 60_000, macVendor = "HP", openPorts = listOf(9100))
            )
        )
        val merged = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.mergeScanKeepingVerification(stored, fresh))!!
        assertEquals(60, merged.confidence)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, merged.band)
        assertFalse(merged.evidence.any { it.claim.startsWith("Print-range ports accept a connection only") })
    }

    @Test
    fun aContradictionInTheFreshScanStillCountsAgainstAKeptVerification() {
        val stored = verifiedOnce(macOnly())
        val fresh = DiscoveryFingerprint.evidenceJson(
            DiscoveryFingerprint.evaluate(
                FingerprintSignals(
                    ip = "192.168.1.60", observedAtMs = at + 60_000, macVendor = "HP", macAddress = "3C:52:82:11:22:33",
                    openPorts = listOf(80), respondingPorts = listOf(80), httpTitle = "Router Admin Console"
                )
            )
        )
        val merged = DiscoveryFingerprint.storedVerdict(DiscoveryFingerprint.mergeScanKeepingVerification(stored, fresh))!!
        assertTrue(merged.contradictions.isNotEmpty())
        assertEquals(DiscoveryFingerprint.storedVerdict(fresh)!!.contradictions, merged.contradictions)
        assertFalse(merged.band == DeviceBand.CONFIRMED_PRINTER)
    }

    @Test
    fun recordedProbesOfTheFreshScanSurviveTheMerge() {
        val stored = verifiedOnce(macOnly())
        val fresh = macOnly(at0 = at + 60_000).dropLast(1) +
            ",\"probes\":[{\"kind\":\"HTTP_READ\",\"attempt\":1,\"result\":\"ok\",\"durationMs\":9}]}"
        val out = DiscoveryFingerprint.mergeScanKeepingVerification(stored, fresh)
        assertTrue(out.contains("\"probes\":[{\"kind\":\"HTTP_READ\""))
        assertTrue(out.endsWith("}"))
    }
}
