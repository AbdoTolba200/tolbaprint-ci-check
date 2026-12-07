package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.FingerprintVerdict
import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * §51.29/§51.21: the verdict this row would have been given by the same rule that assesses a
 * host now, built only from what the row already stored. Nothing is invented: a field the row
 * never filled stays empty, so a row with no evidence produces no verdict and its card stays
 * silent instead of showing a guessed one.
 *
 * Two limits are deliberate. The observation time is the row's own [PrinterDevice.lastSeen], and
 * every evidence item keeps it, so a stored verdict can never be mistaken for a fresh one. Note what
 * that timestamp is: [PrinterDevice] defaults lastSeen to construction time, so it is an observation
 * time only for rows that actually observed the host. What keeps an unobserved row silent is that it
 * stored no evidence, not that its clock reads zero; a row explicitly marked lastSeen == 0 is treated
 * as never seen and yields nothing at all. And a protocol flag is not turned into proven protocol evidence: the row records
 * that a protocol was supported, not how it answered, so the derived verdict does not upgrade it.
 */
fun PrinterDevice.storedVerdict(
    /**
     * Doc 12 step 3: the engine call, injectable for the test that reads this request. The default
     * is the real bridge, so every caller gets the engine.
     */
    send: (String) -> String = { DiscoveryFingerprint.signalsFromProbeBridge(it) }
): FingerprintVerdict? {
    if (lastSeen <= 0L) return null
    val ports = lastOpenPorts.split(',')
        .mapNotNull { it.trim().toIntOrNull() }
        .distinct()
        .sorted()
    val serviceType = endpointServiceType.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
    val signals = DiscoveryFingerprint.signalsFromProbe(
        ip = ip,
        observedAtMs = lastSeen,
        openPorts = ports,
        httpAnswered = webTitle.isNotBlank() || webServer.isNotBlank(),
        web80 = webSupported && 80 in ports,
        web443 = webSupported && 443 in ports,
        snmpAnswered = snmpSupported,
        protocol = "",
        protocolConfidence = 0,
        protocolBanner = "",
        httpTitle = webTitle,
        httpServer = webServer,
        httpBody = "",
        snmpSysDescr = "",
        // modelHint is written by the SNMP reply on a scan, but also from other sources (health data, an
        // import, a user edit). Without a source flag on the row, it counts as an SNMP model only when the
        // row also records that SNMP answered. A hint on a row where SNMP never answered is not SNMP evidence.
        snmpModel = if (snmpSupported) modelHint else "",
        snmpPrinterName = "",
        macAddress = "",
        // A brand hint can come from IPP, a device name or the user's own edit. It is not a MAC
        // address read from the host, so it is never given to the MAC OUI layer: that would credit the
        // device with evidence nobody observed. The hint stays on the row itself.
        macVendor = "",
        mdnsServiceType = serviceType,
        mdnsTxtRecords = endpointTxtRecords.lines().filter { it.isNotBlank() },
        reverseDnsName = hostName,
        // Doc 12 step 3: this verdict comes from the row, so it reads none of a live scan's answers.
        fromStored = true,
        send = send
    )
    return DiscoveryFingerprint.evaluate(signals).takeIf { it.evidence.isNotEmpty() }
}

/**
 * §51.29: the row with a verdict when it has none of its own, and unchanged when it already has
 * one - a stored verdict is the record of what was actually observed, and re-deriving it from the
 * row's summary fields would be a weaker second opinion. A row that stored no evidence is returned
 * exactly as it was.
 */
fun PrinterDevice.withStoredVerdictIfMissing(): PrinterDevice {
    if (DiscoveryFingerprint.bandOf(diagnosticsJson) != null) return this
    val verdict = storedVerdict() ?: return this
    return copy(diagnosticsJson = DiscoveryFingerprint.evidenceJson(verdict))
}
