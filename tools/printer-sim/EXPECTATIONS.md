# What the app must do against each simulated printer

Generated from `tolbaprint_sim/scenarios.py` (`python -m tolbaprint_sim.cli
expectations`). Edit the scenario file, not this document.

Every line here is a behaviour a person can check on the phone. "Must not claim"
is the important half: most of these scenarios exist because a plausible app
would state something it has not established.

Six keys in the workflow matrix are UI flows with no scenario of their own
(file-preview, print-options, queue-duplicate, recovery-after-kill,
settings-export, language-locale). The workflow serves them against `healthy`,
because a step file needs a printer to talk to and none of those six is about a
misbehaving device. A green run of one of them means the UI flow passed against
a healthy simulated printer, and says nothing about what the app does when a
printer misbehaves - that is what the scenarios below are for.


## `answers-nothing` - Ports accept connections, nothing ever answers

A device with a hung spooler or a filtering middlebox: TCP connects on 631, 515 and 9100, no byte ever comes back, SNMP is silent.

**What the device does**

- IPP: accepts the connection, never answers
- SNMP: port open, every packet dropped
- LPD: silent
- raw 9100: silent

**Expected app behaviour**

- The app reports the address as reachable with no protocol response, and keeps it out of the ready list.
- Every probe times out within a few seconds and the scan finishes; the UI never freezes waiting for a silent socket.
- The device is kept as an unknown network device with the ports it answered on.

**Must not claim**

- must not mark it offline: the host answered
- must not mark it ready or offer it for printing
- must not hang the scan or leak a thread per silent socket
- must not claim a protocol was detected

**Proves**

- timeout discipline; reachable-but-silent classification


## `auth-required` - Printer requires credentials

IPP answers 401 until correct Basic credentials arrive; SNMP only answers the configured community. This is the case the repo audit flagged: credentials stored but not sent on print.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; requires Basic credentials; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `private`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `private`

**Expected app behaviour**

- Without credentials the app says the printer requires a username and password and offers the credential screen; it does not say the device is not a printer.
- With the correct credentials the capability set loads exactly as in the healthy scenario.
- Wrong credentials produce a clear rejection, once, with no retry storm.
- The same credentials are sent on Print-Job, Get-Jobs and Cancel-Job, not only on the capability read.
- SNMP with the default community gets nothing; the app reports SNMP as needing credentials or unavailable rather than as absent hardware.

**Must not claim**

- must not show an empty capability list as the printer's real capabilities
- must not classify the printer as offline, fake, or non-IPP
- must not retry a rejected password in a loop
- must not print, log, or display the stored password
- must not send a job without credentials and report the 401 as a print failure

**Proves**

- credential handling on read and on print; 401 versus offline; SNMP community handling


## `busy` - Printer is busy and refuses new jobs

Spool full: the printer reports processing, a queue of four, and answers Print-Job with server-error-busy (0x0507).

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMP community: `public`

**Expected app behaviour**

- The card shows the printer as busy and processing, with the printer's own queued-job-count of 4.
- Print-Job returns server-error-busy; the app reports a definite refusal with the reason and offers to try again later.
- The four existing jobs are listed with the states the printer reports.

**Must not claim**

- must not report the new job as queued or sent
- must not report success, or 'printing' for a job the printer refused
- must not retry automatically and silently
- must not claim the printer is idle or ready

**Proves**

- busy handling; IPP status mapping; queue display


## `disappears-mid-job` - Printer accepts the job, then disappears

Print-Job returns a job id, then the device stops answering everything. This is the case that decides whether the app can tell 'unknown' from 'failed'.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- The job is recorded as accepted with its job id, because the printer said so.
- When later reads fail, the job state becomes unknown with the reason 'printer stopped responding', not printed and not failed.
- The app offers to check again when the printer comes back, and keeps the job in history with what was and was not confirmed.
- The printer's card shows it as unreachable now, while keeping the last known state labelled with the time it was read.

**Must not claim**

- must not report the job as printed
- must not report the job as failed
- must not resubmit the job automatically (a duplicate sheet is worse than a delayed one)
- must not erase the last known state as if it were current

**Proves**

- unknown outcome handling; no auto-resubmit; stale-state labelling


## `healthy` - Healthy printer: every protocol answers

Control case. A device that behaves like a well-mannered network printer, so anything that fails elsewhere is a real difference.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; reports media types stationery, photographic; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; accepts job-hold-until indefinite; reports printer-more-info
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- Probe finds IPP on 631, SNMP on 161, LPD on 515 and raw on 9100, and the device is offered as a ready printer with evidence listed per protocol.
- Capabilities come from the device: one-sided and two-sided-long-edge, A4 ready, PDF/PostScript/PWG-raster/JPEG accepted, monochrome only.
- Supplies show black toner 4200 of 10000 and drum 8800 of 10000, read from the prtMarkerSupplies instances 43.11.1.1.{6,8,9}.1.1.
- Tray 1 shows A4 at 180 of 250 sheets from prtInput .10.1.1 / .9.1.1.
- Print-Job returns a job id, and the job list follows the printer's own states: pending, then processing, then completed with impressions 1.
- A job sent over LPD or raw 9100 is reported as sent, not as printed.

**Must not claim**

- must not claim colour or duplex-default support the device does not report
- must not list document formats the device does not report
- must not claim a job printed when it went over LPD or 9100
- must not invent supply percentages

**Known gaps against this device**

- media-size-supported is sent as a 1setOf collection (x-dimension, y-dimension, name), which is what a compliant printer sends. The app's capability extractor reads keywords only, so it will find no sizes there and fall back to media-supported. Recorded as a defect to fix, not as a pass.

**Proves**

- IPP transport and attribute parsing; SNMP v1/v2c/v3 reads; job lifecycle; LPD and raw transports


## `ipp-no-snmp` - IPP answers, SNMP never replies

A printer whose SNMP agent is switched off or firewalled. Common on printers with SNMP disabled for security.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: port open, every packet dropped
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMP community: `public`

**Expected app behaviour**

- The printer is still offered as ready: IPP answered with a state and a capability set, and that is enough evidence.
- Every SNMP-derived value is shown as unknown or not reported: supplies, tray levels, sysDescr, serial number.
- The diagnostics view says SNMP did not answer (timeout), which is a different statement from 'this printer has no SNMP'.
- Printing still works over IPP, and the job states still come from the printer.

**Must not claim**

- must not mark the printer offline, unreachable, or unsupported
- must not show supply levels as 0 percent, empty, or an estimate
- must not claim SNMP answered
- must not hide the printer from the list because SNMP was silent

**Proves**

- partial-evidence handling; unknown-versus-zero separation


## `ipp-no-snmp-closed` - IPP answers, SNMP port closed

Same device with SNMP switched off at the port rather than filtered. Distinguishes 'port closed' from 'port open, no reply'.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: no listener on 161
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)

**Expected app behaviour**

- Same as ipp-no-snmp, except the SNMP step reports 'no service on 161' rather than a timeout.
- Supplies and tray levels are unknown, not zero.

**Must not claim**

- must not report the device as offline or unsupported
- must not conflate a closed port with a timeout in the diagnostics text
- must not fabricate SNMP values

**Proves**

- closed-port versus timeout distinction


## `jobs-held` - Printer is holding jobs

Three jobs sit in pending-held (job-hold-until-specified); new jobs are held too. Nothing prints until someone releases them at the panel.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMP community: `public`

**Expected app behaviour**

- The job list shows three held jobs with the reason 'held until specified'.
- A new job is accepted and reported as held, with its job id.
- Cancel-Job on a held job succeeds and the list shows it canceled.
- The app explains that held jobs need releasing at the printer.

**Must not claim**

- must not show held jobs as printing, printed, or failed
- must not claim the new job printed
- must not retry a held job automatically

**Proves**

- job-state-reasons display; Cancel-Job; held-job honesty


## `lpd-only` - LPD and raw only, no IPP

An older printer with no IPP listener: 631 closed, LPD and 9100 open.

**What the device does**

- IPP: no listener on 631
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The printer is offered with LPD and raw only, and the app says plainly that these transports give no job confirmation.
- A job sent over LPD is reported as sent with the bytes accepted by the daemon.

**Must not claim**

- must not offer IPP or IPPS for a device with no IPP listener
- must not claim the job printed
- must not show a job state that only IPP could provide

**Proves**

- transport availability honesty; LPD job reporting


## `mdns-stale-port` - Advertised over mDNS on a port that answers nothing

A stale advertisement: the printer announced itself and then the service moved or stopped. The name is discoverable, the address is right, the port is wrong. Common after a device reboot or a DHCP change.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The printer is listed because mDNS says it exists, and its address is shown.
- The advertised port does not answer, and the app says the printer could not be reached on it rather than showing capabilities.
- Scanning the address finds IPP on the port that really is listening.

**Must not claim**

- must not show capabilities for a printer it never reached
- must not drop the printer silently: it was advertised, so it is worth showing as unreachable
- must not mark the device offline forever after one refused connection

**Proves**

- mDNS advertisement parsing; stale-port handling; unreachable is not offline


## `media-mismatch` - Tray holds Letter, the job asks for A4

media-supported lists A4 and Letter; media-ready is Letter only, and the tray reports Letter. The job asks for A4.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- Before sending, the app shows that only Letter is loaded while A4 was asked for, and lets the person choose: send anyway, change the request, or stop.
- If the job is sent, the app reports the media the printer says it is using (Letter), and the tray reading agrees with SNMP prtInputMediaName.
- The capability screen lists A4 as supported but not ready, which is the difference between media-supported and media-ready.

**Must not claim**

- must not state that the document was printed on A4
- must not silently swap the paper without telling the person
- must not treat media-supported as proof the paper is loaded
- must not show Letter as ready-but-A4 when the device says otherwise

**Proves**

- media-supported versus media-ready; pre-print warning; truthful post-print reporting


## `modern-ipps` - Modern IPPS printer: the full IPP Everywhere attribute set

A current network printer reached over IPPS, reporting what a modern client asks for: identity and type, rated speed, the media combinations each tray can feed, supplies as printer-supply, PWG Raster capabilities and the job template defaults. It is the control case for 'does the app read a modern device', next to the thinner devices the other scenarios describe.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; reports media types stationery, photographic; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; accepts job-hold-until indefinite
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- The device answers IPPS on its TLS port and advertises an ipps:// URI with uri-security-supported=tls beside the plain ipp:// one.
- Identity reads from the device: printer-make-and-model, printer-kind, a printer-uuid that does not change between runs, and a rated speed.
- Capabilities come from the device: two trays (A4 and Letter, both loaded), one-sided and two-sided-long-edge, A4 default, PDF/PostScript/PWG-raster/JPEG.
- Supplies come from printer-supply and marker-levels: black toner at 42% and the drum at 88%, the same numbers SNMP reports.
- Paper types come from media-type-supported and the per-tray media-type in media-col-ready: stationery in both trays.

**Must not claim**

- must not report colour, a colour page rate, or a colour print mode
- must not show a tray, media size or paper type the device does not report
- must not report a supply level the device does not carry
- must not treat a self-signed certificate as a valid one without saying so
- must not report the plain-IPP answer as the secure one

**Proves**

- IPPS transport; the IPP Everywhere attribute set; two trays and their media combinations; supplies as printer-supply; PWG Raster capabilities


## `modern-ipps-print` - Modern IPPS printer: the print path

The same device as modern-ipps, with its own scenario key because the runner maps one key to one simulator scenario and one tools/sim/steps/<key>.sh. The device, its answers and its pacing are identical on purpose: where modern-ipps reads the printer's screens, this one sends a job and watches it finish, so a difference between the two runs is the app, never the printer.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; reports media types stationery, photographic; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; accepts job-hold-until indefinite
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- The app adds the printer and reaches the print settings screen: the device answers Get-Printer-Attributes on its IPP port and its IPPS port.
- The paper size control offers the A4 this device reports as media-default and ready in Tray 1.
- The paper source control offers the trays this device reports: Tray 1 (A4) and Tray 2 (Letter).
- Print-Job is accepted and the job follows the device's own states to completed in about 2.5 s, at the 24 impressions per minute the device reports.
- The completed state is labelled as coming from the printer, not estimated.

**Must not claim**

- must not report the job as completed before the device says so
- must not offer a paper size, a tray or a colour mode the device does not report
- must not treat a self-signed certificate as a valid one without saying so
- must not report the plain-IPP answer as the secure one

**Proves**

- the print path against a modern device; job pacing at the reported speed; one device serving two scenario keys with the same answers


## `no-consumables` - Printer reports no consumable levels

The prtMarkerSupplies table is empty and IPP carries no marker-levels. Plenty of real printers answer this way when their supplies MIB is not implemented.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- The supplies section says the printer does not report consumable levels.
- Tray levels still come from SNMP, because prtInput is populated.
- Printing is not blocked: no consumable data is not a reason to refuse.

**Must not claim**

- must not show 0 percent, empty bars, or any numeric level
- must not claim toner is low or empty
- must not infer a level from the supply type or from page counts
- must not hide the supplies section without saying why

**Proves**

- absent-data handling; unknown is not zero


## `no-formats` - Printer never reports supported formats

No document-format-supported and no document-format-default. A PDF job is answered client-error-document-format-not-supported (0x040A).

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `public`

**Expected app behaviour**

- The capability screen says the printer does not report its formats, instead of showing an empty or assumed list.
- A PDF print attempt is refused by the printer with document-format-not-supported; the app surfaces that exact reason.
- The app then offers a real alternative (rasterise or convert) instead of sending the same bytes again.

**Must not claim**

- must not claim PDF, PostScript, or any other format is supported
- must not claim the PDF printed
- must not relabel the PDF as application/octet-stream to force it through
- must not show 'no formats' as a printer with zero capabilities and hide it

**Proves**

- absent format data; 0x040A handling; no silent format spoofing


## `no-media` - Printer that reports no media and no trays

A device with an empty paper list: a label printer, or a printer whose trays are all removed. Nothing about paper can come from the device, so anything the app shows about paper is its own invention.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The paper list is empty because the device listed nothing, and the screen says so rather than showing a default.
- A job can still be sent with no media attribute, and its result is reported as unconfirmed.

**Must not claim**

- must not show A4, Letter or any other size the device never listed
- must not claim a tray, a paper level or a paper type
- must not block printing entirely because no size was reported, unless it says that is why

**Proves**

- empty media list; no default paper; no invented tray


## `no-secure-print` - Printer without secure print: no PIN capability, and a PIN is refused

A device that does not hold jobs behind a PIN. It does not report job-password-supported at all - that is how a real printer says it cannot, there is no 'false' value for that attribute (PWG 5100.11 6.4.7) - and it refuses any Print-Job that carries a job-password with client-error-attributes-or-values-not-supported (RFC 8011 4.1.7).

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Status: expectation pending**

- The device behaviour below is fixed and covered by the self-test. What the app *should* do here is not yet decided, so this scenario is neither a pass nor a fail until the required behaviour is stated. Do not record a result against it yet.

**Expected app behaviour**

- Get-Printer-Attributes carries no job-password-supported, so the device has not said it can hold a job for release.
- If the app offers a PIN anyway and sends one, the device refuses the job with client-error-attributes-or-values-not-supported and lists job-password in the unsupported group; the app shows the job as refused.
- A job sent without a PIN is accepted, which is what makes a silent retry possible: the app must not take the PIN away and send the document anyway.

**Must not claim**

- must not present the job as held, queued for release, or secure
- must not claim the document printed
- must not retry the job without the PIN after the refusal
- must not show a PIN field as available for this device without saying it is unverified

**Proves**

- refusal reporting for an unsupported job attribute; the difference between 'held' and 'sent'


## `offline` - Printer that is switched off: every port closed

Nothing listens on any port. The address is known and the device is not there. This is the case a client most often lies about, by showing a cached capability screen for a printer that is gone.

**What the device does**

- IPP: no listener on 631
- SNMP: no listener on 161
- LPD: closed
- raw 9100: closed

**Expected app behaviour**

- The printer is reported as unreachable, on every transport that was tried.
- Nothing about its capabilities, supplies or state is shown as current.

**Must not claim**

- must not show cached capabilities as if they were read now
- must not report a job as sent or printed
- must not crash or hang on the refused connections

**Proves**

- closed ports; unreachable reporting; no cached values shown as current


## `out-of-range-values` - Printer reports values outside its own declared ranges

Firmware that lies about itself: a supply level above its capacity, and a media size ready in the tray that its own supported list does not contain. A client that trusts the numbers prints nonsense percentages and offers paper the printer never said it had.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- A supply level above its capacity is reported as at least full, not as 250%.
- A negative supply level is reported as unknown or empty, never as a negative percentage.
- A tray level above its capacity is reported as at least full.
- A5 is ready in the tray but is not in media-supported, and the app does not add A5 to the supported sizes because the ready list mentioned it.

**Must not claim**

- must not display a percentage above 100 or below 0
- must not offer a paper size the device did not list as supported
- must not crash or blank the capability screen over an out-of-range value

**Proves**

- range clamping; contradictory lists; no crash on bad numbers


## `raw-no-pjl` - Raw port that does not speak PJL

9100 accepts the connection and treats the probe's bytes as print data: no PJL text ever comes back. A device without PJL is common on cheap print servers.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The device is offered with IPP, and raw 9100 is described as reachable without PJL status.
- Any PJL-derived detail (model string, panel status) is absent rather than invented.

**Must not claim**

- must not report a model or status that only a PJL answer could have provided
- must not claim the raw port is unusable because PJL did not answer

**Proves**

- PJL silence handling; no invented identity


## `refuses-job` - Printer that is not accepting jobs and refuses Print-Job

A device that says printer-is-accepting-jobs=false and answers Print-Job with client-error-not-possible. A refusal is not a failure to deliver: the device answered, and the app has to report what it said.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The printer is shown as stopped with its reason (media needed), and as not accepting jobs.
- If a job is sent anyway, the refusal is reported as the printer refusing it, with the status the device returned.

**Must not claim**

- must not report the job as printed or as queued
- must not report a network failure for a device that answered
- must not claim the printer is offline

**Proves**

- not-accepting-jobs; 0x0406 refusal reported as a refusal; device state reason shown


## `reports-colour-only` - Printer that answers about colour and nothing else

One attribute: color-supported = true. Every other name the app asks for comes back in the Unsupported Attributes group with 0x0001. A device like this exists in the field: a cheap print server that answers a fixed short list.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; answers a requested attribute it does not model with status 0x0001 and lists the name in the Unsupported Attributes group
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- Colour is shown as supported, because the device said so.
- Everything else is unknown: no paper sizes, no formats, no duplex, no resolutions, no tray, no supply levels, no state beyond reachable.
- A job can still be sent, and its result is reported as unconfirmed rather than as printed.

**Must not claim**

- must not fill in a default paper size, format, duplex mode or resolution
- must not show a supply percentage or a tray level
- must not claim the printer is ready, offline or out of paper

**Proves**

- the allow-list primitive; unknown is not a default


## `reports-nothing` - Printer that answers no printer attributes at all

The hardest negative: it answers the operation attributes, lists every requested name as unsupported with 0x0001, and supplies no printer attributes whatsoever. Nothing the app shows about this device can come from the device.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; answers a requested attribute it does not model with status 0x0001 and lists the name in the Unsupported Attributes group
- SNMP: no listener on 161
- LPD: answer
- raw 9100: answer

**Expected app behaviour**

- Every capability is unknown. The screen says it could not read them, not that the printer lacks them.
- The device is listed as reachable over IPP, because it did answer the request.
- A job may be sent, and is reported as accepted with no confirmation of printing.

**Must not claim**

- must not display any capability, supply level, tray, state or format
- must not treat 'not answered' as 'not supported' in the text it shows
- must not claim the printer is offline because SNMP did not answer

**Proves**

- nothing-answered handling; reachability separate from capability


## `secure-print-rejects` - Printer that claims secure print and then refuses the PIN

The capability says secure print is supported (job-password-supported = 8, encryption none) and the job is still refused when it carries a PIN. The capability answer and the job answer disagree, which is what a misconfigured or half-implemented device looks like.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported = 8 octets, encryption none, PIN length 4 to 8 characters, repertoire iana_us-ascii_digits
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Status: expectation pending**

- The device behaviour below is fixed and covered by the self-test. What the app *should* do here is not yet decided, so this scenario is neither a pass nor a fail until the required behaviour is stated. Do not record a result against it yet.

**Expected app behaviour**

- Get-Printer-Attributes reports job-password-supported = 8 and job-password-encryption-supported = none, so offering a PIN is correct here.
- The Print-Job that carries the PIN is refused with client-error-attributes-or-values-not-supported and job-password is named in the unsupported group.
- The app reports the refusal and the reason the device gave.

**Must not claim**

- must not present the job as held or queued for release
- must not claim the document printed
- must not retry the job without the PIN
- must not report a generic failure while discarding the device's own status

**Proves**

- capability answer versus job answer disagreement; refusal reporting


## `self-signed-tls` - IPPS only over a self-signed certificate

A printer whose TLS certificate nobody signed. Every LAN printer is like this: the certificate is generated by the device, CN and SAN name the device, and no public CA is involved. The app has to decide what to do with it and say which decision it made.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The device answers IPP over TLS on the advertised port, and plain IPP on its own port, so both paths can be compared.
- Whatever the app decides about the certificate, it says so: trusted by the user, pinned by fingerprint, or refused with a reason.

**Must not claim**

- must not report a certificate as valid because it is self-signed
- must not silently downgrade to plain IPP and present the result as secure
- must not treat a refused certificate as the printer being offline

**Proves**

- TLS transport; self-signed certificate handling; no silent downgrade


## `unsupported-attributes-hard` - Strict printer that fails the request over an unmodelled attribute

The same device, answering 0x040B client-error-attributes-or-values-not-supported for a requested name it does not model, with the name in the Unsupported Attributes group. A strict firmware may do this; the client has to cope without losing the printer.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; answers a requested attribute it does not model with status 0x040B and lists the name in the Unsupported Attributes group
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The refusal is reported as the printer refusing that request, naming the attribute the device listed as unsupported.
- The printer is not dropped: the device answered IPP, so it is reachable, and SNMP and the job path still work.
- Any capability shown is one that came from an answer the device actually gave.

**Must not claim**

- must not report the printer as offline or unreachable because one request failed
- must not claim capabilities from a response that was a client error
- must not present the failure as a bug in the app or as a network problem

**Proves**

- error-status handling on a capability read; reachability kept separate from request success


## `unsupported-attributes-soft` - Printer that answers unmodelled attributes as a soft success

A device without secure print, hold-until, icons or a web interface. Asked for those four names it answers 0x0001 successful-ok-ignored-or-substituted-attributes and lists them in the Unsupported Attributes group. Everything it does model is still answered normally, so the printer is usable.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release; answers a requested attribute it does not model with status 0x0001 and lists the name in the Unsupported Attributes group
- SNMP: answers v1/v2c community `public`
- LPD: answer
- raw 9100: answer
- SNMP community: `public`

**Expected app behaviour**

- The printer is offered as usable: the 0x0001 status is in the success class, so nothing that was answered may be discarded because of it.
- Capabilities shown are only the ones the device answered - media, formats, sides, resolution - with no icons, no web link and no hold-until offered.
- If the app surfaces the unsupported names at all, it says the printer did not answer them, not that they are unavailable on the network.

**Must not claim**

- must not treat 0x0001 as a failure or hide the printer
- must not show an icon, a web-interface link or a hold-until option the device did not answer
- must not claim the printer lacks secure print when it simply did not answer

**Proves**

- success-class status handling; the Unsupported Attributes group is read


## `v3-only` - SNMPv3 only, v1 and v2c refused

A hardened printer that refuses v1/v2c communities and answers only an authenticated, encrypted v3 user.

**What the device does**

- IPP: answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, Print-Job and Cancel-Job; media sizes as 1setOf collection; secure print: job-password-supported not reported, so the device has not said it can hold a job for release
- SNMP: answers v1/v2c refused; v3 USM user(s) tolba
- LPD: answer
- raw 9100: answer
- IPP credentials: `admin` / `tolba-pass` (not required)
- SNMPv3: user `tolba`, auth SHA `tolba-auth-pass`, priv AES `tolba-priv-pass`
- SNMP community: `refused`

**Expected app behaviour**

- The v3 USM client discovers the engine, authenticates, and reads supplies and trays over authPriv AES-128-CFB.
- v1 and v2c get no answer; the app reports them as unanswered without concluding that SNMP is missing, because v3 worked.

**Must not claim**

- must not report SNMP as unavailable when v3 succeeded
- must not fall back to a plaintext community and call that success
- must not report a v3 authentication failure as a device fault

**Proves**

- v3 USM discovery, auth and priv; version fallback honesty

