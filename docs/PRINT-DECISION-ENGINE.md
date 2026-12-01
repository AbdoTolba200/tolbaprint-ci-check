# Print decision engine (spec §29, §30, §31, §35)

`printing/PrintDecisionEngine.kt` is the single place that answers: for this document, which
printer, which tray, colour or not, duplex or not, and why.

It is pure Kotlin: no Android, no `org.json`, no Room, no clock. It takes typed inputs and returns a
`PrintDecision`. That makes it unit-testable on the JVM (`PrintDecisionEngineTest`, 15 tests) and
makes the decision storable next to a job so it can be explained later.

## Inputs

| Input | Comes from (when wired) |
|---|---|
| `JobNeeds` | the document engine / UI: page count, copies, colour content, duplex, paper size, media type, quality, selected pages |
| `PrinterSnapshot.stateReasons` | live state: IPP `printer-state-reasons`, SNMP error bits |
| `PrinterSnapshot.trays` | `trayStatusJson` entries: `mediaName` -> `mediaSize`, `mediaType`, `levelPercent`, `state` -> `ready`, `sourceProtocol` -> `source` |
| `PrinterSnapshot.outputBins` | `trayStatusJson` entries with `kind:"output"` |
| `PrinterSnapshot.supplies` | `inkLevelsJson` v2 channels (K/C/M/Y/photoBlack/gray/lightCyan/lightMagenta) plus drum/fuser/waste when reported |
| `PrinterSnapshot.supported*` | `capabilitiesJson` / `supportedPaperSizes` / `supportedMediaTypes` / `supportedColorModes` / `supportedDuplexModes` |
| `PrinterSnapshot.snapshotAgeSeconds` | now minus the read that produced the state |
| `queuedJobs` | printer-reported queue depth (IPP `queued-job-count`), `null` when not reported |

Null always means **not reported**. The engine never converts a missing value into 0, 100 or "supported".

## What it does

1. Hard constraints first (spec §30.1): unreachable, hard-stop state reasons (jam, media-empty,
   cover open, offline, stopped, toner empty), colour needed but unsupported, duplex needed but
   unsupported, paper size or media type outside the announced set, and no tray reporting the
   required size when capabilities are unknown. A printer that fails any of these is rejected with
   the reason attached.
2. Weighted ranking of the rest (spec §30.1, §35): queue depth, reported paper level, freshness,
   protocol strength (IPPS > IPP > RAW > LPD), and the user's default printer. Weights live in
   `DecisionWeights` and are meant to be tuned from field results, not guessed once and frozen.
3. Tray choice (spec §31.1): matching size and type, not marked not-ready, highest reported level;
   low or unreported paper becomes a warning, not a silent pass.
4. Supply warnings (spec §31.2): only channels the job needs (black only for a mono job), reported
   levels below the threshold with the number and source; unreported channels are named as unknown.
5. Explanation (spec §35): Arabic lines naming the chosen printer, the reasons, the tray, and every
   warning. `snapshotFacts` keeps the raw facts with source and age for audit.
6. `needsUserConfirmation` / `autoPickAllowed`: a tie between two printers, a busy top printer under
   the default policy, a missing tray, or an unconfirmed capability all mean "ask", never "guess".
   `DecisionPolicy.allowAutoSwitchWhenBusy` is off by default because spec §30.2 forbids moving a job
   to another printer automatically unless the user chose that.

## Honest limits

- The engine does not send anything. `submitPrintPlan` remains the only send path; wiring the
  decision into it (7a1) is the next patch.
- It cannot know how many sheets a tray actually holds: `levelPercent` is a fill percentage, not a
  sheet count. Nothing here estimates a page count from it.
- Estimated values are never presented as measured: fields that would be estimates are kept out
  until the printer reports them.
