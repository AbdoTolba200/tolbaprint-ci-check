# TolbaPrint simulation and test plan

Owner: simulation and testing layer (fourth layer).
Scope: what counts as proof that a spec row is done, what the printer harness can
prove, and what it cannot.

## 1. The honesty rule

A row is only as done as its weakest evidence. Four statements are different and
must not be blurred:

- "it compiles" - the code type-checks. Nothing about behaviour.
- "a unit test passes" - one function behaves as its author expected, with the
  author's own fixtures.
- "a wire test passes" - the code speaks the protocol to a fake server in the same
  process, written by the same person who wrote the client.
- "it worked against a device" - the code met something that behaves like hardware.

Nothing in this repository has reached the last one. There is no printer and no
printer on the network, and no run of the app against a real device is recorded
anywhere I can find. Every row that claims printing works is, at best, a wire
test.

## 2. Evidence tiers

| Tier | Meaning | Who can produce it |
|---|---|---|
| E0 | Nothing. The row is a plan. | - |
| E1 | Compiles / analyses clean. | build machine |
| E2 | Unit or widget test, in-process fixtures. | build machine |
| E3s | Wire test against an in-process fake server (the repo's `*_wire.rs`). | build machine |
| E3h | Wire test against this harness, over real sockets, from the real app on a phone. | phone + harness |
| E4 | Confirmed against a physical printer, with the model and firmware recorded. **Not reachable from here.** Nothing in this project has ever printed on hardware, and there is no printer in his possession that anyone working on it has seen. E4 is not a gap waiting to be filled by more work; it needs him, a printer, and a decision to test on it. | nobody on this build |

E3s and E3h are not the same. The in-process fakes are written by the same hand as
the client and share its assumptions; a mistake in the assumption appears on both
sides and the test still passes. The harness is written from the RFCs, so it
disagrees with a wrong assumption - that is the whole point of it.

## 3. What the harness proves, and what it does not

Proves, once a scenario passes with the app pointed at it:

- the app opens the right port and speaks the right bytes;
- it reads the attributes and states the device actually reports;
- it survives the ten awkward cases without inventing an answer;
- what it claims after a job matches what the device said.

Does not prove:

- timing and buffering on real hardware (real printers are slow, and some close
  the connection early);
- vendor quirks: broken IPP attribute encodings, missing `job-state-reasons`,
  firmware that answers `successful-ok` and never prints;
- paper path, finishing, colour, driver-specific raster formats;
- anything about IPPS/TLS with a real certificate, or eSCL/scan;
- mDNS discovery, which this harness does not advertise.

Those need E4. Until then they are unproven, not "probably fine".

## 4. The scenario set

Run `python -m tolbaprint_sim.cli list` for the live list. Each scenario has a
fixed expected behaviour and a list of things the app must not claim; both are in
`EXPECTATIONS.md`, generated from the same file the harness runs.

| Scenario | The awkward truth it presents | Gate for |
|---|---|---|
| `healthy` | Everything answers, including v3 USM authPriv | control: any failure elsewhere is real |
| `ipp-no-snmp` | IPP fine, SNMP never replies | unknown versus zero; partial evidence |
| `ipp-no-snmp-closed` | as above, port closed not filtered | diagnostics wording |
| `auth-required` | 401 until Basic credentials; SNMP needs the right community | credentials on read **and** on print |
| `busy` | processing, queue of four, Print-Job refused 0x0507 | refusal versus queued |
| `jobs-held` | three held jobs, new jobs held too | held is not printing |
| `no-consumables` | empty prtMarkerSupplies, no IPP marker-levels | no fabricated percentages |
| `media-mismatch` | Letter loaded, A4 requested | media-supported vs media-ready |
| `disappears-mid-job` | job id returned, then silence | unknown outcome, no auto-resubmit |
| `no-formats` | no document-format-supported, PDF refused 0x040A | absent data, no format spoofing |
| `answers-nothing` | ports accept, nothing answers | reachable-but-silent, timeouts |
| `v3-only` | v1/v2c refused, v3 authPriv answers | USM path, version fallback |
| `lpd-only` | no IPP listener | transport honesty, LPD gives no state |

## 5. Gate rules

A row moves to done only when all of these hold:

1. **Protocol rows** (`S-*`, `P-*`): E3s at minimum, plus `healthy` at E3h when the
   row touches a request the app builds.
2. **Any row that displays a device fact** (`I-3`, `U-3`, supplies, states): must
   pass `no-consumables`, `ipp-no-snmp` and `answers-nothing` at E3h. A screen that
   shows 0% when the printer said nothing fails, even if every unit test is green.
3. **Any row that claims a job outcome** (`P-1` to `P-4`, `A-*`): must pass `busy`,
   `jobs-held`, `disappears-mid-job` at E3h. The failure mode this catches is the
   one the audit already found: RAW and LPD jobs marked done on handoff.
4. **Credential rows** (`S-1`, `S-2`): must pass `auth-required` at E3h, including a
   Print-Job with credentials attached. A credential that is stored and not sent is
   indistinguishable from no credential until this test runs.
5. **Format and media rows** (`O-*`, media): must pass `no-formats` and
   `media-mismatch` at E3h.
6. **Nothing is E4** and nothing can be, from here. The highest tier this build can honestly claim before delivery is E3h: a wire test against the simulator from the app on a phone. Any row that needs hardware to be settled must say "unproven on hardware, and not settleable without one" - not "pending", which reads like an oversight waiting on us.

7. **The delivery gate.** The APK does not go to him on the strength of green tests. Before delivery, `healthy` and every awkward scenario must have been run from that APK, with the wire log for each. The log is the artifact that decides it: a screenshot shows what the app said, the log shows whether it was entitled to say it. A scenario that was not run is not a pass, and a run without its log is not a run.

## 6. Provisional row status

The repository carries `IMPLEMENTATION_LEDGER.md`, which records its own status per
row. I have not re-run any of it; what follows is a reading of the evidence it
claims, not a verification. Treat it as the starting position, not a result.

| Rows | Ledger claims | Tier of that evidence | What is still missing |
|---|---|---|---|
| `S-1`..`S-5` | unit tests, manifest checks | E2, one E2 with real sockets | `auth-required` at E3h: credentials must reach the wire on print |
| `P-1`..`P-4` | exact-byte wire tests | E3s | E3h: bytes actually sent by the app, and job states from a device |
| `I-1`, `I-2` | widget tests, cancel flag | E2 | E3h against `answers-nothing` (scan must finish) |
| `I-3` | synthetic SNMP merge result | E2 with hand-built input | E3h against `healthy` and `no-consumables`; see the OID finding in section 8 |
| `U-3`, `U-4` | widget tests | E2 | E3h against `busy` and `no-formats` |
| `A-1`..`A-6`, `F-1`..`F-4` | compositor unit tests | E2 | E3h print of a composed document; page counts from the device |
| `G-1`, `G-2` | Robolectric-style tests | E2 | E3h on a phone |
| `O-1`..`O-5` | renderer tests | E2 | E3h, and an honest fidelity note per format |
| `R-1`, `R-2` | config and workflow files | E1 | an actual signed build |
| `R-3` | suite counts | E2 aggregate | unchanged |
| `R-4` | procedure written | E0 | the procedure has never been executed |

Summary: no row is above E3s, most are E2, and the rows that matter most for
printing (`P-*`, `I-3`, `U-3`) have never met anything that behaves like a printer.
The ceiling before delivery is E3h. E4 is not a later phase of this work; it needs
a printer and his hands.

## 7. How to record a run

1. Start the scenario: `python -m tolbaprint_sim.cli serve --scenario <key>`.
2. Note the address and credentials printed in the banner.
3. Do the thing on the phone. Screenshot what the app claims.
4. Judge it against `PASS_CRITERIA.md` for that scenario: what it must show, what
   it must not claim, and what fails even when the screen looks fine.
5. Stop the harness with Ctrl-C. It writes a `.jsonl` wire log and a snapshot.
6. Attach the log, the snapshot and the screenshot to the row.

The wire log is the part that cannot be argued with: it records what the app sent,
what the device answered, and whether the device ever accepted a job.

## 8. First finding from building the harness

The app's SNMP reader builds supplies and tray OIDs with one index:

- `1.3.6.1.2.1.43.11.1.1.6.<n>` for `prtMarkerSuppliesDescription`
- `1.3.6.1.2.1.43.8.2.1.18.<n>` for `prtInputName`

RFC 3805 defines both tables with a two-part index:

- `prtMarkerSuppliesEntry INDEX { hrDeviceIndex, prtMarkerSuppliesIndex }`
- `prtInputEntry INDEX { hrDeviceIndex, prtInputIndex }`

So a compliant agent answers `...6.1.1`, not `...6.1`. `prtGeneralEntry`, which the
app also reads, is correctly indexed with one component
(`INDEX { hrDeviceIndex }`), which is why the general strings work and the supplies
do not.

Consequence if the reading is right: on a real printer, supplies and tray levels
come back empty and the app shows unknown forever, however good the merge logic is.
The harness is built to answer only the two-index form, so `healthy` will expose
this the first time the app is pointed at it. This is a reading of the code and the
RFC, not a measurement: it is confirmed the moment the app's SNMP probe runs against
`healthy` and comes back with no supplies.

## 8a. Media sizes: a known gap the simulator now exposes

`media-size-supported` is a `1setOf collection` with `x-dimension`, `y-dimension` and an
optional `name`, in hundredths of a millimetre. That is the PWG registry's syntax
(`1setOf collection`, member attributes `x-dimension` and `y-dimension`, PWG 5100.7)
and the encoding is RFC 8011 section 5.1.17: `begCollection`, `memberAttrName`,
`endCollection`. PWG 5100.7's own example gives A4 as `x-dimension=21000`,
`y-dimension=29700`.

The app's capability extractor reads keywords. A compliant printer's answer therefore
parses to nothing and the code falls back to `media-supported`, which is the coarser
"this size is supported somewhere" list. The simulator now sends the collection form,
because a fake that sends keywords here would let a defect pass on a payload no real
printer sends. The `healthy` scenario's self-test asserts both halves: the collection
arrives intact, and a keyword-only reader finds no sizes in it.

`media-type-supported` is different: `1setOf (keyword | name)`, so keywords are the
correct encoding and the app can read it as it stands.

Consequence for the row: media sizes are not proven until the app parses collections.
Until then the capability screen's size list comes from `media-supported` and must not
be presented as the device's exact sizes.

A fix for this is queued on the build side. When the build is green with it, the
follow-up is fixed in advance so it cannot be fudged: remove the `known_gaps` entry from
`healthy` in `scenarios.py`, regenerate `EXPECTATIONS.md`, re-run `healthy` with the app
against the simulator, and read the wire log for a `Get-Printer-Attributes` answer that
carries the collection and a capability screen showing A4, Letter, Legal, A5 and 4x6
with those exact dimensions. If the sizes do not appear, the fix did not work, the gap
entry stays, and the finding is reported as an unresolved defect rather than a closed
one.

## 8b. Reading a capability wire log, in order

An empty capability screen has the same symptom for five different failures, so the log is
read in this order and each step names its own owner:

1. Is the new Rust code actually in the binary? The `.so` files are tracked in the repo and
   the Gradle build rewrites them, so a build can package the tracked copy instead of the one
   it just compiled, and then the patches look applied while the shipped code is old. The
   build's own claim about this proves nothing. Only the wire shows it: if the
   `Get-Printer-Attributes` request carries `media-size-supported` and the SNMP walk answers
   from the two-index OIDs, the new code is running. If they do not appear, the binary is old
   whatever the build said. This step sits first because it can be wrong even when the build
   is fresh and green.
2. Does the `Get-Printer-Attributes` request carry `media-size-supported`? If not, the
   request-side change did not take and the parser never had anything to parse.
3. If yes, does the response carry the collection? If not, the simulated device is not
   sending it, and that is a simulator problem, not a client one.
4. If yes, does the screen show A4, Letter, Legal, A5 and 4x6 with the right dimensions? If
   not, the parser is wrong.
5. If the request's `requested-attributes` list is shorter than the branch the APK was built
   from declares, the running binary is older than the patch. An old APK fails steps 2 and 4
   identically to a broken one. Do not hardcode the expected count in a check; take it from
   the build branch, because the list has already grown from nine to eleven to thirteen
   across branches and will grow again.

Two other things that look like defects in a capture and are not:

- The discovery probes send their own `Get-Printer-Attributes` with a single requested
  attribute, `printer-name`, as a liveness check. A one-attribute request in the log is a
  probe, not a broken capability read.
- The job path's request is a different list (seven job attributes) and never includes
  capability names. Seeing it is normal.

## 8c. Secure print: two scenarios, expectation pending

`no-secure-print` and `secure-print-rejects` exist because the quiet failure here is worse
than a rejection: the user types a PIN for a confidential document, the app sends the job, the
printer prints it to the open tray, and the user believes it is held.

What the devices do is fixed and covered by the self-test:

- `no-secure-print` does not report `job-password-supported` at all. That is how a real printer
  says it cannot: PWG 5100.11 section 6.4.7 defines the attribute as `integer(0:255)`, the
  maximum unencrypted password length, and a device that does not support the attribute does
  not supply it. There is no `false` value to send.
- Both devices refuse a `Print-Job` that carries a `job-password` with
  `client-error-attributes-or-values-not-supported` (0x040B) and return `job-password` in the
  Unsupported Attributes group with the out-of-band value `unsupported`, which is what RFC 8011
  section 4.1.7 specifies for an unsupported attribute.
- Both accept a `Print-Job` that carries no password. That is deliberate: it is what makes a
  silent retry possible, so the log can show whether the app took the PIN away and sent the
  document anyway.

What the app should do is **not yet decided**, so neither scenario is a pass or a fail. The
expectation-pending block in `EXPECTATIONS.md` says so in the document itself. When the
required behaviour is stated, replace that status and record results.

Reading the log for these two: the thing to look for is a second `Print-Job` after the 0x040B,
carrying the same document with no `job-password`. That second request is the defect, even if
the screen afterwards looks reasonable.

Note that the wire log never contains the PIN. The simulator records only that a password was
present and how many octets it was; the value is redacted in the request description and never
stored in the snapshot.

## 8d. Unsupported attributes: two answers a strict printer can give

`unsupported-attributes-soft` and `unsupported-attributes-hard` are the same device: one
without secure print, hold-until, icons or a web interface. Asked for those four names it
lists them in the Unsupported Attributes group, and the difference is the status it carries.

- `unsupported-attributes-soft` answers 0x0001
  `successful-ok-ignored-or-substituted-attributes`. That is in the success class, so
  everything the device did answer stays valid and the printer stays usable.
- `unsupported-attributes-hard` answers 0x040B
  `client-error-attributes-or-values-not-supported`. The capability read failed as a request;
  the printer is still reachable and its job path still works.

RFC 8011 4.1.7 permits both. The strict form is a real firmware behaviour but I have not
observed it on hardware, so it is modelled as a permitted answer rather than a documented one.

What these two are for: the app asks for `job-password-supported`, `job-hold-until-supported`,
`printer-icons` and `printer-more-info`. Against the earlier simulator those four were simply
missing from every answer, so neither the presence nor the absence path could be exercised.
Now they can.

Known client defect this exposes, reported by the pipeline slice and not yet fixed: the app
gates secure print on zero, on absent and on cleartext, but does not check the advertised
maximum PIN length. A device advertising 4 will be sent a 6-digit PIN.

Which attribute carries that limit, from the spec rather than from memory:

- `job-password-length-supported` (rangeOfInteger(4:1020), PWG 5100.11-2024 section 6.4.4) is
  the minimum and maximum number of **characters**, read against the configured repertoire
  (section 6.4.5). It does not exist in the 2010 version of 5100.11.
- `job-password-supported` (integer(0:255), section 6.4.7) is the maximum unencrypted password
  length in **octets**. The 2024 text calls it "provided for backward compatibility"; the 2010
  text (section 10.3) is where the normative client rule lives: a client "MUST NOT allow an
  unencrypted password greater than the length specified by this attribute".
- Section 6.4.7 also requires the octet limit to be equal to or greater than the character
  upper bound in `job-password-length-supported`.

So a client should read `job-password-length-supported` when it is present and fall back to
`job-password-supported` when it is not. Reading only the second is not wrong for the 2010-era
field, but it misses printers that implement the newer attribute alone, and it conflates octets
with characters for any repertoire wider than ASCII.

The simulator models all five attributes a printer must supply once it supports `job-password`:
`job-password-supported`, `job-password-encryption-supported`, `job-password-length-supported`,
`job-password-repertoire-configured` and `job-password-repertoire-supported` (sections 6.4.3 to
6.4.7), with the octet limit at 8 and the character range at 4 to 8 so the two agree.

The scenario for the over-long PIN is not added yet: it needs the client fix first to be a
meaningful pass criterion, and it will be a device advertising 4, refusing a 6-digit PIN with
0x0409 client-error-request-value-too-long.

## 8e. The allow-list, and the last transport

A scenario can now name exactly what a device answers:

```python
device=_base_device(reports=["color-supported"], color_supported=True)
```

Everything not in the list is not answered. Combined with
`ipp={"unsupported_attributes_status": 0x0001}` those names come back in the Unsupported
Attributes group, which is what a real device does when it cannot answer them. An empty list
is a device that answers no printer attributes at all.

This is the primitive the negative cases needed. Before it, "the printer reports nothing" was
a set of per-scenario fields that had to be kept in step by hand, and a field somebody forgot
to clear would quietly answer. Now the device's answers are a list, and the self-test proves
the list is honoured for every one of the 37 distinct attribute names the model can produce,
not just the ones a scenario happens to use.

Two scenarios exercise it end to end: `reports-colour-only` (one attribute, everything else
unsupported) and `reports-nothing` (no printer attributes at all, everything unsupported,
still reachable). Their pass criteria are the ones that matter for honesty: unknown is not a
default, and "did not answer" is not "does not support".

PJL now answers on the raw port. The app's probe sends one packet containing `@PJL INFO ID`,
`@PJL INFO STATUS` and `@PJL INFO CONFIG` between universal exit language delimiters; the
simulator answers each in PJL's own shape - the command echoed, the value lines, a form feed -
and a scenario can set `"pjl": "raw_only"` for a device that treats those bytes as print data
and never answers. `raw-no-pjl` is that device. Without it the app's PJL path had no fake
behind it at all.

## 9. Open questions I could not settle from the repository

- Does the app's discovery browse mDNS, and should the harness advertise it? Not
  implemented here; discovery is exercised by address only.
- Which community and v3 user the app tries by default, and whether it prompts.
  The harness prints the credentials it accepts; the app's defaults are unread.
- Whether IPPS on 631 with a self-signed certificate is in scope for a test. Not
  built; the TLS path needs a certificate decision first.
- Real LPD daemons differ on how long they take to acknowledge the data file. The
  harness acknowledges promptly and offers a `die_after_data` mode for the case
  where the acknowledgement never comes.

## 10. Transports added for the 18:45 instruction

The app does not only speak IPP. Read from the branch, these are the transports it
uses, and the simulator now covers each one:

| Transport | Where the app uses it | Simulator |
|---|---|---|
| IPP over HTTP | `native/printer_core/src/ipp.rs`, port 631, path `/ipp/print` | `ipp` listener |
| IPPS over TLS | same file, scheme `https` when the hint contains `ipps`/`https`; `allow_self_signed_tls` and the TOFU pin in `RustNetBridge.kt` | `ipps` listener with a shipped self-signed certificate |
| LPD | `net.rs lpd_send`, port 515 hardcoded | `lpd` listener |
| Raw / JetDirect | `net.rs tcp_send`, port 9100 | `raw` listener |
| PJL over raw | `pjl.rs` | the raw listener answers PJL, or refuses it in `raw-no-pjl` |
| SNMP v1/v2c/v3 | `snmp.rs`, port 161 hardcoded | `snmp` agent, USM users |
| mDNS / DNS-SD | `app/src/main/java/.../core/MdnsDiscovery.kt` (NsdManager) and `MdnsParsing.kt` (service types) | `mdns` responder: PTR, SRV, TXT, A for `_ipp._tcp`, `_ipps._tcp`, `_printer._tcp`, `_pdl-datastream._tcp` |
| HTTP web page | `capabilities/http_extractor.rs` | the IPP listener answers `GET /` with a page built from the device's own values |

Three scenarios exist to make the new transports prove something rather than just
answer: `self-signed-tls` (a certificate nobody signed), `mdns-stale-port` (an
advertisement pointing at a closed port) and `out-of-range-values` (a supply above
its capacity, a negative level, a tray over capacity, and a paper size ready in the
tray that the supported list does not contain).

What the mDNS work cannot prove in an emulator: Android's NsdManager inside the
emulator usually cannot see the host's multicast, so a browse there comes up empty
even though the responder answers. Browsing is a phone-on-the-LAN test; the
responder's own record set is proved by the self-test, which queries it the way a
browser does.
