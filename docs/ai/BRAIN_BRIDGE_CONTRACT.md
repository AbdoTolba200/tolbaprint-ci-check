# Brain bridge contract (additions, side track)

This is a separate file on purpose. The chain file `app/src/main/java/com/mtolba/printerhubpro/flutter/FLUTTER_BRIDGE_CONTRACT.md` is appended to by many patches and would conflict. After the freeze lifts, add one line there pointing here.

Status: PROPOSED by team 6 from the published seams. Teams 1, 4 and 5 own the final method names and payloads; this file must be updated to match what they publish. Nothing below exists in the code yet.

## Conventions (same as the chain contract)
- Every method returns `{ok: bool, ...}`. On failure `{ok:false, code, message}` with a code from the chain's error code list; the UI shows plain text, never "AI".
- Results are labels and numbers from closed vocabularies. The UI maps a label to a localized string. Free text is never sent to or taken from the layer.
- A suggestion is advice. No brain method submits, queues or dispatches a print. Submission stays `submitPrintPlan`, preceded by `revalidatePrintDecision`.
- Every suggestion has already passed the Kotlin validators (PresetValidator, enforceCanonicalPayload) before it crosses the bridge. The UI must not re-apply it without calling the existing setters.

## Methods
### suggestPrintSettings(printerId, docFacts, current)
-> `{ok, suggestion:{duplex, color, quality, paperSize?, paperSource?}, reasonKey, confidence, source}`
- `reasonKey` examples: `BASED_ON_LAST_PRINTS`, `PRINTER_LIMIT`, `DOCUMENT_TYPE`. `source` is `rules | local | cloud` for diagnostics only; the UI must not display it.
- Missing history: `{ok:true, suggestion:null}`; show nothing.

### explainFault(printerId, faultCode)
-> `{ok, explanationKey, actionKeys:[...], confidence, source}`; keys map to fixed localized strings (ADD_PAPER, CLEAR_JAM, REPLACE_TONER_OR_INK, CLOSE_COVER, CHECK_CONNECTION, EMPTY_OUTPUT_TRAY, RESUME_PRINTER, WAIT, INSERT_TRAY, SERVICE_REQUIRED, NONE).

### classifyDocument(docFacts) / nameScan(kind, dateIso, sequence)
-> `{ok, kind, confidence, source}` / `{ok, name, confidence, source}`. `name` matches `^[A-Z_]+_\d{4}-\d{2}-\d{2}_[a-z0-9-]+\.pdf$` or the call returns `{ok:true, name:null}`.

### recordSuggestionOutcome(taskId, accepted:bool, finalChoice?)
-> `{ok}`. Feeds memory only when `accepted` and the final choice passed validation. Never carries free text.

### Cloud key and consent (the only place the word AI appears)
- `getCloudKeyStatus()` -> `{ok, hasKey, provider?, consentVersion?, consentedAt?, consentCurrent:bool}` (never the key).
- `saveCloudKey(provider, key, consentVersion)` -> `{ok}` / `{ok:false, code:"CONSENT_REQUIRED"}`. Reuses chain methods `saveAiApiKey` / `clearAiApiKey` / `getAiKeyStatus` where they fit; team 4 decides.
- `revokeCloudConsent()` -> `{ok}`; cloud calls stop at once, key kept or removed per the user's choice.

### Memory management
- `listLearned(limit?, cursor?)` -> `{ok, items:[{id, kindKey, summaryKey, createdAt}], total}`.
- `deleteLearned(id)` -> `{ok}`; `resetLearned()` -> `{ok, removed:int}`.

## Error codes (additions)
`BRAIN_UNAVAILABLE` (model missing or failed: the UI treats it as "no suggestion", not as an error), `BRAIN_TIMEOUT` (same), `CONSENT_REQUIRED`, `CLOUD_NOT_ALLOWED`.

## Privacy statement the consent screen must match
Sent to the chosen provider: only structured values the allow-list names (enums, counts, ids). Never: file names, document text, printer names or addresses, user name. Optional, revocable, consent version and time stored on the device.
