╔════════════════════════════════════════════════════════════════════════════╗
║                   TolbaPrint Complete Refactoring Plan                    ║
║                         Phases 2-4: Full Implementation                   ║
║                                                                            ║
║              From Discovery → Capabilities → Jobs → Diagnostics          ║
╚════════════════════════════════════════════════════════════════════════════╝

PROJECT: TolbaPrint Final UI Discovery Fix
DATE: April 19, 2026
PHASE 1 STATUS: ✅ COMPLETE (Discovery Engine)
CURRENT STATUS: Planning Phases 2-4

═══════════════════════════════════════════════════════════════════════════════

█ EXECUTIVE OVERVIEW

**MISSION:** Complete the architectural transformation of TolbaPrint by moving
ALL business logic from Kotlin to Rust, leaving Kotlin for UI only.

**CURRENT STATE:** Phase 1 (Discovery) is complete and tested. The foundation
is solid with evidence-based discovery, confidence scoring, and clean JNI bridge.

**REMAINING WORK:** 3 phases to complete the transformation:
- Phase 2: Capability Normalization (2-3 weeks)
- Phase 3: Job Submission Engine (3-4 weeks)
- Phase 4: Diagnostics Engine (2-3 weeks)

**TOTAL ESTIMATE:** 7-10 weeks for complete transformation
**RISK LEVEL:** Low (building on proven Phase 1 foundation)
**DEPENDENCIES:** None (each phase is independent)

═══════════════════════════════════════════════════════════════════════════════

█ PHASE 2: CAPABILITY NORMALIZATION ENGINE
═══════════════════════════════════════════════════════════════════════════════

**OBJECTIVE:** Build Rust engine to query discovered printers for capabilities
and normalize them into canonical model.

**WHY NEEDED:** Printers expose capabilities through different protocols (IPP,
SNMP, PJL, HTTP). We need unified representation for UI and job submission.

**DELIVERABLES:**
1. Rust capability query engine
2. Protocol-specific capability extractors
3. Canonical capability model
4. Normalization logic
5. JNI bridge functions
6. Kotlin coordinator updates

**TECHNICAL SCOPE:**

┌─ CAPABILITY SOURCES ──────────────────────────────────────────┐
│                                                              │
│ 1. IPP (Internet Printing Protocol)                         │
│    └─ Get-Printer-Attributes operation                      │
│    └─ Media sizes, duplex, color, resolutions, trays       │
│                                                              │
│ 2. SNMP (Simple Network Management Protocol)                │
│    └─ MIB-II (RFC 1213) - basic info                        │
│    └─ Printer MIB (RFC 1759) - printer-specific            │
│    └─ Host Resources MIB - system resources                │
│                                                              │
│ 3. PJL (Printer Job Language)                               │
│    └─ @PJL INFO STATUS command                              │
│    └─ @PJL INFO CONFIG command                              │
│    └─ @PJL INFO MEMORY command                              │
│                                                              │
│ 4. HTTP/HTTPS Web Interface                                 │
│    └─ Embedded web servers (HP, Canon, Brother)            │
│    └─ /status, /config, /capabilities endpoints            │
│    └─ HTML parsing for capabilities                         │
│                                                              │
│ 5. Vendor-Specific Protocols                                │
│    └─ HP: JetDirect status                                  │
│    └─ Canon: Proprietary status                             │
│    └─ Brother: BR-Script                                    │
│                                                              │
└──────────────────────────────────────────────────────────────┘

┌─ CANONICAL CAPABILITY MODEL ─────────────────────────────────┐
│                                                              │
│ struct PrinterCapabilities {                                 │
│     // Media Support                                        │
│     supported_media_sizes: Vec<MediaSize>,                 │
│     supported_media_types: Vec<MediaType>,                 │
│     input_trays: Vec<InputTray>,                            │
│     output_trays: Vec<OutputTray>,                          │
│                                                              │
│     // Print Features                                       │
│     color_modes: Vec<ColorMode>,                            │
│     duplex_modes: Vec<DuplexMode>,                          │
│     resolutions: Vec<Resolution>,                           │
│     print_qualities: Vec<PrintQuality>,                     │
│                                                              │
│     // Finishing Options                                    │
│     finishing_options: Vec<FinishingOption>,                │
│     stapling: bool,                                         │
│     punching: bool,                                         │
│                                                              │
│     // Status & Supplies                                    │
│     toner_levels: HashMap<String, u8>,                      │
│     drum_status: HashMap<String, DrumCondition>,            │
│     maintenance_kit: Option<MaintenanceStatus>,             │
│                                                              │
│     // Network & Protocol Support                           │
│     supported_protocols: Vec<Protocol>,                     │
│     network_interfaces: Vec<NetworkInterface>,              │
│                                                              │
│     // Metadata                                             │
│     last_updated: DateTime,                                 │
│     confidence: f32,                                        │
│     source_protocols: Vec<String>,                          │
│ }                                                            │
│                                                              │
└──────────────────────────────────────────────────────────────┘

**IMPLEMENTATION PLAN:**

1. **Week 1: Core Infrastructure**
   - Create `capabilities/mod.rs` module
   - Define canonical data structures
   - Implement capability merger logic
   - Add to lib.rs exports

2. **Week 2: Protocol Extractors**
   - `capabilities/ipp_extractor.rs` - IPP attribute parsing
   - `capabilities/snmp_extractor.rs` - MIB walking
   - `capabilities/pjl_extractor.rs` - PJL command parsing
   - `capabilities/http_extractor.rs` - Web scraping

3. **Week 3: Integration & Testing**
   - JNI bridge functions: `nativeQueryCapabilities()`
   - Kotlin `CapabilityRepository` coordinator
   - Unit tests for each extractor
   - Integration tests with real printers

**FILES TO CREATE:**
- `native/printer_core/src/capabilities/mod.rs` (200 lines)
- `native/printer_core/src/capabilities/ipp_extractor.rs` (300 lines)
- `native/printer_core/src/capabilities/snmp_extractor.rs` (250 lines)
- `native/printer_core/src/capabilities/pjl_extractor.rs` (200 lines)
- `native/printer_core/src/capabilities/http_extractor.rs` (250 lines)
- `native/printer_core/src/capabilities/models.rs` (400 lines)
- `app/src/main/java/.../repo/CapabilityRepository.kt` (150 lines)

**FILES TO MODIFY:**
- `native/printer_core/src/lib.rs` (+1 JNI function)
- `app/src/main/java/.../nativecore/RustNetBridge.kt` (+1 method)

**SUCCESS CRITERIA:**
- ✅ Query capabilities from 5+ printer brands
- ✅ Normalize to canonical model
- ✅ Confidence scoring for capability accuracy
- ✅ 0 compilation errors
- ✅ BUILD SUCCESSFUL

═══════════════════════════════════════════════════════════════════════════════

█ PHASE 3: JOB SUBMISSION ENGINE
═══════════════════════════════════════════════════════════════════════════════

**OBJECTIVE:** Move print job validation, protocol selection, and submission
logic from Kotlin to Rust.

**WHY NEEDED:** Job submission involves complex protocol selection, fallback
logic, and error handling that belongs in the core business logic layer.

**DELIVERABLES:**
1. Job validation engine
2. Protocol selection algorithm
3. Submission coordinator
4. Progress tracking
5. Retry and fallback logic
6. JNI bridge functions

**TECHNICAL SCOPE:**

┌─ JOB SUBMISSION WORKFLOW ────────────────────────────────────┐
│                                                              │
│ 1. Job Validation                                           │
│    └─ Validate document format compatibility               │
│    └─ Check printer capabilities match job requirements    │
│    └─ Estimate job size and time                           │
│                                                              │
│ 2. Protocol Selection                                       │
│    └─ Analyze printer supported protocols                  │
│    └─ Select best protocol for job type                    │
│    └─ Consider network conditions                          │
│                                                              │
│ 3. Job Preparation                                          │
│    └─ Convert document to printer format                   │
│    └─ Apply print settings (duplex, color, etc.)           │
│    └─ Generate protocol-specific job data                  │
│                                                              │
│ 4. Submission & Monitoring                                  │
│    └─ Send job via selected protocol                       │
│    └─ Track submission progress                            │
│    └─ Handle protocol-specific responses                   │
│                                                              │
│ 5. Error Handling & Recovery                               │
│    └─ Detect submission failures                           │
│    └─ Implement retry logic with backoff                   │
│    └─ Fallback to alternative protocols                    │
│    └─ Generate user-friendly error messages                │
│                                                              │
└──────────────────────────────────────────────────────────────┘

┌─ PROTOCOL SELECTION ALGORITHM ───────────────────────────────┐
│                                                              │
│ INPUT: Job requirements + Printer capabilities              │
│                                                              │
│ SCORING FACTORS:                                            │
│   • Protocol reliability (IPP > RAW > LPD)                 │
│   • Job type compatibility (PDF→IPP, RAW→RAW)              │
│   • Network conditions (TCP stability)                      │
│   • Printer firmware support                                │
│   • Historical success rate                                 │
│                                                              │
│ OUTPUT: Ranked protocol list with scores                    │
│                                                              │
│ EXAMPLE:                                                    │
│   Job: PDF document, duplex, color                          │
│   Printer: Supports IPP, RAW, LPD                          │
│   Selection: IPP (95%) → RAW (80%) → LPD (60%)             │
│                                                              │
└──────────────────────────────────────────────────────────────┘

**IMPLEMENTATION PLAN:**

1. **Week 1-2: Core Engine**
   - Create `jobs/mod.rs` module
   - Implement job validation logic
   - Build protocol selection algorithm
   - Define job submission workflow

2. **Week 3: Protocol Handlers**
   - `jobs/ipp_submitter.rs` - IPP job submission
   - `jobs/raw_submitter.rs` - RAW socket submission
   - `jobs/lpd_submitter.rs` - LPD job submission
   - Progress tracking for each

3. **Week 4: Error Handling & Testing**
   - Retry logic with exponential backoff
   - Fallback protocol chains
   - JNI bridge: `nativeSubmitJob()`
   - Kotlin `JobSubmissionRepository`
   - Comprehensive testing

**FILES TO CREATE:**
- `native/printer_core/src/jobs/mod.rs` (300 lines)
- `native/printer_core/src/jobs/validation.rs` (200 lines)
- `native/printer_core/src/jobs/protocol_selector.rs` (250 lines)
- `native/printer_core/src/jobs/ipp_submitter.rs` (300 lines)
- `native/printer_core/src/jobs/raw_submitter.rs` (200 lines)
- `native/printer_core/src/jobs/lpd_submitter.rs` (200 lines)
- `native/printer_core/src/jobs/progress.rs` (150 lines)
- `native/printer_core/src/jobs/error_handling.rs` (200 lines)
- `app/src/main/java/.../repo/JobSubmissionRepository.kt` (200 lines)

**FILES TO MODIFY:**
- `native/printer_core/src/lib.rs` (+1 JNI function)
- `app/src/main/java/.../nativecore/RustNetBridge.kt` (+1 method)

**SUCCESS CRITERIA:**
- ✅ Submit jobs via IPP, RAW, LPD protocols
- ✅ Automatic protocol selection
- ✅ Progress tracking and cancellation
- ✅ Retry logic with fallbacks
- ✅ 0 compilation errors
- ✅ BUILD SUCCESSFUL

═══════════════════════════════════════════════════════════════════════════════

█ PHASE 4: DIAGNOSTICS ENGINE
═══════════════════════════════════════════════════════════════════════════════

**OBJECTIVE:** Build comprehensive error classification, root cause analysis,
and user/technician diagnostics in Rust.

**WHY NEEDED:** Complex error scenarios require sophisticated analysis that
belongs in the core business logic, not UI layer.

**DELIVERABLES:**
1. Error classification engine
2. Root cause analysis
3. Diagnostic report generation
4. Evidence-based troubleshooting
5. JNI bridge functions

**TECHNICAL SCOPE:**

┌─ ERROR CLASSIFICATION ───────────────────────────────────────┐
│                                                              │
│ NETWORK ERRORS:                                             │
│   • Connection timeout - DNS, routing, firewall            │
│   • Authentication failure - credentials, certificates     │
│   • Protocol mismatch - version incompatibility            │
│   • SSL/TLS issues - certificate validation               │
│                                                              │
│ PRINTER ERRORS:                                             │
│   • Out of paper/media - tray status                        │
│   • Toner/ink low - supply levels                          │
│   • Paper jam - mechanical issues                          │
│   • Offline/unreachable - power, network                   │
│                                                              │
│ JOB ERRORS:                                                 │
│   • Format unsupported - document compatibility            │
│   • Settings invalid - capability mismatch                 │
│   • Queue full - printer busy                               │
│   • Cancelled by user - intentional                        │
│                                                              │
│ SYSTEM ERRORS:                                              │
│   • Permission denied - Android permissions                │
│   • Storage full - local space                              │
│   • Memory pressure - Android OOM                           │
│   • Battery low - power constraints                        │
│                                                              │
└──────────────────────────────────────────────────────────────┘

┌─ DIAGNOSTIC WORKFLOW ────────────────────────────────────────┐
│                                                              │
│ 1. Error Detection                                          │
│    └─ Capture error context (stack trace, network state)   │
│    └─ Gather evidence (logs, system state, printer status) │
│                                                              │
│ 2. Classification                                           │
│    └─ Pattern matching against known error signatures      │
│    └─ Evidence correlation and confidence scoring          │
│    └─ Root cause identification                             │
│                                                              │
│ 3. Analysis                                                 │
│    └─ Impact assessment (user vs system)                    │
│    └─ Recovery suggestions                                  │
│    └─ Prevention recommendations                            │
│                                                              │
│ 4. Report Generation                                        │
│    └─ User-friendly messages                                │
│    └─ Technical details for support                         │
│    └─ Actionable troubleshooting steps                      │
│                                                              │
└──────────────────────────────────────────────────────────────┘

**IMPLEMENTATION PLAN:**

1. **Week 1: Core Diagnostics**
   - Create `diagnostics/mod.rs` module
   - Define error classification system
   - Implement evidence collection

2. **Week 2: Analysis Engine**
   - Root cause analysis algorithms
   - Pattern matching for known issues
   - Recovery suggestion logic

3. **Week 3: Integration & Testing**
   - JNI bridge: `nativeDiagnoseError()`
   - Kotlin `DiagnosticsRepository`
   - Comprehensive error scenario testing

**FILES TO CREATE:**
- `native/printer_core/src/diagnostics/mod.rs` (200 lines)
- `native/printer_core/src/diagnostics/classification.rs` (300 lines)
- `native/printer_core/src/diagnostics/analysis.rs` (250 lines)
- `native/printer_core/src/diagnostics/reporting.rs` (200 lines)
- `native/printer_core/src/diagnostics/patterns.rs` (300 lines)
- `app/src/main/java/.../repo/DiagnosticsRepository.kt` (150 lines)

**FILES TO MODIFY:**
- `native/printer_core/src/lib.rs` (+1 JNI function)
- `app/src/main/java/.../nativecore/RustNetBridge.kt` (+1 method)

**SUCCESS CRITERIA:**
- ✅ Classify 20+ error types
- ✅ Generate actionable diagnostic reports
- ✅ Root cause analysis with confidence
- ✅ User-friendly error messages
- ✅ 0 compilation errors
- ✅ BUILD SUCCESSFUL

═══════════════════════════════════════════════════════════════════════════════

█ DEPENDENCIES & PREREQUISITES

**TECHNICAL DEPENDENCIES:**
- Phase 1 completion (✅ DONE)
- Android NDK 27.2.12479018 (✅ AVAILABLE)
- Rust 1.70+ with android targets (✅ AVAILABLE)
- Gradle 8.13 with JNI support (✅ AVAILABLE)

**EXTERNAL DEPENDENCIES:**
- None - all work is internal to the codebase

**HUMAN RESOURCES:**
- 1 Senior Rust Developer (you/maintainer)
- Optional: 1 QA Engineer for testing phases

**ENVIRONMENT REQUIREMENTS:**
- Windows development machine
- Android emulator/device for testing
- Network with test printers (recommended but not required)

═══════════════════════════════════════════════════════════════════════════════

█ RISK ASSESSMENT & MITIGATION

┌─ RISKS ─────────────────────────────────────────────────────┐
│                                                              │
│ LOW RISK:                                                   │
│   • Compilation issues - mitigated by Phase 1 success      │
│   • JNI integration - proven in Phase 1                     │
│   • Android compatibility - tested in Phase 1               │
│                                                              │
│ MEDIUM RISK:                                                │
│   • Protocol complexity - extensive research required       │
│   • Printer vendor variations - need broad testing          │
│                                                              │
│ HIGH RISK:                                                  │
│   • Network security - careful implementation required      │
│   • Performance impact - optimize for mobile constraints    │
│                                                              │
└──────────────────────────────────────────────────────────────┘

**MITIGATION STRATEGIES:**
1. **Incremental Implementation:** Each phase builds on previous success
2. **Comprehensive Testing:** Unit tests + integration tests per phase
3. **Fallback Mechanisms:** Graceful degradation if features fail
4. **Documentation:** Detailed specs before implementation
5. **Code Review:** Self-review against requirements

═══════════════════════════════════════════════════════════════════════════════

█ DELIVERABLES & MILESTONES

**PHASE 2 MILESTONES (Weeks 1-3):**
- Week 1: Capability model and infrastructure
- Week 2: IPP/SNMP extractors complete
- Week 3: HTTP/PJL extractors + integration tests

**PHASE 3 MILESTONES (Weeks 4-7):**
- Week 4: Job validation and protocol selection
- Week 5: IPP/RAW submitters complete
- Week 6: LPD submitter + error handling
- Week 7: Integration testing and optimization

**PHASE 4 MILESTONES (Weeks 8-10):**
- Week 8: Error classification system
- Week 9: Root cause analysis and reporting
- Week 10: Integration testing and documentation

**FINAL DELIVERABLES:**
- Complete Rust core business logic
- Kotlin UI-only layer
- Comprehensive test suite
- Full documentation
- Production-ready APK

═══════════════════════════════════════════════════════════════════════════════

█ SUCCESS METRICS

**TECHNICAL METRICS:**
- Lines of Rust code: ~4,000-5,000 total
- Compilation errors: 0 across all phases
- Build time: <5 minutes
- APK size increase: <10MB
- Memory usage: <50MB additional

**FUNCTIONAL METRICS:**
- Discovery accuracy: >95% (Phase 1 baseline)
- Capability detection: >90% accuracy
- Job submission success: >95%
- Error diagnosis: >80% correct classification

**QUALITY METRICS:**
- Code coverage: >85%
- Documentation completeness: 100%
- Test pass rate: >95%
- Performance regression: <10%

═══════════════════════════════════════════════════════════════════════════════

█ COST ESTIMATE

**TIME INVESTMENT:**
- Phase 2: 40-60 hours (2-3 weeks)
- Phase 3: 60-80 hours (3-4 weeks)
- Phase 4: 40-60 hours (2-3 weeks)
- **TOTAL: 140-200 hours (7-10 weeks)**

**BREAKDOWN BY ACTIVITY:**
- Research & Design: 20%
- Implementation: 50%
- Testing & Debugging: 20%
- Documentation: 10%

**ASSUMPTIONS:**
- 20-30 hours/week availability
- Access to test printers for validation
- No major external dependencies

═══════════════════════════════════════════════════════════════════════════════

█ NEXT STEPS

**IMMEDIATE ACTIONS:**
1. Review and approve this plan
2. Confirm Phase 2 start date
3. Prepare development environment
4. Schedule testing resources

**PHASE 2 START CHECKLIST:**
- ✅ Phase 1 complete and tested
- ✅ Development environment ready
- ✅ Test printers available (optional)
- ✅ Documentation reviewed
- ⏳ Plan approved by stakeholder

**ALTERNATIVE APPROACHES:**
- Parallel development (UI refactoring while backend work)
- MVP approach (core features first)
- Incremental deployment (phase-by-phase rollout)

═══════════════════════════════════════════════════════════════════════════════

█ CONCLUSION

This comprehensive plan provides a clear roadmap for completing the TolbaPrint
architectural transformation. Each phase builds on the previous success,
maintaining the proven approach from Phase 1.

**KEY ADVANTAGES:**
- ✅ Proven methodology (Phase 1 success)
- ✅ Incremental delivery (3 independent phases)
- ✅ Low risk (building on solid foundation)
- ✅ Clear success criteria
- ✅ Comprehensive documentation

**READY TO PROCEED:** All prerequisites met, foundation solid, plan detailed.

═══════════════════════════════════════════════════════════════════════════════

Generated: April 19, 2026
Plan Status: ✅ READY FOR APPROVAL
Next Action: Stakeholder review and approval

═══════════════════════════════════════════════════════════════════════════════
