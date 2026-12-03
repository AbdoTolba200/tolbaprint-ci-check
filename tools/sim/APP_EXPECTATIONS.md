# What the app should show, per scenario

Two columns of truth, and they are not interchangeable:

- **Machine** - settled by `assert-app-traffic.py` from the printer's wire log and
  logcat. It can prove the app reached the device, asked for something, and did
  not crash. It cannot see the screen.
- **Screen** - settled by a person looking at the screenshot. Every scenario has
  at least one, because the whole point of this project is what the app *claims*,
  and a claim lives on the screen.

A run passes only when both hold. A green workflow with an unread screenshot is
not a pass.

## The seven the workflow runs

| Scenario | Machine checks | What the screen must show | Fails even if it looks calm |
|---|---|---|---|
| `healthy` | IPP Get-Printer-Attributes arrived; the printer answered successful-ok; SNMP was read; no crash, no ANR | A4/Letter/Legal, one-sided and two-sided-long-edge, PDF/PS/PWG-raster/JPEG, monochrome only, toner 4200 of 10000, drum 8800 of 10000, Tray 1 A4 180 of 250 | Colour or duplex-default shown; a format the device did not list; a supply percentage the device never sent |
| `no-media` | Get-Printer-Attributes arrived; no crash | Paper list empty and said to be unreported; no tray; a job either sent without media or refused with the reason | A4/Letter shown by default; a tray or paper level invented |
| `refuses-job` | Print-Job arrived; the 0x0406 refusal is in the log | Printer stopped, not accepting jobs, reason "media needed"; the refusal reported as the printer refusing | "Network error", "printed", "queued", or offline |
| `offline` | No traffic reached anything (nothing listens); no crash, no ANR | Every transport tried is unreachable; nothing current about capabilities or supplies | Cached capabilities shown as current; a job reported as sent |
| `self-signed-tls` | An IPPS handshake or request arrived; either an answer or a logged handshake failure | The certificate decision, in words: accepted by the user, pinned by fingerprint, or refused with a reason | "Valid certificate"; a silent fall back to plain IPP presented as secure; the printer dropped for good |
| `out-of-range-values` | Get-Printer-Attributes and SNMP arrived; no crash | Toner full (not 250%), drum unknown or empty (not negative), tray full (not 400%), A5 not offered as supported | A percentage above 100 or below 0; A5 in the picker; a blank capability screen |
| `answers-nothing` | The printer logged a request it deliberately never answered; no ANR | "The printer did not answer" (timeout / unconfirmed); nothing about capabilities; no job claimed | A spinner that never ends; capabilities from nowhere; "offline" as a permanent verdict |

## The rest: simulator-proven only

These have full expectations in `EXPECTATIONS.md` and pass criteria in
`PASS_CRITERIA.md`. None of them has been run against the app. Each is judged on
the screen the same way; the machine column is what the wire log can add.

| Scenario | Machine | Screen |
|---|---|---|
| `ipp-no-snmp` | IPP requests arrive, SNMP requests arrive | Capabilities from IPP; supplies shown as not reported rather than as empty |
| `ipp-no-snmp-closed` | IPP arrives, nothing on 161 | Same, and the app does not wait on a closed port |
| `auth-required` | A 401 challenge and a second request with credentials | A password prompt, then success; never a 401 loop |
| `busy` | Print-Job answered 0x0507 | Busy reported as busy, not as failure |
| `jobs-held` | Get-Jobs and a release | Held jobs listed with the device's own names; release confirmed by the device |
| `no-consumables` | IPP and SNMP answer without levels | No percentage; "not reported", never 0% |
| `media-mismatch` | Print-Job answered 0x040B for the media | The refusal names the paper; no silent substitution |
| `disappears-mid-job` | The device stops answering after N jobs | Unconfirmed, not printed; the printer shown as gone, not as failed |
| `no-formats` | IPP answers without document-format-supported | The app does not claim PDF support it was never told about |
| `v3-only` | v3 USM traffic only | SNMP data read, or reported as unavailable; never a v1 fallback claimed as success |
| `lpd-only` | LPD traffic on 515 | "Sent, unconfirmed" wording; no job state claimed |
| `no-secure-print` | Print-Job without a PIN attribute | No PIN offered; the reason stated |
| `secure-print-rejects` | Print-Job with a PIN answered 0x040B | Refusal reported with the attribute the device named |
| `unsupported-attributes-soft` | 0x0001 with the Unsupported Attributes group | Usable printer; refused names described as not answered |
| `unsupported-attributes-hard` | 0x040B on the capability request | Reachable, refusal named; a job can still be sent |
| `reports-colour-only` | One attribute answered, the rest refused | Colour only; no paper, formats, duplex, resolution or tray |
| `reports-nothing` | Every requested name refused | Nothing shown as a capability; "could not read" not "does not have" |
| `raw-no-pjl` | Raw traffic, PJL query unanswered | No model or status that only PJL could have given |
| `mdns-stale-port` | Nothing can arrive on the advertised port | Listed as advertised, marked unreachable; a rescan finds the real port |
| `self-signed-tls` (see above) | | |
| `no-media`, `refuses-job`, `offline`, `out-of-range-values`, `answers-nothing` (see above) | | |

## The mDNS gap, plainly

The emulator does not see the host's multicast, so `MdnsDiscovery` finds nothing
there whatever the simulator advertises. That makes these unproven on the
emulator:

- that the app browses `_ipp._tcp`, `_ipps._tcp`, `_printer._tcp` and
  `_pdl-datastream._tcp` at all;
- that it reads SRV port, TXT `ty`/`rp`/`pdl` and the A record correctly;
- that a stale advertisement (advertised port with nothing behind it) is shown as
  unreachable rather than dropped or filled with invented capabilities.

Cheapest real proof, in order:

1. **Phone on the same LAN as the simulator**, one manual run of the
   `mdns-stale-port` and `healthy` scenarios. Ten minutes, no infrastructure, and
   it is the only proof that the browse path works on a real Android device.
2. **A second emulator on a bridged/host network**, if the runner allows it. More
   setup, same evidence.
3. **A DNS-SD query from inside the emulator** (`adb shell` with a static
   `_services._dns-sd._udp` query tool) to prove the emulator's multicast, not the
   app. Weakest: it proves the network, not the app.
