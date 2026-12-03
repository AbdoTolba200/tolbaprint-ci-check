Coverage map
============
What the harness covers today, what an emulator plus the simulator can cover, and what
needs hardware. Areas are taken from the app's own surface at 7489efe: the screens in
app_destinations.dart, the string tables, and the Kotlin packages under
app/src/main/java/com/mtolba/printerhubpro. There is no spec-matrix document in the repo
root at that ref (the root holds audit and phase reports, no spec), so this map is built
from the code, and each row names the artefact it comes from.

Buckets
  E  drivable now: emulator + simulated printer + the step files in this bundle
  U  unit or integration test only: the logic is reachable but no UI state proves it
  H  needs a real printer: the claim is about paper, hardware, or real latency

Area                                   Bucket  What proves it / why not
-------------------------------------  ------  --------------------------------------------
Printer discovery (mDNS, IPP probe)    E       discovery screen against the sim's advertisement;
                                               mdns-stale-port scenario exists in the bundle
Printer state scenarios (7)            E       batch 1: healthy, no-media, refuses-job, offline,
                                               self-signed-tls, out-of-range-values, answers-nothing
Capabilities and support badges        E       printer details -> Capabilities tab; batch 1 asserts it
Supplies, trays, levels                E       same panel; out-of-range-values clamps percentages
Manual add / probe / save              E       batch 1 drives it for every scenario
File picking + PDF preview             E       batch 2, file-preview.sh (share intake, page position)
Image preview (PNG/JPEG)               E       batch 2, file-preview.sh
DOCX / HEIC extraction                 U       DocxTextExtractor.kt, HeicToJpegConverter.kt: the
                                               UI only shows the result, so a unit test owns the parse
Print options (copies, duplex, colour, E       batch 2, print-options.sh
  quality, orientation, paper)
Confirm summary and sheet estimate     E       print-options.sh asserts the value reaches the summary;
                                               DocumentPlanEstimator.kt arithmetic itself is U
Job lifecycle and live status          E       batch 1 (completed / failed / unreachable / timeout)
Queue, history, duplicate rows         E       batch 2, queue-duplicate.sh (one submission, one row)
Duplicate suppression window           U       duplicate_suppression.rs / Kotlin guard: silent by
                                               design, no string, so only a traffic or unit test sees it
Recovery after app kill                E       batch 2, recovery-after-kill.sh
Cancel and retry                       E       live job screen has live-cancel / live-retry; not yet
                                               written, next batch
Settings + export (CSV/JSON/HTML)      E       batch 2, settings-export.sh
Export redaction of credentials        E       same step: reads the exported file back off the device
Language / locale switch               U       no language control exists: tolba_bridge.dart:114
                                               hardcodes 'ar' and neither arb has a language key.
                                               language-locale.sh is written to fail and say so
TLS certificate pinning                E       batch 1, self-signed-tls.sh (the decision is on screen)
Secure print (PIN)                     E       live/confirm refusal paths; not yet written
SNMP v3 auth and privacy               E       sim answers v3; the UI shows the evidence per protocol
Android system print service           H/E     the platform spooler path needs a printer registered
                                               with Android's own print service; the emulator can do
                                               it, the harness does not yet
NFC tag / quick settings tile          H       needs an NFC radio; the tile is drivable, the tag is not
AI assistant                           E/U     the chat screen is drivable; answer quality is not
Onboarding                             E       dismiss_onboarding in _common.sh already drives it
Accessibility (TalkBack, font scale)   E       google_apis image has TalkBack; the preflight already
                                               requires a semantics tree; no dedicated step yet
Real output: duplex, colour, raster    H       nothing in software proves a sheet came out right
Paper jams, out-of-paper mid-job       H       the sim can refuse a job, not feed paper
Real-network latency and timeouts      H       the sim is local; a slow LAN is not modelled
Print quality / colour accuracy        H       needs a physical page

Batch 2, and how far it has been checked
  file-preview.sh, print-options.sh, queue-duplicate.sh, settings-export.sh,
  language-locale.sh, recovery-after-kill.sh
  Status: every selector and every asserted string is taken from the source at 7489efe
  (app_ar.arb / app_en.arb / print_flow_shared.dart), and every file passes `bash -n`.
  None of the six has been run against the app, and unlike batch 1 none has been run
  against the mock either: the mock models the seven printer scenarios only. So these
  six carry no execution evidence at all yet. Expect the first device run to redden
  several of them on selector drift, not on app defects, and treat a red as a step to
  fix until the screen proves otherwise.
