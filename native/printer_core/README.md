# printer_core (Rust)

Rust runtime core for TolbaPrint's backend engines (identity, endpoint
classification, IPP printing, adaptive probing, discovery, capabilities).

## Crate facts

- Package: `printer_core` v0.1.0 (edition 2021) — see `Cargo.toml`
- Library name: `printer_core` → produced shared library `libprinter_core.so`
- `crate-type = ["cdylib", "rlib"]` (the cdylib carries the JNI exports below;
  the rlib is used by `tests/`)
- Android build: `build-android.ps1` (wraps `cargo ndk`) — targets
  `armeabi-v7a`, `arm64-v8a`, `x86_64` and outputs to
  `app/src/main/jniLibs/<abi>/libprinter_core.so`
- Gradle wires `preBuild → verifyRustCoreLibs → buildRustCore`, so every Gradle
  build rebuilds/verifies the `.so` files (run `gradlew` from the repo root)

## JNI exports (all 21, from src/lib.rs #[no_mangle])

Every export is `pub extern "system" fn
Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_<name>` and is consumed
by `app/src/main/java/com/mtolba/printerhubpro/nativecore/RustNetBridge.kt`.
All JSON-returning functions emit camelCase keys.

### Identity (5)
- `nativeNormalizeIdentity(input) -> String`
- `nativeConfidenceScore(normalizedInput) -> Int`
- `nativeDetectVendor(normalizedInput) -> String`
- `nativeDetectModelFamily(normalizedInput) -> String`
- `nativeAnalyzeIdentity(input) -> String` — JSON: `normalizedIdentity`,
  `vendor`, `modelFamily`, `deviceClass`, `confidenceScore`, `isLegacy`,
  `isVirtual`, `aliasHits[]`, `reasons[]`

### Endpoint classify (1)
- `nativeClassifyEndpoint(host, port, path, serviceType, protocolHint) -> String`
  — JSON: `ok`, `classification` (`StandardIPP` | `CustomIPP` |
  `ReachableButUnconfirmed` | `Unsupported`), `reason`, `scheme`, `host`,
  `port`, `path`, `serviceType`, `protocolHint`, `endpointUrl`, `printerUri`

### IPP (4; each takes `requestTraceId`, `allowSelfSignedTls`, `timeoutMs` and endpoint fields `host, port, path, serviceType, protocolHint`)
- `nativeIppGetPrinterAttributes(...) -> String` — Get-Printer-Attributes result
- `nativeIppGetJobAttributes(..., jobId) -> String` — Get-Job-Attributes result
- `nativeIppCancelJob(..., jobId, message) -> String` — Cancel-Job result
- `nativeIppPrintJob(..., documentName, mimeType, copies, jobOptionsJson,
  payload: byte[]) -> String` — Print-Job result

### SNMP / PJL / merge (3)
- `nativeSnmpProbe(host, community, requestTraceId, timeoutMs) -> String`
- `nativePjlProbe(host, port, requestTraceId, timeoutMs) -> String`
- `nativeMergeCapabilityStatus(ippResultJson, snmpResultJson, pjlResultJson,
  requestTraceId) -> String` — merges the three probe results into one
  capability/status verdict

### TCP / LPD (3)
- `nativeTcpProbe(host, port, timeoutMs) -> String` — JSON: `ok`, `host`,
  `port`, `timeoutMs`, `reachable`, `portOpen`, `latencyMs`, `reason`, `error`,
  `state` (51.2a: what the connect said, in the five names `net::ConnectState`
  owns - `open`, `refused`, `timedOut`, `unreachable`, `couldNotSend`. The two
  booleans stay; this is the answer they were folded from)
- `nativeTcpSend(host, port, timeoutMs, payload: byte[]) -> String` — JSON:
  `ok`, `host`, `port`, `timeoutMs`, `bytesSent`, `reason`, `error`
- `nativeLpdSend(host, queue, jobName, timeoutMs, payload: byte[]) -> String` —
  JSON: `ok`, `host`, `queue`, `timeoutMs`, `bytesSent`, `reason`, `error`

### Discovery / adaptive probe (4)
- `nativeAdaptiveProbe(host, port, timeoutMs) -> String` — behavioral
  classification of one `host:port` (read-only probes only, never print data);
  serialized ProbeReport: `ok`, `host`, `port`, `protocol`, `protocolFamily`,
  `isPrinterRelated`, `confidence`, `evidence[]`, `serviceBanner`,
  `printerIdentityHints[]`, `endpointPath`, `supportsIpp`, `supportsRaw`,
  `supportsLpd`, `supportsTls`, `reason`; malformed args →
  `{"ok":false,"reason":...}`
- `nativeAdaptiveProbeMany(host, portsJson, timeoutMs) -> String` — same
  classification for many ports with bounded concurrency; `portsJson` is a JSON
  array of port numbers; returns a JSON array of ProbeReport (out-of-range
  entries dropped; empty valid array → `[]`)
- `nativeStartDiscovery(subnet, startHost, endHost, timeoutMs, profile) ->
  String` — ping sweep; JSON: `ok`, `sessionId`, `hostsDiscovered`,
  `hosts[]` (`ip`, `hostname`, `reachable`, `responseTimeMs`)
- `nativeProbeHost(host, profile, timeoutMs) -> String` — port scan +
  protocol detection + host classification; `profile` selects the
  `PortScanProfile` (`fast` | `balanced` default | `deep`); JSON: `ok`, `host`,
  `classification`, `confidenceScore`, `isLikelyPrinter`, `whyClassified[]`,
  `rejectedReasons[]`, `detectedEndpoints[]`, `openPorts[]` (only ports where
  the TCP connect succeeded), `detectedProtocols[]`

### Capabilities (1)
- `nativeQueryCapabilities(printerJson) -> String` — capability query for one
  printer; JSON: `ok`, `printer{ip,hostname,model,vendor}`, `capabilities`
  (`supportedMediaSizes[]`, `supportedMediaTypes[]`, `colorSupported`,
  `duplexSupported`, `supportedProtocols[]`, `confidence`, `sourceProtocols`),
  `queryTimeMs`, `protocolsUsed`, `errors`
