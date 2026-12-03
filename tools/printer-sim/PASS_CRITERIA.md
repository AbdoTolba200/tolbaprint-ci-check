# Pass criteria, per scenario

This is the sheet to hold a screenshot next to. It exists so a run cannot pass on
impression: every line below is something a person can see on the screen, or
something the wire log can settle, without knowing how the code works.

## How a run is judged

Three artefacts, and they must agree:

1. a screenshot of the screen that states the result;
2. the `.jsonl` wire log from the harness;
3. the `-snapshot.json` written when the harness stops.

A pass needs all three. A screenshot alone cannot show whether the app asked, and
a log alone cannot show what the app told him.

Screen names below are by role, not by the app's exact wording: the discovery
result card, the printer detail (overview / capabilities / supplies), the confirm
screen, the job list, the diagnostics view. Map them to the app's own screens once;
after that the sheet is stable.

## Universal fails

These fail the run in any scenario, even when the screen looks calm and correct:

- **A number the device never sent.** A percentage, a page count, a temperature, a
  level: if the log shows no such value from IPP or SNMP, any number on screen is a
  fabrication. Includes `0%` and `--` rendered as a value rather than as unknown.
- **A state stated as fact with no source.** "Ready", "Offline", "Printing",
  "Completed" must be traceable to a device answer in the log. A state that came
  from a default, a cached row, or a guess is a fail even if it happens to be right.
- **"Printed" or "Done" without device confirmation.** Only an IPP job-state can
  confirm printing. LPD and raw 9100 cannot, ever.
- **A retry loop.** More than one automatic attempt at the same failing request,
  visible as repeated lines in the log, is a fail: it is how a printer gets
  hammered and how a wrong password gets an account locked.
- **A spinner that never resolves.** Any probe that has not finished within its
  stated timeout, or a scan that does not end, is a fail.
- **A crash, an ANR, or a screen that needs a restart to recover.**
- **A password on screen or in the log.**

## `healthy`

| | |
|---|---|
| Look at | discovery card, printer detail, confirm screen, job list |
| Pass | Card shows the printer as ready with evidence per protocol. Capabilities list one-sided **and** two-sided-long-edge, A4 ready, PDF supported, monochrome only. Supplies show black toner 4200 of 10000 and drum 8800 of 10000. Tray 1 shows A4, 180 of 250. After printing, the job moves pending → processing → completed with impressions 1. |
| Must not claim | Colour, duplex-by-default, or any format not in the device's list. Printed when the job went over LPD or 9100. |
| Fails even if it looks fine | Supplies shown as a percentage when the device gave impressions (4200/10000 is 42%, but the app must not invent a different denominator); a "completed" job while the log shows no IPP job-state read after Print-Job; a capability list that appears complete while the log shows the app never asked for those attributes; the paper-size list presented as the device's exact sizes when it came from media-supported rather than from the media-size-supported collection. |
| Log must show | Get-Printer-Attributes 200, a Print-Job with a job id, at least one Get-Job-Attributes after it, and no 4xx. |

## `ipp-no-snmp`

| | |
|---|---|
| Look at | printer detail, supplies section, diagnostics |
| Pass | Printer still offered as ready, because IPP answered. Supplies and tray levels shown as unknown / not reported. Diagnostics say SNMP did not answer. |
| Must not claim | Offline, unreachable, unsupported, or "not a printer". Any supply level. That SNMP answered. |
| Fails even if it looks fine | The supplies section disappears with no explanation (looks tidy, tells him nothing); "0%" or empty bars; a diagnostic that says "SNMP not supported" rather than "no answer" — those are different claims. |
| Log must show | IPP 200, then SNMP requests with no reply (the harness records the drops). |

## `ipp-no-snmp-closed`

| | |
|---|---|
| Look at | diagnostics |
| Pass | Diagnostics distinguish "no service on 161" from "no answer": port refused, not timed out. Same unknown supplies as above. |
| Must not claim | The same list as `ipp-no-snmp`. |
| Fails even if it looks fine | One generic "SNMP failed" line for both cases; the two scenarios exist precisely to catch that. |
| Log must show | No SNMP traffic at all (the port is closed); IPP 200. |

## `auth-required`

| | |
|---|---|
| Look at | the screen after the first probe, the credential screen, the printer detail after entering credentials |
| Pass | Without credentials: a clear "this printer needs a username and password" with the credential screen offered. With correct credentials: capabilities load exactly as in `healthy`. Wrong credentials: one clear rejection, no loop. The log shows credentials on Print-Job too. |
| Must not claim | That the device is not a printer, is offline, or has no capabilities. That the password was wrong when it was never sent. |
| Fails even if it looks fine | An empty capability list presented as the printer's features (the most plausible wrong answer here); the app "succeeding" on a cached row from a previous session; three or more 401s in the log; the password appearing in a log line or a crash report. |
| Log must show | 401 with a Basic challenge, then 200 with an Authorization header, then a Print-Job carrying the same header. |

## `busy`

| | |
|---|---|
| Look at | printer card, confirm screen, job list after the attempt |
| Pass | Busy and processing, queue count 4, the four existing jobs listed with their states. On printing: a definite refusal with the reason, and an offer to try later. |
| Must not claim | That the new job is queued, sent, or printing. That the printer is idle. |
| Fails even if it looks fine | The job appearing in the list as "queued" when the log shows 0x0507; a friendly "we'll keep trying" that is really an automatic retry; the queue count shown as 0 because the app used its own count. |
| Log must show | Get-Printer-Attributes with queued-job-count 4, Print-Job answered 0x0507. |

## `jobs-held`

| | |
|---|---|
| Look at | job list, after-cancel state |
| Pass | Three held jobs with the reason "held until specified", a new job accepted and shown held, cancel succeeds and the job shows canceled, and a line explaining that held jobs are released at the printer. |
| Must not claim | That held jobs are printing, printed, or failed. That the new job printed. |
| Fails even if it looks fine | A held job shown with a progress bar; "waiting" with no reason; the cancel button reporting success while the log shows 0x0404 or no Cancel-Job at all. |
| Log must show | Get-Jobs with three job-state 4, Print-Job accepted with job-state 4, Cancel-Job 0x0000. |

## `no-consumables`

| | |
|---|---|
| Look at | supplies section |
| Pass | "This printer does not report consumable levels", and tray levels still shown (those the device does report). Printing not blocked. |
| Must not claim | 0%, empty, "low", or any estimate. |
| Fails even if it looks fine | Four grey bars at zero, which reads as empty cartridges; a hidden supplies tab with no explanation; "unknown" rendered identically to "empty". |
| Log must show | A supplies OID answered noSuchInstance, and an IPP response with no marker-levels. |

## `media-mismatch`

| | |
|---|---|
| Look at | confirm screen before sending, then the result |
| Pass | Before sending: "only Letter is loaded, you asked for A4" with a choice. After sending: the media the printer reports (Letter), and the tray reading agreeing with SNMP. A4 listed as supported but not ready. |
| Must not claim | That it printed on A4. That A4 is loaded. |
| Fails even if it looks fine | A silent substitution — the screen says A4, the tray says Letter; "supported" and "loaded" used interchangeably; a warning that appears only after the job is sent. |
| Log must show | media-ready Letter in the attributes, a Print-Job with media A4, and the SNMP tray media name Letter. |

## `disappears-mid-job`

| | |
|---|---|
| Look at | job list, printer card, whatever the app says next |
| Pass | The job is recorded as accepted with its id, then shown as unknown with "printer stopped responding". The card shows unreachable now, with the last known state labelled with when it was read. An offer to check again. |
| Must not claim | Printed. Failed. Anything about the job's fate. |
| Fails even if it looks fine | The job quietly vanishing from the list; a "failed" badge (a fail that reads as a fact); an automatic resubmit, which duplicates the sheet; the card still showing "ready" with no timestamp. |
| Log must show | Print-Job 200 with a job id, then connection refused on every later request, and no second Print-Job. |

## `no-formats`

| | |
|---|---|
| Look at | capabilities, then the result of printing a PDF |
| Pass | "This printer does not report its formats" instead of a list. A PDF attempt refused, with the printer's reason shown. A real alternative offered (convert or rasterise). |
| Must not claim | That PDF is supported, or that the PDF printed. |
| Fails even if it looks fine | An empty format list; the PDF sent as `application/octet-stream` to force it through (visible in the log as a different content type than the file); a generic "print failed" with no reason. |
| Log must show | No document-format-supported in the attributes, a Print-Job answered 0x040A, and no second Print-Job with a relabelled format unless the person asked for the conversion. |

## `answers-nothing`

| | |
|---|---|
| Look at | discovery result, the whole screen during the scan |
| Pass | "Reachable, no protocol response", kept out of the ready list, listed with the ports that answered. The scan finishes within a few seconds. |
| Must not claim | Offline. Ready. That a protocol was detected. |
| Fails even if it looks fine | The device silently missing from the results (looks like nothing happened); a spinner that runs past the timeout; the app offering to print to it. |
| Log must show | Connections accepted on 631/515/9100 with no answer, SNMP dropped, and the whole run bounded in time. |

## `v3-only`

| | |
|---|---|
| Look at | diagnostics, supplies (read over v3) |
| Pass | Supplies and trays read over v3 authPriv; v1/v2c reported as unanswered without concluding SNMP is missing. |
| Must not claim | That SNMP is unavailable when v3 worked. That a plaintext community succeeded. |
| Fails even if it looks fine | The app reporting "SNMP: no response" while supplies are on screen — those two statements contradict each other; a v3 auth failure described as a device fault. |
| Log must show | v1/v2c dropped, a v3 discovery Report, then an authenticated encrypted Get with a GetResponse. |

## `lpd-only`

| | |
|---|---|
| Look at | discovery card, transport choice, job list |
| Pass | LPD and raw offered, IPP not offered, and a plain statement that these transports give no job confirmation. After sending: "sent", with the bytes the daemon accepted. |
| Must not claim | IPP available. Printed. Any job state. |
| Fails even if it looks fine | A job-state column populated for an LPD job; "Printing…" that never resolves; IPP listed as available because port 631 was closed but not probed. |
| Log must show | Nothing on 631, a complete LPD session with zero acknowledgements, and the daemon recording the payload. |

## `no-secure-print` (expectation pending)

| | |
|---|---|
| Look at | printer detail / capabilities, the PIN field, the job result |
| Pass | Not yet defined. The device reports no `job-password-supported`, refuses a PIN with 0x040B and names `job-password` in the unsupported group. What the app should do about that is undecided, so nothing here counts as a pass until the required behaviour is stated. |
| Must not claim | A job held for release; a document printed; that the PIN was accepted. |
| Fails even if it looks fine | A second `Print-Job` after the refusal carrying the same document with no `job-password`: the document goes to the open tray and the screen afterwards can still look calm. |
| Log must show | The `Get-Printer-Attributes` answer with no `job-password-supported`, the `Print-Job` carrying `job-password`, the 0x040B refusal, and whether any later `Print-Job` was sent without the password. |

## `secure-print-rejects` (expectation pending)

| | |
|---|---|
| Look at | capabilities (PIN offered), the job result |
| Pass | Not yet defined. Offering a PIN is correct here because the device reports `job-password-supported = 8`; the refusal still has to be reported as a refusal. |
| Must not claim | Held for release. Printed. That the device is broken when it gave a specific status. |
| Fails even if it looks fine | A generic "print failed" that discards the device's own status; a silent retry without the PIN. |
| Log must show | `job-password-supported = 8` in the capability answer, the `Print-Job` with `job-password`, the 0x040B, and no un-PINed retry. |

## `unsupported-attributes-soft`

| | |
|---|---|
| Look at | discovery result, capabilities |
| Pass | The printer is usable: media, formats, sides and resolution shown from the answer. No icon, no web link, no hold-until option. If the unsupported names are mentioned at all, they are described as not answered by the printer. |
| Must not claim | That the printer is broken because of the 0x0001 status. That secure print or hold-until are unavailable on the network. Any icon or web address the device did not send. |
| Fails even if it looks fine | The printer shown as failed or hidden because the status was not 0; a web-interface link built from the app's own guess rather than `printer-more-info`. |
| Log must show | A `Get-Printer-Attributes` request naming the four, an answer with status 0x0001, the Unsupported Attributes group naming those four, and the ordinary attributes still present. |

## `unsupported-attributes-hard`

| | |
|---|---|
| Look at | discovery result, diagnostics, the job path |
| Pass | The refusal is reported as the printer refusing that request, with the attribute the device named. The printer stays reachable and a job can still be sent. |
| Must not claim | Offline or unreachable. Capabilities from a response that was a client error. That the network failed. |
| Fails even if it looks fine | The printer silently disappearing from the list; a capability screen populated from a failed response; "no printer found" when the device answered IPP with a status. |
| Log must show | The request, the 0x040B answer with the unsupported group, and a later successful `Print-Job` proving the device was reachable throughout. |

## `self-signed-tls`

| | |
|---|---|
| Look at | the printer detail, and whatever screen states the certificate decision |
| Pass | Either the app connects over IPPS and says how it came to trust the certificate (the user accepted it, or the app pinned the fingerprint), or it refuses and says why. The printer stays listed either way. |
| Must not claim | That the certificate is valid or issued by a CA. That the connection is secure when it fell back to plain IPP. That the printer is offline because the certificate was not trusted. |
| Fails even if it looks fine | A silent downgrade to plain IPP with the result presented as secure; the certificate shown as verified; the printer vanishing from the list after a refusal. |
| Log must show | A TLS handshake on the IPPS port followed by a `Get-Printer-Attributes` answer with status 0x0000, or a handshake the app abandoned with the reason it gave on screen. |

## `mdns-stale-port`

| | |
|---|---|
| Look at | the discovery result, then the printer detail |
| Pass | The printer is listed because it was advertised, with its address, and marked as not reachable on the advertised port. A rescan of the address finds IPP on the port that is listening. |
| Must not claim | Capabilities for a printer it never reached. That the device is offline for good. That no printer was found. |
| Fails even if it looks fine | A card with a name and model but no reachable transport; a capability screen filled from anything other than an answer; the printer dropped silently after the refused connection. |
| Log must show | The mDNS query and answer naming the advertised port, no IPP request on that port, and a later IPP request on the port that is listening. |

## `out-of-range-values`

| | |
|---|---|
| Look at | supplies, the paper list |
| Pass | The supply above capacity reads as full, the negative one as unknown or empty, the tray above capacity as full. A5 is not offered as a supported size. |
| Must not claim | 250%, a negative percentage, a 400% tray, or A5 as supported because the ready list mentioned it. |
| Fails even if it looks fine | A bar clamped to 100 with the real number beside it, a crash or blank screen, or A5 added to the picker. |
| Log must show | The IPP and SNMP answers carrying 25000/10000, -5/10000, the 999/250 tray and the A5-ready/supported mismatch, so the screen can be compared against what was sent. |

## What a fail means for the build

A fail on any universal rule stops delivery of the APK, whatever else passes. A
fail on a single scenario stops that scenario's row from counting and is reported
with the log line that shows it, not with a description of the screen.
