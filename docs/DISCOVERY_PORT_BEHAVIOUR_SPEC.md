# Discovery port: numbered behaviour spec

Every line is either a rule an implementer follows or a case a test asserts. Sources: parts 1 to 4 of this series, read at mirror `c09367b`. Where a rule changes current Kotlin behaviour, it is marked **CHANGE** and the old behaviour is stated so the test can assert the new one against it.

Scoring comes first because it is the part a port gets wrong silently.

---

## A. Scoring

- **A1.** A verdict has exactly three bands: CONFIRMED_PRINTER, PRINTER_CANDIDATE, UNKNOWN_DEVICE. There is no boolean "is printer" anywhere in the verdict.
  *Test:* a signals set with a printer MAC and an open 9100 yields a verdict whose band is one of the three, and the verdict type exposes no boolean.
- **A2.** A score of 85 or more bands CONFIRMED_PRINTER; 50 or more bands PRINTER_CANDIDATE; anything lower bands UNKNOWN_DEVICE.
  *Test:* three signal sets constructed to score exactly 84, 85, 49 and 50 produce candidate, confirmed, unknown, candidate.
- **A3.** The score is the sum of evidence weights, minus 40 for each contradiction, clamped to 0..100.
  *Test:* one evidence item of weight 90 with one contradiction scores 50; with two contradictions scores 10; with three scores 0, not -30.
- **A4.** A verdict built from a single layer can never exceed 84.
  *Test:* a single MAC_OUI item of weight 100 scores 84 and bands PRINTER_CANDIDATE.
- **A5.** A verdict resting on a port prior with no strong printer evidence can never exceed 84.
  *Test:* a PROTOCOL port-prior item of weight 100 with no MAC, banner or identity evidence scores 84.
- **A6.** Both caps apply after the contradiction penalty, so a capped verdict cannot be lifted back over 85 by a penalty.
  *Test:* a single-layer verdict with weight 200 and no contradictions scores 84.
- **A7.** Each evidence item carries layer, spec row, source, claim, weight and observation time. None may be blank, and the weight is the source's, not the total.
  *Test:* every item in a mixed verdict has all six fields, and the spec row equals its layer's row.
- **A8.** Layers are MAC_OUI 51.4, PROTOCOL 51.5, BANNER 51.6, HTTP 51.7, TLS 51.8, SNMP 51.9, MDNS 51.10, SSDP 51.11, NAMING 51.12, FAVICON 51.7, USER_CORRECTION 51.24.
  *Test:* the layer enum has exactly these eleven values with these rows.
- **A9.** `looksLikeNonPrinter` is true only when there is at least one contradiction and no strong printer evidence, and a non-printer can never band as confirmed or candidate whatever its score.
  *Test:* weight 200 with a "router" contradiction and no strong evidence bands UNKNOWN_DEVICE and reports looksLikeNonPrinter.
- **A10.** The 60-point protocol confidence threshold is one constant, used both where the winning protocol is chosen and where the three protocol signals are derived.
  *Test:* a report at confidence 59 produces no ipp/lpd/raw signal and is not chosen as the winning protocol; at 60 both happen.
- **A11.** A verdict serialises to JSON carrying confidence, band name, Arabic label, the full evidence array and the contradictions.
  *Test:* round-trip a verdict and read back the same confidence, band and item count.
- **A12.** The band can be read back from the stored diagnostics without re-probing, and a diagnostics document with no verdict yields no band rather than a default.
  *Test:* bandOf on a stored verdict returns the same band; bandOf on `{}` and on malformed JSON returns null.
- **A13.** A user correction outranks the machine band for display, and is itself recorded as evidence at layer USER_CORRECTION.
  *Test:* a device with a stored correction and a conflicting machine band displays the correction's band.
- **A14.** With an empty favicon catalog the FAVICON layer contributes no evidence, and no rule may assume it does.
  *Test:* a favicon lookup against the empty table returns null, and a verdict built without favicon evidence is still reachable at every band.

## B. Listing

- **B1.** A host with no sign of life and no evidence at all is HIDDEN.
  *Test:* ping false, no open ports, no service hint, no evidence, yields HIDDEN and no device.
- **B2.** A host with any sign of life is listed, in the state its evidence supports.
  *Test:* an open 443 with no printer evidence is listed as unknown, not hidden.
- **B3.** A host identified as something else is listed as unknown, never as a printer and never hidden.
  *Test:* a router-shaped device is listed, its label reads not-a-printer, and its band is UNKNOWN_DEVICE.
- **B4.** The early exit happens before any HTTP or SNMP traffic.
  *Test:* with a probe harness that records calls, a host that fails the early exit condition makes zero HTTP and zero SNMP calls.
- **B5.** The listing decision takes observed signs of life only: ping, an open port, or a service hint. It never takes a port prior alone.
  *Test:* a host with a port prior and no open port, no ping and no hint is hidden.
- **B6.** A hidden host produces no device record at all, not a record marked hidden.
  *Test:* the result list has no entry for the hidden host.

## C. Absence and silence

- **C1.** A printer that reported nothing about an attribute is not treated as refusing it.
  *Test:* an empty reported set for sides sends the keyword as before and records SILENCE.
- **C2.** A printer that reported a list and does not list the keyword has refused it: the attribute is omitted, not sent anyway.
  *Test:* reported sides `["one-sided"]` with a requested long-edge sends no sides attribute and records NOT_IN_REPORT.
- **C3.** An attribute no source stores a list for is NOT_CHECKABLE and is sent unchanged.
  *Test:* orientation is always NOT_CHECKABLE and still present in the plan.
- **C4.** Nothing chosen is NOT_CHOSEN, sends nothing, and is not an error.
  *Test:* AUTO duplex records NOT_CHOSEN and sends an empty sides.
- **C5.** A refusal at the screen and a refusal at the engine carry the same reason text in their own languages, and the screen refuses first.
  *Test:* the validator's reason equals the shared constant, and the engine refuses the same value.
- **C6.** A policy refusal and an empty answer are different states.
  *Test:* a cleartext URL outside the LAN reports REFUSED_BY_POLICY, while a permitted URL that times out reports NO_ANSWER.
- **C7.** A native engine that is not loaded is its own state, never "nothing found".
  *Test:* with the runtime unloaded, the probe result reports ENGINE_UNAVAILABLE and produces no device.
- **C8.** An empty SNMP answer with SNMP enabled is not evidence that the device lacks SNMP.
  *Test:* SNMP enabled, no answer, yields an SNMP state of UNKNOWN, and the device does not claim SNMP unsupported.
- **C9.** A model family nobody reported stays unknown rather than being inferred from a brand.
  *Test:* a device with a brand and no model reports model unknown and a separate inferred field.

## D. Sequence and ordering

- **D1.** The port scan runs before every step that is conditional on a port.
  *Test:* no web, SNMP, protocol, PJL or TLS call is made before the scan returns.
- **D2.** The early exit runs before any HTTP or SNMP traffic.
  *Test:* as B4.
- **D3.** The protocol probe result is computed before the proven protocols, endpoint confirmation, endpoint classification and reachability, and all four read it.
  *Test:* a probe that returns no evidence yields no proven protocols, unconfirmed endpoint and Unknown reachability, with no port-based confirmation.
- **D4.** The port answer book is built after every answer it records and issues no request of its own.
  *Test:* building the book makes zero network calls.
- **D5.** Device kind and service summary are computed last, from the assembled device.
  *Test:* they are absent from the record until the device is complete, and their inputs are the device's own fields.
- **D6.** SSDP is asked once per scan, not once per host, and its results are fanned out. **CHANGE**: today it is once per host, up to 254 M-SEARCHes.
  *Test:* a scan of 254 hosts performs exactly one SSDP discovery and each host reads only its own answer.
- **D7.** ARP is read at most once per five seconds across a scan.
  *Test:* 254 probes within five seconds read the ARP table once.
- **D8.** The ping stage never documents or implies an ICMP result; it is a TCP sweep over the candidate ports.
  *Test:* a host that answers ICMP only, with every candidate port closed, reports ping false.
- **D9.** Best-effort stages never abort the chain: ping, web, SNMP, reverse DNS, ARP, SSDP, the description read, PJL, TLS, favicon and the manual model lookup each fail to a neutral value and the chain continues.
  *Test:* each stage in turn made to fail yields a device with the remaining evidence intact.
- **D10.** A throw in any single stage loses that stage only. **CHANGE**: today one throw loses the whole host.
  *Test:* a stage that throws produces a device with that stage's field absent and every other stage's evidence present.

## E. Budget

- **E1.** Every wire call is bounded by the same clamp: 300 ms minimum, 2500 ms maximum.
  *Test:* a caller passing 50 and a caller passing 9000 both result in 300 and 2500 at every stage, including web, SNMP, PJL, TLS and the protocol probe. **CHANGE**: web is fixed at 1500/1500 today and SNMP bypasses the ceiling.
- **E2.** One attempt per stage per port; no stage retries.
  *Test:* a silent port produces exactly one connection attempt for each stage.
- **E3.** The whole-host budget is bounded by the sum of its stages, and the probe reports the budget it used.
  *Test:* the reported budget equals the sum of stage bounds, and no run exceeds it.
- **E4.** The capability label distinguishes a proven protocol from a port prior: `RAW` versus `RAW (port only)`.
  *Test:* a device with 9100 open and no probe answer labels RAW (port only).
- **E5.** The per-stage duration and outcome are recorded for every stage that touches the wire, and for every refusal.
  *Test:* a run with one refused web read and one silent SNMP produces a record for each, with a duration.
- **E6.** The runtime-unavailable case produces one record, not a silent zero.
  *Test:* with the engine unloaded the probe record list has one entry naming the engine.

## F. Port answers

- **F1.** Every port answer is one of three states: CLOSED, ACCEPTED_ONLY, MEANINGFUL_DATA.
  *Test:* the three cases produce the three states.
- **F2.** A blank detail is ACCEPTED_ONLY, never MEANINGFUL_DATA.
  *Test:* an open port answering whitespace records ACCEPTED_ONLY.
- **F3.** Openness comes from the port scan only. **CHANGE**: today every port in the book is recorded as open.
  *Test:* a port answered but not in the scan's open list records ANSWERED_NOT_OPEN, and a port the scan saw closed is never labelled open.
- **F4.** An answer on a port that is not in the TCP open list still belongs in the book, because 427 answers over UDP.
  *Test:* an SLP answer on 427 appears in the book.
- **F5.** A port with neither an open connection nor an answer is absent from the book.
  *Test:* an untouched port produces no record.
- **F6.** The book is ordered by spec-port order then port number, and the detail is truncated to 48 characters.
  *Test:* a book over 443, 9100, 427 and 161 orders 9100, 161, 427, 443, and a long detail is cut at 48.

## G. Web and SNMP

- **G1.** Plain http is allowed only to a private LAN host; https is always allowed; any other scheme is refused.
  *Test:* `http://192.168.1.5/` allowed, `http://example.com/` refused, `https://example.com/` allowed, `ftp://…` refused.
- **G2.** The web read follows no redirects, and a non-2xx answer returns only the server header.
  *Test:* a 302 with a body returns no title and the server header.
- **G3.** The web read is capped at 128 KB when aggressive and 24 KB otherwise.
  *Test:* a 1 MB page yields a body of the cap's length.
- **G4.** The read is attempted on the scheme that answered, not on the scheme whose port is open. **CHANGE**: today https is preferred whenever 443 is open.
  *Test:* a device with 443 open but only http answering produces a web title.
- **G5.** SNMP v3 is tried first when usable, then v1/v2c; a v3 answer leaves the fields it does not carry empty rather than defaulted.
  *Test:* a v3 answer yields empty sysName, location, serial and mac, and no v1/v2c request is sent.
- **G6.** The MAC comes from the ARP table only, and the SNMP-MAC branch is removed. **CHANGE**: today the branch exists and can never fire.
  *Test:* an SNMP answer carrying a MAC does not change the device's MAC source.

## H. State that must be carried

- **H1.** Network response time in milliseconds reaches the device.
  *Test:* a probe with a measured 12 ms latency yields a device carrying 12.
- **H2.** Per-tray state, capacity and current level reach the device when SNMP reported them.
  *Test:* a tray at 40 of 250 sheets yields a tray entry with both numbers and its state.
- **H3.** Per-supply state, level and max capacity reach the device.
  *Test:* cyan at 12 of 100 yields a consumable entry with both numbers.
- **H4.** The device's own online and error state reach the device.
  *Test:* a device reporting an error state yields that state, not a derived one.
- **H5.** Protocol identity hints read off the protocol answer reach the identity fields.
  *Test:* an IPP answer naming the model yields that model with a source naming the protocol.
- **H6.** TLS and eSCL support are recorded as demonstrated protocols.
  *Test:* a TLS handshake yields TLS support; an eSCL document yields eSCL support and its path.
- **H7.** The endpoint path that answered is carried.
  *Test:* an answer on `/ipp/print` yields that path.
- **H8.** The favicon model family is carried when a favicon matches.
  *Test:* a matching digest yields vendor and family.
- **H9.** A field the engine did not report is absent, never zero and never a placeholder.
  *Test:* a device with no tray data has no tray list rather than an empty or zero-filled one.

## I. Known limitations to state in the product

- **I1.** Favicon contributes no evidence until the catalog asset carries real digests, and identification must not be presented as relying on it.
  *Test:* with the shipped asset, no device's evidence includes a FAVICON item.
- **I2.** A custom scale percentage cannot be sent for any value except 100, because no IPP attribute carries a percentage.
  *Test:* 100 maps to actual size; 80 is refused with the reason.
- **I3.** A printer profile entry carries a make, a model family and no capability claims until per-model data exists.
  *Test:* every serialised profile has an empty attribute list.
