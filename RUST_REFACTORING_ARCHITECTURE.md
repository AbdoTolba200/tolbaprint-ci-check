# TolbaPrint Refactoring: Rust Core Architecture

## Overview

This document describes the major architectural refactoring of TolbaPrint to move business logic from Kotlin/Java to Rust.

## Architecture Changes

### Before (Mixed)
```
┌─────────────────────────────────────┐
│          Android UI (Kotlin)         │
│  - Discovery logic                  │
│  - Port scanning                    │
│  - Protocol detection              │
│  - Job submission                  │
│  - Printing logic                  │
│  - Capability parsing              │
└──────────────┬──────────────────────┘
               │ Some JNI calls
               ↓
┌─────────────────────────────────────┐
│       Rust (Partial Bridge)         │
│  - TCP probe                        │
│  - IPP/SNMP basic                  │
│  - Identity analysis               │
└─────────────────────────────────────┘
```

### After (Clean Separation)
```
┌─────────────────────────────────────┐
│      UI Layer (Kotlin/Compose)      │
│  - Display only                     │
│  - User interaction                 │
│  - Android integration              │
│  - Calls Rust via RustNetBridge    │
└──────────────┬──────────────────────┘
               │ JNI (Native Methods)
               ↓
┌─────────────────────────────────────┐
│       Rust Core Engine              │
│  ┌────────────────────────────────┐ │
│  │  Discovery Engine              │ │
│  │  - Network scanner             │ │
│  │  - Port prober                 │ │
│  │  - Protocol detector           │ │
│  │  - Evidence model              │ │
│  │  - Confidence scorer           │ │
│  └────────────────────────────────┘ │
│  ┌────────────────────────────────┐ │
│  │  Capability Engine             │ │
│  │  - IPP parser                  │ │
│  │  - SNMP collector              │ │
│  │  - Normalizer                  │ │
│  └────────────────────────────────┘ │
│  ┌────────────────────────────────┐ │
│  │  Job Engine                    │ │
│  │  - Job validator               │ │
│  │  - Protocol selector           │ │
│  │  - Submission handler          │ │
│  │  - Retry logic                 │ │
│  └────────────────────────────────┘ │
│  ┌────────────────────────────────┐ │
│  │  Diagnostic Engine             │ │
│  │  - Error classifier            │ │
│  │  - Structured reporting        │ │
│  └────────────────────────────────┘ │
└─────────────────────────────────────┘
```

## Module Structure

### Rust Modules (`native/printer_core/src/`)

```
lib.rs
  ├── discovery/          (NEW - Comprehensive discovery)
  │   ├── mod.rs          - Main module, config, session
  │   ├── network_scanner.rs - Ping sweep, host enumeration
  │   ├── port_prober.rs  - Configurable port scanning
  │   ├── protocol_detector.rs - Protocol identification
  │   ├── evidence_model.rs - Evidence tracking
  │   ├── confidence_scorer.rs - Confidence calculation
  │   └── discovery_result.rs - Result structures
  ├── identity.rs         (EXISTING - Identity analysis)
  ├── ipp.rs              (EXISTING - IPP protocol)
  ├── snmp.rs             (EXISTING - SNMP support)
  ├── pjl.rs              (EXISTING - PJL support)
  ├── net.rs              (EXISTING - Network utilities)
  └── merge.rs            (EXISTING - Result merging)
```

### Kotlin Components (`app/src/main/java/com/mtolba/printerhubpro/`)

```
nativecore/
  └── RustNetBridge.kt    - UPDATED with discovery functions
repo/
  ├── PrinterRepository.kt - REFACTORED (uses Rust)
  ├── DiscoveryRepository.kt - NEW (Rust discovery coordinator)
  └── PrinterProfileEngine.kt
network/
  ├── PrinterNetworkTools.kt - NOW MINIMAL (delegates to Rust)
  └── AndroidDiscoveryTools.kt - DEPRECATED
ui/
  └── Discovery screens   - Uses DiscoveryRepository
```

## Key Design Decisions

### 1. No Duplication
- Capability models exist only in Rust
- Network scanning logic exists only in Rust
- Kotlin has view models that wrap Rust DTOs

### 2. Evidence-Based Classification
- Every discovery result includes evidence list
- Confidence score explains why a device is/isn't a printer
- False positives are explicitly rejected with reasoning

### 3. Multiple Evidence Sources
- Network probing (TCP port response)
- Protocol probing (IPP, SNMP, mDNS, WS-Discovery, SSDP)
- Vendor fingerprinting (banners, headers, TLS certs)
- Model database lookup

### 4. Configurable Discovery
- `PortScanProfile::Fast` - Essential ports only
- `PortScanProfile::Balanced` - Standard + common alternatives
- `PortScanProfile::Deep` - Comprehensive scan

### 5. Port Detection is Non-Hardcoded
- Not assuming printer is on 9100, 631, or 515
- Scanning broader range: 1-1000+ based on profile
- Service hints from known ports
- Protocol detection independent of port number

## Discovery Flow (New)

```
User initiates discovery
    ↓
UI calls DiscoveryRepository.discoverPrinters()
    ↓
Rust::startDiscovery() [NetworkScanner]
  - Ping sweep on subnet
  - Returns reachable hosts
    ↓
For each reachable host:
  Rust::probeHost() [PortProber + ProtocolDetector]
  - Port scan with profile
  - Protocol detection
  - Service hints
    ↓
Confidence calculation [ConfidenceScorer]
  - Port evidence
  - Protocol evidence
  - Vendor fingerprints
    ↓
False positive detection
  - Reject if confidence too low
  - Reject if matches "not a printer" patterns
    ↓
Return PrinterDiscoveryCandidate
    ↓
Convert to PrinterDevice for storage
    ↓
Display results in UI with evidence
```

## False Positive Prevention

Devices are rejected if:
1. Confidence score < 40% threshold
2. Only web server port open with no printer protocol evidence
3. Matches known router/NAS/switch/camera signatures
4. Contradictory evidence (claims to be Windows host)

## Confidence Scoring

Score formula:
```
score = 0
score += openPrinterPortCount * 30      // Max 90
score += detectedPrinterProtocols * 10  // Max 40
score = (score * avgProtocolConfidence) / 100
confidence = score.clamp(0, 100)
```

Examples:
- Port 631 open + IPP protocol detected (90%): ~80-90 confidence ✓
- Port 9100 + RAW protocol: ~70+ confidence ✓
- Port 80 only, no protocol: ~0 confidence ✗ (false positive)
- Multiple printer ports + protocols: ~90+ confidence ✓

## Current Status

### Completed ✓
- Rust discovery modules (network_scanner, port_prober, protocol_detector, evidence_model, confidence_scorer)
- JNI bridge functions (startDiscovery, probeHost)
- Kotlin RustNetBridge wrappers
- DiscoveryRepository implementation
- Rust build succeeds

### In Progress (Next Steps)
- Capability normalization engine in Rust
- Job submission engine in Rust
- Remove Kotlin-side discovery logic
- Update UI screens to use new discovery
- Integration testing

### Future (After Core Refactoring)
- mDNS/SSDP protocol handlers
- WS-Discovery support
- Advanced SNMP MIB probing
- PJL identity queries
- UPnP device discovery

## Benefits of This Architecture

1. **Single Source of Truth**: Discovery logic only in Rust
2. **Reusability**: Rust engine can be used by other tools
3. **Performance**: Rust's async is more efficient than Java threads
4. **Maintainability**: Clear separation of concerns
5. **Reliability**: Evidence-based decisions prevent false positives
6. **Extensibility**: Easy to add new protocol handlers
7. **No Blocking UI**: All Rust work done off main thread

## Testing Strategy

### Unit Tests (Rust)
- Test each discovery module independently
- Confidence scoring with various inputs
- False positive detection patterns

### Integration Tests (Kotlin)
- Test DiscoveryRepository with mocked Rust calls
- Test conversion from Candidate to PrinterDevice
- Test progress reporting

### E2E Tests (Android)
- Full discovery session on test network
- Verify devices found and classified correctly
- Verify confidence scores are reasonable
