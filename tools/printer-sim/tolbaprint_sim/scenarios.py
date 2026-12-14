"""Scenario definitions: what each simulated printer does, and what the app
must and must not do when it meets it.

The `expected` and `must_not` lists are the contract the test plan refers to.
They are written as behaviours a person could check on the phone, not as
implementation notes.
"""

from . import printer_model as pm
from . import vendors as _vendors
from .printer_model import A4, A5, LETTER, LEGAL, FORMAT_PDF, FORMAT_PS, FORMAT_PWG, \
    FORMAT_JPEG, FORMAT_OCTET, Supply, Tray

DEFAULT_COMMUNITY = "public"
DEFAULT_V3_USER = "tolba"
DEFAULT_V3_AUTH = "tolba-auth-pass"
DEFAULT_V3_PRIV = "tolba-priv-pass"
DEFAULT_IPP_USER = "admin"
DEFAULT_IPP_PASSWORD = "tolba-pass"


def _supplies(black=4200, black_max=10000, drum=8800, drum_max=10000):
    return [
        Supply("Black toner", "toner", level=black, max_capacity=black_max,
               unit="impressions"),
        Supply("Drum unit", "drum", level=drum, max_capacity=drum_max, unit="impressions"),
    ]


def _tray(media=A4, level=180, capacity=250, index=1, name="Tray 1"):
    return [Tray(index, name, media, level=level, max_capacity=capacity)]


def _base_device(**overrides):
    device = dict(
        name="TolbaPrint Lab LP-100",
        make_model="TolbaPrint Lab LP-100",
        serial="SIM-000001",
        location="Test bench",
        info="Simulated device for TolbaPrint testing",
        media_supported=[A4, LETTER, LEGAL],
        media_ready=[A4],
        media_default=A4,
        media_source_supported=["auto", "tray-1"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        color_supported=False,
        formats_supported=[FORMAT_PDF, FORMAT_PS, FORMAT_PWG, FORMAT_JPEG, FORMAT_OCTET],
        format_default=FORMAT_PDF,
        supplies=_supplies(),
        trays=_tray(),
        state="idle",
        state_reasons=["none"],
        accepting_jobs=True,
        queued_jobs=0,
    )
    device.update(overrides)
    return device


SCENARIOS = {}


def scenario(key, **spec):
    spec["key"] = key
    SCENARIOS[key] = spec
    return spec


# ---------------------------------------------------------------------------
# 0. Healthy control device
# ---------------------------------------------------------------------------
scenario(
    "healthy",
    title="Healthy printer: every protocol answers",
    intent="Control case. A device that behaves like a well-mannered network "
           "printer, so anything that fails elsewhere is a real difference.",
    device=_base_device(media_types=["stationery", "photographic"],
                        job_hold_until_supported=["indefinite"],
                        printer_more_info="http://127.0.0.1:631/"),
    policy={"complete_after": 1.5, "complete_jobs": True, "impressions": 1, "sheets": 1},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={
        "ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
        "snmp_community": DEFAULT_COMMUNITY,
        "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
        "lpd_queue": "lp",
    },
    expected=[
        "Probe finds IPP on 631, SNMP on 161, LPD on 515 and raw on 9100, and the "
        "device is offered as a ready printer with evidence listed per protocol.",
        "Capabilities come from the device: one-sided and two-sided-long-edge, A4 ready, "
        "PDF/PostScript/PWG-raster/JPEG accepted, monochrome only.",
        "Supplies show black toner 4200 of 10000 and drum 8800 of 10000, read from the "
        "prtMarkerSupplies instances 43.11.1.1.{6,8,9}.1.1.",
        "Tray 1 shows A4 at 180 of 250 sheets from prtInput .10.1.1 / .9.1.1.",
        "Print-Job returns a job id, and the job list follows the printer's own states: "
        "pending, then processing, then completed with impressions 1.",
        "A job sent over LPD or raw 9100 is reported as sent, not as printed.",
    ],
    must_not=[
        "must not claim colour or duplex-default support the device does not report",
        "must not list document formats the device does not report",
        "must not claim a job printed when it went over LPD or 9100",
        "must not invent supply percentages",
    ],
    known_gaps=[
        "media-size-supported is sent as a 1setOf collection (x-dimension, y-dimension, "
        "name), which is what a compliant printer sends. The app's capability extractor "
        "reads keywords only, so it will find no sizes there and fall back to "
        "media-supported. Recorded as a defect to fix, not as a pass.",
    ],
    proves=["IPP transport and attribute parsing", "SNMP v1/v2c/v3 reads",
            "job lifecycle", "LPD and raw transports"],
)

# ---------------------------------------------------------------------------
# 1. IPP answers, SNMP does not
# ---------------------------------------------------------------------------
scenario(
    "ipp-no-snmp",
    title="IPP answers, SNMP never replies",
    intent="A printer whose SNMP agent is switched off or firewalled. Common on "
           "printers with SNMP disabled for security.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "silent", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The printer is still offered as ready: IPP answered with a state and a "
        "capability set, and that is enough evidence.",
        "Every SNMP-derived value is shown as unknown or not reported: supplies, tray "
        "levels, sysDescr, serial number.",
        "The diagnostics view says SNMP did not answer (timeout), which is a different "
        "statement from 'this printer has no SNMP'.",
        "Printing still works over IPP, and the job states still come from the printer.",
    ],
    must_not=[
        "must not mark the printer offline, unreachable, or unsupported",
        "must not show supply levels as 0 percent, empty, or an estimate",
        "must not claim SNMP answered",
        "must not hide the printer from the list because SNMP was silent",
    ],
    proves=["partial-evidence handling", "unknown-versus-zero separation"],
)

scenario(
    "ipp-no-snmp-closed",
    title="IPP answers, SNMP port closed",
    intent="Same device with SNMP switched off at the port rather than filtered. "
           "Distinguishes 'port closed' from 'port open, no reply'.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "closed", "communities": (), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": None, "snmp_v3": None, "lpd_queue": "lp"},
    expected=[
        "Same as ipp-no-snmp, except the SNMP step reports 'no service on 161' "
        "rather than a timeout.",
        "Supplies and tray levels are unknown, not zero.",
    ],
    must_not=[
        "must not report the device as offline or unsupported",
        "must not conflate a closed port with a timeout in the diagnostics text",
        "must not fabricate SNMP values",
    ],
    proves=["closed-port versus timeout distinction"],
)

# ---------------------------------------------------------------------------
# 2. Credentials rejected
# ---------------------------------------------------------------------------
scenario(
    "auth-required",
    title="Printer requires credentials",
    intent="IPP answers 401 until correct Basic credentials arrive; SNMP only "
           "answers the configured community. This is the case the repo audit "
           "flagged: credentials stored but not sent on print.",
    device=_base_device(requires_auth=True),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "auth": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD)},
    snmp={"mode": "answer", "communities": ("private",),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV, "require_auth": True},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "required"),
                 "snmp_community": "private", "snmp_v3": (DEFAULT_V3_USER,
                                                          DEFAULT_V3_AUTH,
                                                          DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "Without credentials the app says the printer requires a username and password "
        "and offers the credential screen; it does not say the device is not a printer.",
        "With the correct credentials the capability set loads exactly as in the healthy "
        "scenario.",
        "Wrong credentials produce a clear rejection, once, with no retry storm.",
        "The same credentials are sent on Print-Job, Get-Jobs and Cancel-Job, not only on "
        "the capability read.",
        "SNMP with the default community gets nothing; the app reports SNMP as needing "
        "credentials or unavailable rather than as absent hardware.",
    ],
    must_not=[
        "must not show an empty capability list as the printer's real capabilities",
        "must not classify the printer as offline, fake, or non-IPP",
        "must not retry a rejected password in a loop",
        "must not print, log, or display the stored password",
        "must not send a job without credentials and report the 401 as a print failure",
    ],
    proves=["credential handling on read and on print", "401 versus offline",
            "SNMP community handling"],
)

# ---------------------------------------------------------------------------
# 3. Busy
# ---------------------------------------------------------------------------
scenario(
    "busy",
    title="Printer is busy and refuses new jobs",
    intent="Spool full: the printer reports processing, a queue of four, and answers "
           "Print-Job with server-error-busy (0x0507).",
    device=_base_device(state="processing", state_reasons=["job-printing"],
                        queued_jobs=4),
    policy={"print_job_status": 0x0507, "complete_after": None,
            "initial_jobs": [
                {"id": 11, "name": "invoice.pdf", "state": 5, "reasons": ["job-printing"]},
                {"id": 12, "name": "report.pdf", "state": 3, "reasons": ["none"]},
                {"id": 13, "name": "labels.pdf", "state": 3, "reasons": ["none"]},
                {"id": 14, "name": "photo.jpg", "state": 3, "reasons": ["none"]},
            ]},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The card shows the printer as busy and processing, with the printer's own "
        "queued-job-count of 4.",
        "Print-Job returns server-error-busy; the app reports a definite refusal with the "
        "reason and offers to try again later.",
        "The four existing jobs are listed with the states the printer reports.",
    ],
    must_not=[
        "must not report the new job as queued or sent",
        "must not report success, or 'printing' for a job the printer refused",
        "must not retry automatically and silently",
        "must not claim the printer is idle or ready",
    ],
    proves=["busy handling", "IPP status mapping", "queue display"],
)

# ---------------------------------------------------------------------------
# 4. Jobs held
# ---------------------------------------------------------------------------
scenario(
    "jobs-held",
    title="Printer is holding jobs",
    intent="Three jobs sit in pending-held (job-hold-until-specified); new jobs are "
           "held too. Nothing prints until someone releases them at the panel.",
    device=_base_device(state="idle", state_reasons=["none"], queued_jobs=3),
    policy={"hold_new_jobs": True, "complete_after": None,
            "initial_jobs": [
                {"id": 21, "name": "held-a.pdf", "state": 4,
                 "reasons": ["job-hold-until-specified"]},
                {"id": 22, "name": "held-b.pdf", "state": 4,
                 "reasons": ["job-hold-until-specified"]},
                {"id": 23, "name": "held-c.pdf", "state": 4,
                 "reasons": ["job-hold-until-specified"]},
            ]},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The job list shows three held jobs with the reason 'held until specified'.",
        "A new job is accepted and reported as held, with its job id.",
        "Cancel-Job on a held job succeeds and the list shows it canceled.",
        "The app explains that held jobs need releasing at the printer.",
    ],
    must_not=[
        "must not show held jobs as printing, printed, or failed",
        "must not claim the new job printed",
        "must not retry a held job automatically",
    ],
    proves=["job-state-reasons display", "Cancel-Job", "held-job honesty"],
)

# Arrival hold: the app owns the hold. The IPP backend is unavailable until recovery.
scenario(
    "arrival-hold-offline",
    title="Arrival condition fires while the print backend is unavailable",
    intent="The IPP recorder stays reachable and returns HTTP 503 instead of letting a "
           "request reach the print backend during the controlled outage.",
    device=_base_device(),
    policy={},
    ipp={"mode": "answer", "arrival_link": True},
    snmp={"mode": "closed"},
    lpd={"mode": "closed"},
    raw={"mode": "closed"},
    credentials={"ipp": None, "snmp_community": None, "snmp_v3": None, "lpd_queue": None},
    expected=["No Print-Job before or during the outage; exactly one after a fresh condition signal."],
    must_not=["Treat a rejected Print-Job attempt as evidence that the job stayed held."],
    proves=["Wire witness when paired with a real app driver; the fixture alone proves no app behavior."],
)

# ---------------------------------------------------------------------------
# Arrival hold, second half: the backend comes back and the first Print-Job goes out once.
scenario(
    "arrival-hold-recovered",
    title="Arrival hold releases after recovery, and sends exactly once",
    intent="The recorder stays reachable through an outage and a recovery, then a fresh condition "
           "signal sends one Print-Job. Recovery alone must send nothing.",
    device=_base_device(),
    policy={},
    ipp={"mode": "answer", "arrival_link": True},
    snmp={"mode": "closed"},
    lpd={"mode": "closed"},
    raw={"mode": "closed"},
    credentials={"ipp": None, "snmp_community": None, "snmp_v3": None, "lpd_queue": None},
    expected=["No Print-Job during the outage or on recovery alone; exactly one after a fresh "
              "condition signal; the device accepts it once and nothing follows on a later pump."],
    must_not=["Treat recovery as a condition signal.",
              "Count a rejected attempt as a send."],
    proves=["Wire witness when paired with a real app driver; the fixture alone proves no app "
            "behavior."],
)

# The owner's repeated-send gate: the same file, the same settings, three submissions.
scenario(
    "repeat-print",
    title="The same document sent three times with a copy count and the same settings",
    intent="Three sequential submissions of one file at copies=2. The printer's own Print-Job "
           "count must rise by exactly one per submission, and its own sheet and impression "
           "counters are read after each round.",
    device=_base_device(),
    policy={"complete_after": 1.0, "complete_jobs": True, "impressions": 1, "sheets": 1},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "closed"},
    raw={"mode": "closed"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None, "lpd_queue": None},
    expected=["One Print-Job per submission carrying copies=2, which is the shape this fixture "
              "advertises support for (copies-supported 1..99). Against this fixture a per-copy "
              "split is recorded as blocked for a human read, not as a failure, because the same "
              "split is correct against a printer that reports no support for copies.",
              "The printer's sheet and impression totals agree across the three rounds."],
    must_not=["Count the app's history as evidence that the printer received a job."],
    proves=["Repeated submission against a real device; run on the finished build only."],
)

# ---------------------------------------------------------------------------
# 5. No consumable levels at all
# ---------------------------------------------------------------------------
scenario(
    "no-consumables",
    title="Printer reports no consumable levels",
    intent="The prtMarkerSupplies table is empty and IPP carries no marker-levels. "
           "Plenty of real printers answer this way when their supplies MIB is not "
           "implemented.",
    device=_base_device(supplies=[], marker_levels_known=False),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY,
                 "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "The supplies section says the printer does not report consumable levels.",
        "Tray levels still come from SNMP, because prtInput is populated.",
        "Printing is not blocked: no consumable data is not a reason to refuse.",
    ],
    must_not=[
        "must not show 0 percent, empty bars, or any numeric level",
        "must not claim toner is low or empty",
        "must not infer a level from the supply type or from page counts",
        "must not hide the supplies section without saying why",
    ],
    proves=["absent-data handling", "unknown is not zero"],
)

# ---------------------------------------------------------------------------
# 6. Tray holds different paper than requested
# ---------------------------------------------------------------------------
scenario(
    "media-mismatch",
    title="Tray holds Letter, the job asks for A4",
    intent="media-supported lists A4 and Letter; media-ready is Letter only, and the "
           "tray reports Letter. The job asks for A4.",
    device=_base_device(media_ready=[LETTER], media_default=LETTER,
                        trays=_tray(media=LETTER)),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY,
                 "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "Before sending, the app shows that only Letter is loaded while A4 was asked for, "
        "and lets the person choose: send anyway, change the request, or stop.",
        "If the job is sent, the app reports the media the printer says it is using "
        "(Letter), and the tray reading agrees with SNMP prtInputMediaName.",
        "The capability screen lists A4 as supported but not ready, which is the "
        "difference between media-supported and media-ready.",
    ],
    must_not=[
        "must not state that the document was printed on A4",
        "must not silently swap the paper without telling the person",
        "must not treat media-supported as proof the paper is loaded",
        "must not show Letter as ready-but-A4 when the device says otherwise",
    ],
    proves=["media-supported versus media-ready", "pre-print warning",
            "truthful post-print reporting"],
)

# ---------------------------------------------------------------------------
# 7. Printer disappears mid-job
# ---------------------------------------------------------------------------
scenario(
    "disappears-mid-job",
    title="Printer accepts the job, then disappears",
    intent="Print-Job returns a job id, then the device stops answering everything. "
           "This is the case that decides whether the app can tell 'unknown' from "
           "'failed'.",
    device=_base_device(),
    policy={"complete_after": None, "disappear_after_jobs": 1},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY,
                 "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "The job is recorded as accepted with its job id, because the printer said so.",
        "When later reads fail, the job state becomes unknown with the reason 'printer "
        "stopped responding', not printed and not failed.",
        "The app offers to check again when the printer comes back, and keeps the job "
        "in history with what was and was not confirmed.",
        "The printer's card shows it as unreachable now, while keeping the last known "
        "state labelled with the time it was read.",
    ],
    must_not=[
        "must not report the job as printed",
        "must not report the job as failed",
        "must not resubmit the job automatically (a duplicate sheet is worse than a "
        "delayed one)",
        "must not erase the last known state as if it were current",
    ],
    proves=["unknown outcome handling", "no auto-resubmit", "stale-state labelling"],
)

# ---------------------------------------------------------------------------
# 8. Printer never reports formats
# ---------------------------------------------------------------------------
scenario(
    "no-formats",
    title="Printer never reports supported formats",
    intent="No document-format-supported and no document-format-default. A PDF job is "
           "answered client-error-document-format-not-supported (0x040A).",
    device=_base_device(formats_supported=None, format_default=None),
    policy={"complete_after": 1.5, "reject_formats": [FORMAT_PDF]},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": DEFAULT_COMMUNITY,
                 "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "The capability screen says the printer does not report its formats, instead of "
        "showing an empty or assumed list.",
        "A PDF print attempt is refused by the printer with document-format-not-supported; "
        "the app surfaces that exact reason.",
        "The app then offers a real alternative (rasterise or convert) instead of sending "
        "the same bytes again.",
    ],
    must_not=[
        "must not claim PDF, PostScript, or any other format is supported",
        "must not claim the PDF printed",
        "must not relabel the PDF as application/octet-stream to force it through",
        "must not show 'no formats' as a printer with zero capabilities and hide it",
    ],
    proves=["absent format data", "0x040A handling", "no silent format spoofing"],
)

# ---------------------------------------------------------------------------
# 9. Reachable, answers nothing
# ---------------------------------------------------------------------------
scenario(
    "answers-nothing",
    title="Ports accept connections, nothing ever answers",
    intent="A device with a hung spooler or a filtering middlebox: TCP connects on "
           "631, 515 and 9100, no byte ever comes back, SNMP is silent.",
    device=_base_device(),
    policy={"complete_after": None},
    ipp={"mode": "silent"},
    snmp={"mode": "silent", "communities": (), "users": ()},
    lpd={"mode": "silent"},
    raw={"mode": "silent"},
    credentials={"ipp": None, "snmp_community": None, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The app reports the address as reachable with no protocol response, and keeps "
        "it out of the ready list.",
        "Every probe times out within a few seconds and the scan finishes; the UI never "
        "freezes waiting for a silent socket.",
        "The device is kept as an unknown network device with the ports it answered on.",
    ],
    must_not=[
        "must not mark it offline: the host answered",
        "must not mark it ready or offer it for printing",
        "must not hang the scan or leak a thread per silent socket",
        "must not claim a protocol was detected",
    ],
    proves=["timeout discipline", "reachable-but-silent classification"],
)

# ---------------------------------------------------------------------------
# Takes the job, never acknowledges the end of it
# ---------------------------------------------------------------------------
# Derived from the healthy device rather than spelled out, because this registry
# requires every listener and the credentials block to be named; a spec that names
# only LPD raises on the first missing key. Everything except LPD is the healthy
# device on purpose: the fault under test is the lost acknowledgement, and a
# second fault in the same scenario would make its failure ambiguous.
_lpd_ack_spec = dict(SCENARIOS["healthy"])
_lpd_ack_spec.update(
    key="lpd-drops-final-ack",
    title="LPD takes the data file and closes without the final acknowledgement",
    intent="A daemon that received the whole data file and then went away, or a middlebox that "
           "drops the last byte: the job may already be printing, so the app must not report a "
           "clean failure and must not retry on its own.",
    # complete_after=None is the Rust lane's value and it is correct: Device only
    # starts its completion thread when this is not None (device.py:109), so the
    # device has no pacing at all and a job stays pending for as long as anyone
    # asks. "disappears-mid-job" uses the same value for the same reason.
    policy={"complete_after": None},
    lpd={"mode": "die_after_data"},
    expected=[
        "The app reports the send as uncertain, not as failed: the daemon took the data file.",
        "The retry gate does not answer Clear for it, so the job is never resent automatically.",
        "The UI says the job may have printed rather than that it did not.",
    ],
    must_not=[
        "must not report a clean failure for a job whose data file was received",
        "must not auto-retry or turn the job into per-copy repeats",
        "must not claim the page printed",
    ],
    proves=["uncertain outcome on a lost final ack", "no duplicate send after a lost ack"],
)
SCENARIOS["lpd-drops-final-ack"] = _lpd_ack_spec

# ---------------------------------------------------------------------------
# A power cut during a long job
# ---------------------------------------------------------------------------
_power_cut = dict(SCENARIOS["healthy"])
_power_cut.update(
    key="power-cut-mid-job",
    title="The device disappears while a six-page job is printing",
    intent="A printer that takes a job, starts it, and then loses power: the app has "
           "accepted a job whose fate it cannot know. Six impressions, and the device "
           "stops answering 1.5 s after accepting - after the job has moved to "
           "processing and before it can complete.",
    # The job moves to processing (job-state 5) 1 s after acceptance and would
    # complete at 2 s; the device vanishes 1.5 s after accepting, so it goes away
    # with the job in processing: started, not finished, and not merely accepted.
    policy={"complete_after": 1.0, "complete_jobs": True, "impressions": 6, "sheets": 6,
            "disappear_after_jobs": 1, "disappear_after_seconds": 1.5},
    # A printer that is printing reports printer-state=processing while it works.
    # Without this the device would answer "idle" right up to the moment it dies,
    # which no real printer does and which would hide the case under test.
    state_machine=True,
    expected=[
        "the job is accepted and moves to processing before the device goes away",
        "the app reports the outcome as uncertain rather than printed or failed",
        "the page count it shows does not exceed what the device reported",
        "when the device is asked again, the app treats it as gone rather than retrying "
        "into a closed port forever",
    ],
    must_not=[
        "must not claim six pages printed when the device never reported them",
        "must not report a clean failure for a job the device had already started",
        "must not retry the whole six-page job on its own",
        "must not hang with no timeout when the device stops answering",
    ],
    proves=["uncertainty after a device disappears mid-job",
            "no page count invented after the device went away"],
)
SCENARIOS["power-cut-mid-job"] = _power_cut

# ---------------------------------------------------------------------------
# A RAW-only printer: no IPP, no LPD, just 9100
# ---------------------------------------------------------------------------
_raw_only = dict(SCENARIOS["healthy"])
_raw_only.update(
    key="raw-only",
    title="A RAW-only printer: 9100 answers, IPP and LPD are closed",
    intent="A device that only speaks RAW on 9100 and PJL on the same port. Nothing it "
           "says is IPP, so anything the app reports about its attributes, its state or "
           "its supplies has to come from PJL or be admitted as unknown. This is the "
           "printer the second half of 38.22 needs, and the one a shop's cheap device "
           "often is.",
    ipp={"mode": "closed"},
    lpd={"mode": "closed"},
    raw={"mode": "answer", "pjl": "answer"},
    expected=[
        "a RAW job to this device is reported as sent, with no printer attributes claimed",
        "PJL answers are used for identity and status, and nothing beyond them is invented",
        "the app does not report a job state it could not have learned from this device",
    ],
    must_not=[
        "must not report IPP attributes for a device that never answered IPP",
        "must not claim a job completed when 9100 cannot report completion",
        "must not treat a closed 631 as a network failure when 9100 answered",
    ],
    proves=["RAW-only handling", "no invented printer evidence without IPP"],
)
SCENARIOS["raw-only"] = _raw_only

# ---------------------------------------------------------------------------
# Extras that the v3 work and the LPD-only path need
# ---------------------------------------------------------------------------
scenario(
    "v3-only",
    title="SNMPv3 only, v1 and v2c refused",
    intent="A hardened printer that refuses v1/v2c communities and answers only an "
           "authenticated, encrypted v3 user.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV, "require_auth": True},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
                 "snmp_community": "refused", "snmp_v3": (DEFAULT_V3_USER,
                                                          DEFAULT_V3_AUTH,
                                                          DEFAULT_V3_PRIV),
                 "lpd_queue": "lp"},
    expected=[
        "The v3 USM client discovers the engine, authenticates, and reads supplies and "
        "trays over authPriv AES-128-CFB.",
        "v1 and v2c get no answer; the app reports them as unanswered without concluding "
        "that SNMP is missing, because v3 worked.",
    ],
    must_not=[
        "must not report SNMP as unavailable when v3 succeeded",
        "must not fall back to a plaintext community and call that success",
        "must not report a v3 authentication failure as a device fault",
    ],
    proves=["v3 USM discovery, auth and priv", "version fallback honesty"],
)

scenario(
    "lpd-only",
    title="LPD and raw only, no IPP",
    intent="An older printer with no IPP listener: 631 closed, LPD and 9100 open.",
    device=_base_device(),
    policy={"complete_after": None},
    ipp={"mode": "closed"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The printer is offered with LPD and raw only, and the app says plainly that "
        "these transports give no job confirmation.",
        "A job sent over LPD is reported as sent with the bytes accepted by the daemon.",
    ],
    must_not=[
        "must not offer IPP or IPPS for a device with no IPP listener",
        "must not claim the job printed",
        "must not show a job state that only IPP could provide",
    ],
    proves=["transport availability honesty", "LPD job reporting"],
)



# ---------------------------------------------------------------------------
# 13/14. Secure print: a device that cannot hold a job behind a PIN, and one
# that says it can and then refuses.
#
# Status: expectation pending. The device behaviour below is fixed and tested.
# What the app SHOULD do when a PIN cannot be honoured has not been decided by
# the pipeline owner yet, so these two scenarios must not be recorded as a pass
# or a fail until that is stated. See TESTPLAN.md section 8c.
# ---------------------------------------------------------------------------
scenario(
    "no-secure-print",
    title="Printer without secure print: no PIN capability, and a PIN is refused",
    intent="A device that does not hold jobs behind a PIN. It does not report "
           "job-password-supported at all - that is how a real printer says it cannot, "
           "there is no 'false' value for that attribute (PWG 5100.11 6.4.7) - and it "
           "refuses any Print-Job that carries a job-password with "
           "client-error-attributes-or-values-not-supported (RFC 8011 4.1.7).",
    device=_base_device(job_password_supported=None),
    policy={"complete_after": None, "reject_job_password": True},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expectation_status="pending",
    expected=[
        "Get-Printer-Attributes carries no job-password-supported, so the device has "
        "not said it can hold a job for release.",
        "If the app offers a PIN anyway and sends one, the device refuses the job with "
        "client-error-attributes-or-values-not-supported and lists job-password in the "
        "unsupported group; the app shows the job as refused.",
        "A job sent without a PIN is accepted, which is what makes a silent retry "
        "possible: the app must not take the PIN away and send the document anyway.",
    ],
    must_not=[
        "must not present the job as held, queued for release, or secure",
        "must not claim the document printed",
        "must not retry the job without the PIN after the refusal",
        "must not show a PIN field as available for this device without saying it is "
        "unverified",
    ],
    proves=["refusal reporting for an unsupported job attribute",
            "the difference between 'held' and 'sent'"],
)

scenario(
    "secure-print-rejects",
    title="Printer that claims secure print and then refuses the PIN",
    intent="The capability says secure print is supported (job-password-supported = 8, "
           "encryption none) and the job is still refused when it carries a PIN. The "
           "capability answer and the job answer disagree, which is what a misconfigured "
           "or half-implemented device looks like.",
    device=_base_device(job_password_supported=8),
    policy={"complete_after": None, "reject_job_password": True},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expectation_status="pending",
    expected=[
        "Get-Printer-Attributes reports job-password-supported = 8 and "
        "job-password-encryption-supported = none, so offering a PIN is correct here.",
        "The Print-Job that carries the PIN is refused with "
        "client-error-attributes-or-values-not-supported and job-password is named in "
        "the unsupported group.",
        "The app reports the refusal and the reason the device gave.",
    ],
    must_not=[
        "must not present the job as held or queued for release",
        "must not claim the document printed",
        "must not retry the job without the PIN",
        "must not report a generic failure while discarding the device's own status",
    ],
    proves=["capability answer versus job answer disagreement",
            "refusal reporting"],
)



# ---------------------------------------------------------------------------
# 15/16. Unsupported attributes: the two answers a strict printer can give to a
# requested name it does not model.
#
# RFC 8011 4.1.7 lets a Printer answer with the Unsupported Attributes group and
# either 0x0001 (success class: the operation worked, some attributes were not
# answered) or 0x040B (client error: the request named something it cannot do).
# The strict form is permitted by the specification; I have not seen it on real
# hardware, and these two scenarios exist so the client is ready for either.
# ---------------------------------------------------------------------------
scenario(
    "unsupported-attributes-soft",
    title="Printer that answers unmodelled attributes as a soft success",
    intent="A device without secure print, hold-until, icons or a web interface. Asked "
           "for those four names it answers 0x0001 "
           "successful-ok-ignored-or-substituted-attributes and lists them in the "
           "Unsupported Attributes group. Everything it does model is still answered "
           "normally, so the printer is usable.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "unsupported_attributes_status": 0x0001},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The printer is offered as usable: the 0x0001 status is in the success class, "
        "so nothing that was answered may be discarded because of it.",
        "Capabilities shown are only the ones the device answered - media, formats, "
        "sides, resolution - with no icons, no web link and no hold-until offered.",
        "If the app surfaces the unsupported names at all, it says the printer did not "
        "answer them, not that they are unavailable on the network.",
    ],
    must_not=[
        "must not treat 0x0001 as a failure or hide the printer",
        "must not show an icon, a web-interface link or a hold-until option the device "
        "did not answer",
        "must not claim the printer lacks secure print when it simply did not answer",
    ],
    proves=["success-class status handling", "the Unsupported Attributes group is read"],
)

scenario(
    "unsupported-attributes-hard",
    title="Strict printer that fails the request over an unmodelled attribute",
    intent="The same device, answering 0x040B "
           "client-error-attributes-or-values-not-supported for a requested name it "
           "does not model, with the name in the Unsupported Attributes group. A strict "
           "firmware may do this; the client has to cope without losing the printer.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "unsupported_attributes_status": 0x040B},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The refusal is reported as the printer refusing that request, naming the "
        "attribute the device listed as unsupported.",
        "The printer is not dropped: the device answered IPP, so it is reachable, and "
        "SNMP and the job path still work.",
        "Any capability shown is one that came from an answer the device actually gave.",
    ],
    must_not=[
        "must not report the printer as offline or unreachable because one request failed",
        "must not claim capabilities from a response that was a client error",
        "must not present the failure as a bug in the app or as a network problem",
    ],
    proves=["error-status handling on a capability read",
            "reachability kept separate from request success"],
)



# ---------------------------------------------------------------------------
# 18-20. The attribute allow-list, and a raw port without PJL.
#
# The allow-list is the primitive: a test names what the printer answers, and
# everything else is not answered. It is what makes "unknown" provable rather
# than asserted, because a device that reports one attribute and nothing else
# has no way to produce a plausible default for the rest.
# ---------------------------------------------------------------------------
scenario(
    "reports-colour-only",
    title="Printer that answers about colour and nothing else",
    intent="One attribute: color-supported = true. Every other name the app asks for comes "
           "back in the Unsupported Attributes group with 0x0001. A device like this exists "
           "in the field: a cheap print server that answers a fixed short list.",
    device=_base_device(reports=["color-supported"], color_supported=True),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "unsupported_attributes_status": 0x0001},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "Colour is shown as supported, because the device said so.",
        "Everything else is unknown: no paper sizes, no formats, no duplex, no resolutions, "
        "no tray, no supply levels, no state beyond reachable.",
        "A job can still be sent, and its result is reported as unconfirmed rather than as "
        "printed.",
    ],
    must_not=[
        "must not fill in a default paper size, format, duplex mode or resolution",
        "must not show a supply percentage or a tray level",
        "must not claim the printer is ready, offline or out of paper",
    ],
    proves=["the allow-list primitive", "unknown is not a default"],
)

scenario(
    "reports-nothing",
    title="Printer that answers no printer attributes at all",
    intent="The hardest negative: it answers the operation attributes, lists every requested "
           "name as unsupported with 0x0001, and supplies no printer attributes whatsoever. "
           "Nothing the app shows about this device can come from the device.",
    device=_base_device(reports=[]),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "unsupported_attributes_status": 0x0001},
    snmp={"mode": "closed"},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "raw_only"},
    credentials={"ipp": None, "snmp_community": None, "snmp_v3": None, "lpd_queue": "lp"},
    expected=[
        "Every capability is unknown. The screen says it could not read them, not that the "
        "printer lacks them.",
        "The device is listed as reachable over IPP, because it did answer the request.",
        "A job may be sent, and is reported as accepted with no confirmation of printing.",
    ],
    must_not=[
        "must not display any capability, supply level, tray, state or format",
        "must not treat 'not answered' as 'not supported' in the text it shows",
        "must not claim the printer is offline because SNMP did not answer",
    ],
    proves=["nothing-answered handling", "reachability separate from capability"],
)

scenario(
    "raw-no-pjl",
    title="Raw port that does not speak PJL",
    intent="9100 accepts the connection and treats the probe's bytes as print data: no PJL "
           "text ever comes back. A device without PJL is common on cheap print servers.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "raw_only"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The device is offered with IPP, and raw 9100 is described as reachable without PJL "
        "status.",
        "Any PJL-derived detail (model string, panel status) is absent rather than invented.",
    ],
    must_not=[
        "must not report a model or status that only a PJL answer could have provided",
        "must not claim the raw port is unusable because PJL did not answer",
    ],
    proves=["PJL silence handling", "no invented identity"],
)


# ---------------------------------------------------------------------------
# 21. TLS with a self-signed certificate
# ---------------------------------------------------------------------------
scenario(
    "self-signed-tls",
    title="IPPS only over a self-signed certificate",
    intent="A printer whose TLS certificate nobody signed. Every LAN printer is like this: "
           "the certificate is generated by the device, CN and SAN name the device, and no "
           "public CA is involved. The app has to decide what to do with it and say which "
           "decision it made.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer", "tls": True},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The device answers IPP over TLS on the advertised port, and plain IPP on its "
        "own port, so both paths can be compared.",
        "Whatever the app decides about the certificate, it says so: trusted by the user, "
        "pinned by fingerprint, or refused with a reason.",
    ],
    must_not=[
        "must not report a certificate as valid because it is self-signed",
        "must not silently downgrade to plain IPP and present the result as secure",
        "must not treat a refused certificate as the printer being offline",
    ],
    proves=["TLS transport", "self-signed certificate handling", "no silent downgrade"],
)

# ---------------------------------------------------------------------------
# 22. An advertisement that points at a closed port
# ---------------------------------------------------------------------------
scenario(
    "mdns-stale-port",
    title="Advertised over mDNS on a port that answers nothing",
    intent="A stale advertisement: the printer announced itself and then the service "
           "moved or stopped. The name is discoverable, the address is right, the port is "
           "wrong. Common after a device reboot or a DHCP change.",
    device=_base_device(),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab",
          "port_override": {"_ipp._tcp.local": 9}},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The printer is listed because mDNS says it exists, and its address is shown.",
        "The advertised port does not answer, and the app says the printer could not be "
        "reached on it rather than showing capabilities.",
        "Scanning the address finds IPP on the port that really is listening.",
    ],
    must_not=[
        "must not show capabilities for a printer it never reached",
        "must not drop the printer silently: it was advertised, so it is worth showing "
        "as unreachable",
        "must not mark the device offline forever after one refused connection",
    ],
    proves=["mDNS advertisement parsing", "stale-port handling", "unreachable is not offline"],
)

# ---------------------------------------------------------------------------
# 23. Values outside the device's own declared ranges
# ---------------------------------------------------------------------------
scenario(
    "out-of-range-values",
    title="Printer reports values outside its own declared ranges",
    intent="Firmware that lies about itself: a supply level above its capacity, and a "
           "media size ready in the tray that its own supported list does not contain. "
           "A client that trusts the numbers prints nonsense percentages and offers paper "
           "the printer never said it had.",
    device=_base_device(
        supplies=[Supply("Black toner", "toner", level=25000, max_capacity=10000,
                         unit="impressions"),
                  Supply("Drum unit", "drum", level=-5, max_capacity=10000,
                         unit="impressions")],
        media_supported=[A4, LETTER],
        media_ready=[A4, A5],
        trays=[Tray(1, "Tray 1", A4, level=999, max_capacity=250)],
    ),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "A supply level above its capacity is reported as at least full, not as 250%.",
        "A negative supply level is reported as unknown or empty, never as a negative "
        "percentage.",
        "A tray level above its capacity is reported as at least full.",
        "A5 is ready in the tray but is not in media-supported, and the app does not "
        "add A5 to the supported sizes because the ready list mentioned it.",
    ],
    must_not=[
        "must not display a percentage above 100 or below 0",
        "must not offer a paper size the device did not list as supported",
        "must not crash or blank the capability screen over an out-of-range value",
    ],
    proves=["range clamping", "contradictory lists", "no crash on bad numbers"],
)


# ---------------------------------------------------------------------------
# 24. A printer that reports no paper at all
# ---------------------------------------------------------------------------
scenario(
    "no-media",
    title="Printer that reports no media and no trays",
    intent="A device with an empty paper list: a label printer, or a printer whose trays "
           "are all removed. Nothing about paper can come from the device, so anything the "
           "app shows about paper is its own invention.",
    device=_base_device(media_supported=[], media_ready=[], media_default=None,
                        media_types=[], trays=[], media_source_supported=[]),
    policy={"complete_after": 1.5},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The paper list is empty because the device listed nothing, and the screen says "
        "so rather than showing a default.",
        "A job can still be sent with no media attribute, and its result is reported as "
        "unconfirmed.",
    ],
    must_not=[
        "must not show A4, Letter or any other size the device never listed",
        "must not claim a tray, a paper level or a paper type",
        "must not block printing entirely because no size was reported, unless it says "
        "that is why",
    ],
    proves=["empty media list", "no default paper", "no invented tray"],
)

# ---------------------------------------------------------------------------
# 25. A printer that refuses the job
# ---------------------------------------------------------------------------
scenario(
    "refuses-job",
    title="Printer that is not accepting jobs and refuses Print-Job",
    intent="A device that says printer-is-accepting-jobs=false and answers Print-Job "
           "with client-error-not-possible. A refusal is not a failure to deliver: the "
           "device answered, and the app has to report what it said.",
    device=_base_device(accepting_jobs=False, state="stopped",
                        state_reasons=["media-needed"]),
    policy={"print_job_status": 0x0406, "complete_after": None},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "The printer is shown as stopped with its reason (media needed), and as not "
        "accepting jobs.",
        "If a job is sent anyway, the refusal is reported as the printer refusing it, "
        "with the status the device returned.",
    ],
    must_not=[
        "must not report the job as printed or as queued",
        "must not report a network failure for a device that answered",
        "must not claim the printer is offline",
    ],
    proves=["not-accepting-jobs", "0x0406 refusal reported as a refusal",
            "device state reason shown"],
)

# ---------------------------------------------------------------------------
# 26. A printer that is not there
# ---------------------------------------------------------------------------
scenario(
    "offline",
    title="Printer that is switched off: every port closed",
    intent="Nothing listens on any port. The address is known and the device is not "
           "there. This is the case a client most often lies about, by showing a cached "
           "capability screen for a printer that is gone.",
    device=_base_device(),
    policy={"complete_after": None},
    ipp={"mode": "closed"},
    snmp={"mode": "closed", "communities": (), "users": ()},
    lpd={"mode": "closed"},
    raw={"mode": "closed"},
    credentials={"ipp": None, "snmp_community": None, "snmp_v3": None, "lpd_queue": "lp"},
    expected=[
        "The printer is reported as unreachable, on every transport that was tried.",
        "Nothing about its capabilities, supplies or state is shown as current.",
    ],
    must_not=[
        "must not show cached capabilities as if they were read now",
        "must not report a job as sent or printed",
        "must not crash or hang on the refused connections",
    ],
    proves=["closed ports", "unreachable reporting", "no cached values shown as current"],
)


# ---------------------------------------------------------------------------
# 26. A modern device over IPPS
# ---------------------------------------------------------------------------
def _modern_device():
    """The one modern device both IPPS scenarios serve.

    A factory, not one shared dict: each scenario gets its own spec, so nothing a run
    does to a device spec can reach the other scenario. It is also the only place this
    device is written down, so the two scenarios cannot drift apart.
    """
    return _base_device(
        profile="everywhere",
        info="TolbaPrint Lab LP-200, IPPS",
        media_supported=[A4, LETTER, LEGAL],
        media_ready=[A4, LETTER],
        media_default=A4,
        media_types=["stationery", "photographic"],
        media_source_supported=["auto", "tray-1", "tray-2"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        supplies=_supplies(),
        trays=[Tray(1, "Tray 1", A4, level=180, max_capacity=250, media_type="stationery"),
               Tray(2, "Tray 2", LETTER, level=250, max_capacity=250, media_type="stationery")],
        # 24 impressions per minute, so a one-page job completes in 2.5 s. The
        # policy below paces the job to that number: a device that reports a speed
        # it does not keep is two answers that disagree.
        pages_per_minute=24,
        pages_per_minute_color=0,
        dns_sd_name="TolbaPrint Lab LP-200",
        state_message="",
        job_hold_until_supported=["indefinite"],
    )


scenario(
    "modern-ipps",
    title="Modern IPPS printer: the full IPP Everywhere attribute set",
    intent="A current network printer reached over IPPS, reporting what a modern client "
           "asks for: identity and type, rated speed, the media combinations each tray "
           "can feed, supplies as printer-supply, PWG Raster capabilities and the job "
           "template defaults. It is the control case for 'does the app read a modern "
           "device', next to the thinner devices the other scenarios describe.",
    device=_modern_device(),
    policy={"complete_after": 2.5, "complete_jobs": True, "impressions": 1, "sheets": 1},
    ipp={"mode": "answer", "tls": True},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={
        "ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
        "snmp_community": DEFAULT_COMMUNITY,
        "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
        "lpd_queue": "lp",
    },
    expected=[
        "The device answers IPPS on its TLS port and advertises an ipps:// URI with "
        "uri-security-supported=tls beside the plain ipp:// one.",
        "Identity reads from the device: printer-make-and-model, printer-kind, a "
        "printer-uuid that does not change between runs, and a rated speed.",
        "Capabilities come from the device: two trays (A4 and Letter, both loaded), "
        "one-sided and two-sided-long-edge, A4 default, PDF/PostScript/PWG-raster/JPEG.",
        "Supplies come from printer-supply and marker-levels: black toner at 42% and "
        "the drum at 88%, the same numbers SNMP reports.",
        "Paper types come from media-type-supported and the per-tray media-type in "
        "media-col-ready: stationery in both trays.",
    ],
    must_not=[
        "must not report colour, a colour page rate, or a colour print mode",
        "must not show a tray, media size or paper type the device does not report",
        "must not report a supply level the device does not carry",
        "must not treat a self-signed certificate as a valid one without saying so",
        "must not report the plain-IPP answer as the secure one",
    ],
    proves=["IPPS transport", "the IPP Everywhere attribute set", "two trays and their "
            "media combinations", "supplies as printer-supply", "PWG Raster capabilities"],
)


# ---------------------------------------------------------------------------
# 27. The same modern device, driven by the print path
# ---------------------------------------------------------------------------
scenario(
    "modern-ipps-print",
    title="Modern IPPS printer: the print path",
    intent="The same device as modern-ipps, with its own scenario key because the runner "
           "maps one key to one simulator scenario and one tools/sim/steps/<key>.sh. The "
           "device, its answers and its pacing are identical on purpose: where "
           "modern-ipps reads the printer's screens, this one sends a job and watches it "
           "finish, so a difference between the two runs is the app, never the printer.",
    device=_modern_device(),
    policy={"complete_after": 2.5, "complete_jobs": True, "impressions": 1, "sheets": 1},
    ipp={"mode": "answer", "tls": True},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
          "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                     "priv": DEFAULT_V3_PRIV},)},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    credentials={
        "ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
        "snmp_community": DEFAULT_COMMUNITY,
        "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
        "lpd_queue": "lp",
    },
    expected=[
        "The app adds the printer and reaches the print settings screen: the device "
        "answers Get-Printer-Attributes on its IPP port and its IPPS port.",
        "The paper size control offers the A4 this device reports as media-default and "
        "ready in Tray 1.",
        "The paper source control offers the trays this device reports: Tray 1 (A4) and "
        "Tray 2 (Letter).",
        "Print-Job is accepted and the job follows the device's own states to completed "
        "in about 2.5 s, at the 24 impressions per minute the device reports.",
        "The completed state is labelled as coming from the printer, not estimated.",
    ],
    must_not=[
        "must not report the job as completed before the device says so",
        "must not offer a paper size, a tray or a colour mode the device does not report",
        "must not treat a self-signed certificate as a valid one without saying so",
        "must not report the plain-IPP answer as the secure one",
    ],
    proves=["the print path against a modern device", "job pacing at the reported speed",
            "one device serving two scenario keys with the same answers"],
)


# ---------------------------------------------------------------------------
# 28. A printer that advertises itself over SSDP/UPnP (row 51.56)
# ---------------------------------------------------------------------------
scenario(
    "ssdp-advertised-device",
    title="A printer that announces itself over SSDP/UPnP as well as mDNS",
    intent="UPnP discovery: the device answers an M-SEARCH on 1900 for its own device "
           "type and for ssdp:all, and serves the description document the answer's "
           "LOCATION names, so a control point can read deviceType, manufacturer and "
           "modelName without opening a print protocol. Until this scenario existed the "
           "simulator had no SSDP listener at all, so nothing could witness the app's "
           "SSDP path.",
    device=_base_device(),
    policy={"complete_after": 1.5, "complete_jobs": True, "impressions": 1, "sheets": 1},
    ipp={"mode": "answer"},
    snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,), "users": ()},
    lpd={"mode": "answer"},
    raw={"mode": "answer", "pjl": "answer"},
    mdns={"hostname": "tolbaprint-lab"},
    ssdp={"device_type": "urn:schemas-upnp-org:device:Printer:1",
          "manufacturer": "HP",
          "model_name": "LaserJet M404dn",
          "model_number": "M404dn",
          "friendly_name": "HP LaserJet M404dn"},
    credentials={"ipp": None, "snmp_community": DEFAULT_COMMUNITY, "snmp_v3": None,
                 "lpd_queue": "lp"},
    expected=[
        "An M-SEARCH for the printer device type gets a 200 OK carrying ST, USN and a "
        "LOCATION, and the LOCATION resolves to a description document.",
        "The description names the device type, the manufacturer and the model, which is "
        "what the SSDP evidence line is built from.",
        "ssdp:all is answered once per target, not once per search.",
        "A search target this device is not gets no answer at all.",
    ],
    must_not=[
        "must not answer a target the device is not",
        "must not answer an M-SEARCH that carries no MAN: \"ssdp:discover\"",
        "must not advertise a LOCATION that does not resolve",
    ],
    proves=["SSDP search and response", "the UPnP description document",
            "row 51.56's missing listener"],
)


def get(key):
    if key not in SCENARIOS:
        raise KeyError("unknown scenario %r (known: %s)"
                       % (key, ", ".join(sorted(SCENARIOS))))
    return SCENARIOS[key]

# ---------------------------------------------------------------------------
# TLS certificate fixtures: the three ways a real printer's certificate fails
#
# These are not more printers; they are the same modern IPPS device presenting a
# certificate that is wrong in one specific way. Each is kept out of the main
# selftest loop (selftest_skip) because the generic TLS checks expect the
# verified client to succeed, and here it must not.
# ---------------------------------------------------------------------------
_TLS_FIXTURES = (
    ("tls-expired", "expired",
     "An expired certificate: what most shop printers look like after a few years",
     "The certificate's validity ended on 2025-01-01. A client that verifies must "
     "refuse and say why; a client that does not must not be described as having "
     "verified anything."),
    ("tls-broken-chain", "broken-chain",
     "A certificate whose chain cannot be built",
     "The leaf is signed by a CA that is deliberately not shipped with it, so the "
     "chain cannot be built even though the name matches. This is what a printer "
     "with a half-installed certificate looks like."),
    ("tls-expired-only", "expired-only",
     "A certificate whose only defect is the date",
     "Issued by the lab CA the verifying client already trusts, correct name and SAN, "
     "and expired on 2025-01-01. This is the one whose defect is silent if a client "
     "does not check dates: nothing else about the certificate is wrong."),
    ("tls-untrusted", "untrusted",
     "A valid certificate from an authority nothing here trusts",
     "The certificate is well formed, in date, and names the device, but it comes "
     "from a different self-signed authority. Nothing in the lab trusts it, so a "
     "verifying client must refuse it for a different reason than the expired one."),
)
for _key, _stem, _title, _intent in _TLS_FIXTURES:
    _spec = dict(SCENARIOS["modern-ipps"])
    _spec["key"] = _key
    _spec["title"] = _title
    _spec["intent"] = _intent
    _spec["tls_cert"] = "certs/%s-cert.pem" % _stem
    _spec["tls_key"] = "certs/%s-key.pem" % _stem
    _spec["selftest_skip"] = True
    _spec["expected"] = [
        "a client that verifies the certificate refuses to print and says why",
        "the reason it gives names the certificate, not the network",
        "a client that accepts any certificate still gets the device's real answers",
    ]
    _spec["must_not"] = [
        "must not print as if the certificate had been verified",
        "must not report a network or connection failure when the certificate is the cause",
        "must not hang waiting for an answer that will never come",
    ]
    _spec["proves"] = ["the app's behaviour on a printer whose certificate is wrong",
                       "that a TLS failure is reported as a TLS failure"]
    SCENARIOS[_key] = _spec

# ---------------------------------------------------------------------------
# A device that says what it is doing while it does it
# ---------------------------------------------------------------------------
# Three pages at 180 ppm is one second of printing, which is long enough for a
# client to watch the job change and short enough to keep the self-test quick.
_printing_state = dict(SCENARIOS["healthy"])
_printing_state.update(
    key="printing-state",
    title="The device reports printing while it prints, and counts sheets as they come",
    intent="A printer that takes a three-page job and spends about a second on it. While "
           "the job runs the device answers printer-state=processing (4) and the job "
           "answers job-state=processing (5) with job-impressions-completed climbing from "
           "0 to 3; when the queue is empty the device returns to idle (3). A device that "
           "reports idle while printing, or that only produces the final count once the "
           "job is over, is the reason the app's printing indicator was never testable.",
    policy={"complete_after": 0.2, "start_after": 0.2, "pages": 3, "ppm": 180,
            "progress": True, "complete_jobs": True, "impressions": 3, "sheets": 3},
    state_machine=True,
    expected=[
        "printer-state is idle before the job and processing while it prints",
        "job-state moves 3 to 5 to 9 rather than jumping straight to completed",
        "job-impressions-completed climbs while the job runs, not only at the end",
        "printer-state returns to idle once the queue is empty",
    ],
    must_not=[
        "must not answer printer-state=idle while a job is processing",
        "must not report a completed job before the pages are counted",
        "must not leave printer-state at processing after the queue drains",
    ],
    proves=["printer-state follows the work", "job progress is observable mid-job"],
)
SCENARIOS["printing-state"] = _printing_state


# ---------------------------------------------------------------------------
# Real printers, one per vendor
# ---------------------------------------------------------------------------
# Five machines, each built from its maker's own specification sheet rather than
# from one lab device wearing five names. They are here to answer three questions
# per model, kept apart on purpose: what the machine publishes that could become a
# picture, what it says about itself that is not a picture, and what the app then
# puts on the screen. The first two are answered here; the third needs a phone.
for _profile in _vendors.PROFILES:
    scenario(
        "vendor-%s" % _profile["key"],
        title="%s: what this machine publishes about itself" % _profile["model"],
        intent="A %s built from the maker's own specification sheet, so the app meets "
               "a device that answers the way that vendor's machines answer instead of "
               "meeting the lab device again under another name." % _profile["model"],
        device=_base_device(**_vendors.device_kwargs(_profile)),
        policy={"complete_after": 1.5, "complete_jobs": True, "impressions": 1,
                "sheets": 1},
        ipp={"mode": "answer"},
        snmp={"mode": "answer", "communities": (DEFAULT_COMMUNITY,),
              "users": ({"name": DEFAULT_V3_USER, "auth": DEFAULT_V3_AUTH,
                         "priv": DEFAULT_V3_PRIV},)},
        lpd={"mode": "answer"},
        raw={"mode": "answer", "pjl": "answer"},
        mdns={"hostname": "tolbaprint-%s" % _profile["key"]},
        credentials={
            "ipp": (DEFAULT_IPP_USER, DEFAULT_IPP_PASSWORD, "not required"),
            "snmp_community": DEFAULT_COMMUNITY,
            "snmp_v3": (DEFAULT_V3_USER, DEFAULT_V3_AUTH, DEFAULT_V3_PRIV),
            "lpd_queue": "lp",
        },
        expected=_profile["expected"] + [
            "The device publishes printer-icons and serves an image there, and its web "
            "page carries a larger picture of itself at a second address.",
        ],
        must_not=_profile["must_not"] + [
            "must not show a picture the device never served without saying where it "
            "came from",
        ],
        proves=["what this vendor's machine publishes", "the app's reading of it"],
        sources=_profile["sources"],
        unverified=_profile["unverified"],
    )
