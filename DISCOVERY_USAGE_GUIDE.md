# How to Use TolbaPrint Discovery Engine (New)

## Quick Start for Developers

### 1. Basic Discovery (Kotlin/UI Code)

```kotlin
// In your ViewModel or Activity
class DiscoveryViewModel {
    private val discoveryRepo = DiscoveryRepository()
    
    fun startDiscovery() {
        viewModelScope.launch {
            val result = discoveryRepo.discoverPrinters(
                subnet = "192.168.1",
                startHost = 1,
                endHost = 255,
                timeoutMs = 350,
                scanProfile = "balanced" // "fast", "balanced", or "deep"
            )
            
            if (result.success) {
                // Process discovered printers
                val candidates = result.printersCandidates
                for (candidate in candidates) {
                    println("Found: ${candidate.ip}")
                    println("Confidence: ${candidate.confidence}%")
                    println("Evidence: ${candidate.evidence}")
                    
                    // Convert to printer device for storage
                    val device = discoveryRepo.candidateToPrinterDevice(candidate)
                    saveToDatabase(device)
                }
            } else {
                println("Error: ${result.error}")
            }
        }
    }
}
```

### 2. Understanding Confidence Scores

```
Confidence 85-100%: ✅ DEFINITELY PRINTER
  - Port 631 open + IPP protocol
  - Port 9100 + RAW protocol
  - Multiple printer port signatures
  → Safe to add to printer list

Confidence 60-84%: ⚠️  PROBABLY PRINTER
  - Some evidence of printer behavior
  - But not all protocols detected
  → Show as "Unconfirmed" until user confirms

Confidence 40-59%: ❓ UNCERTAIN
  - Weak evidence
  - Could be something else
  → Show as "Suspicious" for review

Confidence 0-39%: ❌ NOT A PRINTER
  - Insufficient printer evidence
  - Likely false positive
  → Automatically filtered out
```

### 3. Evidence Examples

```kotlin
// Good evidence (printer likely)
candidate.evidence = listOf(
    "Port 631 open (IPP/CUPS)",
    "Protocol IPP detected (confidence: 90%)",
    "Vendor fingerprint: HP"
)
// → Confidence: 85-90%

// Weak evidence (not a printer)
candidate.evidence = listOf(
    "Port 80 open (HTTP)"
)
// → Confidence: <40% → REJECTED

// Mixed evidence (needs investigation)
candidate.evidence = listOf(
    "Port 80 open (HTTP)",
    "Port 443 open (HTTPS)",
    "Model: Windows 10"
)
// → Clearly not a printer → REJECTED
```

### 4. Scan Profiles Explained

#### Fast Profile
```
Ports scanned: 631, 9100, 515, 80, 443
Timeout per port: 350ms
Total time for /24: ~30-45 seconds
Best for: Quick checks, responsive UI
Misses: Printers on non-standard ports
```

#### Balanced Profile (Recommended)
```
Ports scanned: 631, 9100, 515, 80, 443, 8000, 8008, 8080, 8888, 3000, 5000, 9000
Timeout per port: 350ms
Total time for /24: ~45-60 seconds
Best for: Most networks
Misses: Printers on very unusual ports
```

#### Deep Profile
```
Ports scanned: 1-1000+ with priority ordering
Timeout per port: 350ms
Total time for /24: ~90-120 seconds
Best for: Thorough discovery when others fail
Catches: Almost all printers
Risk: False positives on unusual hosts
```

### 5. Error Handling

```kotlin
val result = discoveryRepo.discoverPrinters(...)

when {
    result.success -> {
        // Use result.printersCandidates
        val count = result.printersCandidates.size
        showMessage("Found $count printers")
    }
    result.error != null -> {
        // Handle specific error
        when {
            result.error.contains("Network") -> 
                showError("Network unreachable")
            result.error.contains("Permission") -> 
                showError("Missing network permission")
            else -> 
                showError("Discovery failed: ${result.error}")
        }
    }
}
```

### 6. Filtering Results by Confidence

```kotlin
fun filterPrinters(candidates: List<PrinterDiscoveryCandidate>) {
    val confirmed = candidates.filter { it.confidence >= 85 }
    val probable = candidates.filter { it.confidence in 60..84 }
    val uncertain = candidates.filter { it.confidence in 40..59 }
    val rejected = candidates.filter { it.confidence < 40 }
    
    println("Confirmed: ${confirmed.size}")
    println("Probable: ${probable.size}")
    println("Uncertain: ${uncertain.size}")
    println("Rejected: ${rejected.size}")
}
```

## Architecture from Kotlin Side

### What Kotlin Does

1. **Call Rust via RustNetBridge**
   ```kotlin
   val session = RustNetBridge.startDiscovery(
       subnet = "192.168.1",
       startHost = 1,
       endHost = 255,
       timeoutMs = 350,
       profile = "balanced"
   )
   // Returns: DiscoverySessionStart with list of responsive hosts
   ```

2. **Probe Each Host**
   ```kotlin
   val probe = RustNetBridge.probeHost(
       host = "192.168.1.100",
       profile = "balanced",
       timeoutMs = 350
   )
   // Returns: HostProbeResult with open ports + detected protocols
   ```

3. **Calculate Confidence**
   ```kotlin
   val confidence = calculateConfidence(probe)
   // Uses: openPrinterPorts + detectedProtocols + protocol confidence
   ```

4. **Filter and Convert**
   ```kotlin
   val candidates = probes
       .filter { calculateConfidence(it) >= 40 }
       .map { convertToCandidate(it) }
   
   val devices = candidates
       .map { discoveryRepo.candidateToPrinterDevice(it) }
   ```

### What Kotlin Does NOT Do

- ❌ Network scanning (Rust handles this)
- ❌ Port probing (Rust handles this)
- ❌ Protocol detection (Rust handles this)
- ❌ Vendor fingerprinting (Rust handles this - when implemented)
- ❌ Complex confidence calculation (Rust handles this - when expanded)

---

## Raw Rust API (Lower Level)

For advanced users who want to call Rust directly:

### Network Discovery
```kotlin
// Get list of responsive hosts via ping sweep
val result = RustNetBridge.startDiscovery(
    subnet = "192.168.1",
    startHost = 1,
    endHost = 255,
    timeoutMs = 350,
    profile = "balanced"
)
// result.hosts: List<NetworkHost>
//   ├─ ip: String
//   ├─ hostname: String?
//   ├─ reachable: Boolean
//   └─ responseTimeMs: Long
```

### Port & Protocol Probing
```kotlin
// For a single host, probe ports and detect protocols
val probe = RustNetBridge.probeHost(
    host = "192.168.1.100",
    profile = "balanced",
    timeoutMs = 350
)
// probe.openPorts: List<PortProbeResult>
//   ├─ port: Int
//   ├─ open: Boolean
//   ├─ responseTimeMs: Long
//   └─ serviceHint: String?
//
// probe.detectedProtocols: List<ProtocolDetection>
//   ├─ protocol: String (e.g., "IPP", "RAW", "HTTP")
//   ├─ detected: Boolean
//   ├─ port: Int
//   └─ confidence: Int (0-100)
```

---

## Common Patterns

### Pattern 1: Quick Verification
```kotlin
// User manually entered an IP, verify it's a printer
val probe = RustNetBridge.probeHost("192.168.1.100", "fast", 350)
val confidence = calculateConfidence(probe)
if (confidence >= 60) {
    showMessage("Likely a printer")
} else {
    showWarning("Not sure - might not be a printer")
}
```

### Pattern 2: Full Network Discovery
```kotlin
val result = discoveryRepo.discoverPrinters(
    subnet = "192.168.1",
    startHost = 1,
    endHost = 255,
    scanProfile = "balanced"
)

// Group by confidence level
result.printersCandidates
    .groupBy { it.confidence / 10 } // 0-10%, 10-20%, etc.
    .forEach { (bucket, items) ->
        println("${bucket * 10}-${bucket * 10 + 10}%: ${items.size} devices")
    }
```

### Pattern 3: Progressive Discovery
```kotlin
// Start with fast scan, expand if needed
var candidates = discoveryRepo.discoverPrinters(scanProfile = "fast")
if (candidates.printersCandidates.isEmpty()) {
    // No printers found with fast scan, try balanced
    candidates = discoveryRepo.discoverPrinters(scanProfile = "balanced")
}
```

### Pattern 4: Evidence-Based UI
```kotlin
@Composable
fun PrinterCard(candidate: PrinterDiscoveryCandidate) {
    Card {
        Text("${candidate.ip}")
        Text("Confidence: ${candidate.confidence}%")
        
        // Show evidence
        candidate.evidence.forEach { evidence ->
            Text("• $evidence", style = MaterialTheme.typography.bodySmall)
        }
        
        // Color-code confidence
        val bgColor = when {
            candidate.confidence >= 85 -> Color.Green
            candidate.confidence >= 60 -> Color.Yellow
            else -> Color.Red
        }
    }
}
```

---

## Troubleshooting

### Problem: Printer Found But Confidence Low

**Common Causes:**
1. Printer on non-standard port
   - Solution: Use "deep" profile instead of "fast"
2. Printer not advertising standard protocols
   - Solution: Manually add to list, specify port/protocol
3. Firewall blocking probes
   - Solution: Check device firewall settings

**Debug Info Needed:**
```
What's the IP? 
What ports are open?
What protocols responded?
What confidence score was calculated?
How was it calculated? (show evidence)
```

### Problem: Too Many False Positives

**Possible Issues:**
1. Confidence threshold too low (< 40%)
   - Solution: Increase threshold in DiscoveryRepository
2. Not enough evidence collected
   - Solution: Use "deep" profile for more thorough check
3. Unvalidated host with only web server
   - Solution: Check false positive detection logic

### Problem: Discovery Timeout

**Typical Timeouts:**
- Fast profile: 30-45 seconds for /24
- Balanced profile: 45-60 seconds for /24
- Deep profile: 90-120 seconds for /24

**If exceeding:**
1. Reduce host range (1-100 instead of 1-255)
2. Increase individual port timeout
3. Check network latency with `ping`

---

## Next Version (Phase 2)

Planned enhancements:
- mDNS service discovery for Bonjour printers
- SNMP sysDescr parsing for vendor/model
- TLS certificate analysis for identification
- Capability querying (IPP GetPrinterAttributes)
- Caching and deduplication
- Progress callbacks for UI updates
- Cancellation token support
