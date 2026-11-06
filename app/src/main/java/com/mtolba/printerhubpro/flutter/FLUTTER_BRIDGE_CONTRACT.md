# TolbaPrint Flutter Bridge Contract

Channel: `com.mtolba.printerhubpro/flutter_bridge`

This contract is the only source of runtime truth for Flutter screens.  
Flutter must render these payloads as-is, without synthetic capability/status inference.

## Core Methods

- `getBootstrap`
  - Returns: `printers[]`, `jobs[]`, `discovery`, `settings`, `preview`
- `getUiPrefs`
  - Returns persisted UI preferences map:
    - `hasSeenOnboarding: bool`
    - `simpleMode: bool`
- `setUiPrefs({hasSeenOnboarding?, simpleMode?})`
  - Persists UI preferences atomically in Android host storage
  - Returns updated preferences snapshot
- `getPrinters`
  - Returns: `PrinterSummary[]`
- `getJobs`
  - Returns: `JobSummary[]`
- `getDiscoveryState`
  - Returns: discovery snapshot map
- `getPrinterDetails(printerId)`
  - Returns: printer summary + network/diagnostics envelopes
- `getPrinterCapabilities(printerId)`
  - Returns: raw capability snapshot from repository truth

## Preview Pipeline Methods

- `pickPrintSource`
  - Launches Android document picker and persists read permission when available
  - Returns: `PreviewState`
- `getPreviewState`
  - Returns current `PreviewState`
- `getPreviewPageImage(page, maxWidth)`
  - Returns PNG bytes
  - Supported for:
    - parseable single PDF sources
    - single image sources
- `setPageRange(pageRange)`
  - Applies parsed selection for PDF sources with page selection
  - Returns updated `PreviewState`
- `togglePage(page)`
  - Toggles a PDF page in the selected set
  - Returns updated `PreviewState`

## Print Setup / Submission Methods

- `getPrintSetupState(printerId)`
  - Returns capability-driven setup options + support levels + defaults + catalog metadata
- `submitPrintPlan(...)`
  - Submits canonical print plan to repository transport
  - Returns:
    - `requestId`
    - `effectiveProtocol`
    - `executionPath`
    - `normalizedPageRange`
    - `selectedPages[]`
    - `optionHonoring{}`
    - `limitations[]`
    - `warnings[]`
    - `job` (when available)

## Job Lifecycle Control Methods

- `cancelJob(jobId, reason?)`
  - Cancels non-terminal jobs only
  - Returns updated `job`
- `retryJob(jobId)`
  - Allowed only when cached payload metadata matches requested historical job
  - Returns most recent mapped `job` snapshot

## Diagnostics Method

- `getPrinterDiagnostics(printerId)`
  - Returns:
    - user-facing message
    - likely cause
    - suggested steps
    - `domains[]` diagnostics (preview/network/permissions/protocol/printer/submission/tracking)
    - technical payload (endpoint/classification/evidence/job tracking)

## Status Normalization

Job states exposed to Flutter are normalized to:

- `queued`
- `submitted`
- `processing`
- `printing`
- `completed`
- `failed`
- `cancelled`
- `unknown`

No extra synthetic states should be introduced on the Flutter side.
