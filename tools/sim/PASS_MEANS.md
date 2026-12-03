What a pass proves, per scenario
================================
One line each. Read the right-hand column before believing a green run: the left side
is what the step asserts, the right side is the largest thing it does not cover.

healthy
  A pass proves: with a device that answers every protocol, the app can be given a
  printer by hand, take a PDF from the Android share sheet, load print settings from
  the device, show the device's own A4 in the paper size control, reach a completed
  job, and label that completion as confirmed by the printer rather than estimated.
  It does not prove: that anything was printed. The simulated printer completed the
  job in software; no sheet of paper exists. It also does not prove SNMP, LPD or raw
  9100 were used, because this flow went over IPP only.

no-media
  A pass proves: for a device that lists no media and no trays, each paper control is
  present, responds to a tap (an enabled field, not a disabled one), opens a menu that
  holds exactly one entry, and that entry is not a concrete size. The pass detail
  records the entry's own text. A4 and Letter appear nowhere on the setup or job
  screens, and a job can still be sent and reach a terminal state.
  It does not prove: what a user would want in that situation. The scenario accepts a
  completed job or a paper-out ending, because a label printer and a printer with its
  trays removed are both legal devices and the app is allowed to differ between them.

refuses-job
  A pass proves: a Print-Job answered with client-error-not-possible is reported as a
  failed job, and the screens never call that device unreachable or completed.
  It does not prove: that the refusal reason the device sent (media-needed) reaches
  the user in the printer's own words. The step checks the class of outcome, not the
  text of the reason, because the app has no stable string for the IPP reason code.

offline
  A pass proves: with every port closed, the probe says the device did not respond,
  whatever the app keeps shows no percentage and either says it is offline or says it
  has no capability information, and any job attempt ends unreachable or timed out
  rather than completed.
  It does not prove: that the app never shows a cached capability list for a printer
  that has one. This scenario adds a printer it cannot reach, so there was never a
  good reading to cache.

self-signed-tls
  A pass proves: when the printer's certificate is self-signed, the app says what it
  did about it, in one of four specific ways (refused to send and said the
  certificate is not trusted; showed the certificate card with a fingerprint; said
  the printer presented an untrusted certificate; said the presented certificate
  matches a trusted fingerprint). Silence fails, a completed job fails, and calling
  the printer unreachable fails.
  It does not prove: that the decision is the right one. The step accepts a refusal
  and an accepted pin equally, because both are decisions the app states. Whether a
  fingerprint was checked against the printer's real certificate is outside the UI.

out-of-range-values
  A pass proves: for a device reporting a toner level above its capacity, a negative
  drum level, a tray above capacity, and A5 ready in a tray that is not in
  media-supported, the capability panel renders instead of blanking, no percentage on
  screen falls outside 0..100, and the setup screen does not offer A5.
  It does not prove: that a clamped value is labelled as clamped. A panel showing 100%
  for a 250% reading and 100% for a real 100% look the same, so this cannot tell
  "clamped" from "coincidentally correct".

answers-nothing
  A pass proves: on a device whose sockets accept and then never answer, the probe
  gives up (within 90s), the capability panel claims no information and no percentage,
  the paper size and paper source controls offer nothing concrete, and any job ends
  unreachable or timed out, never completed.
  Specifically on the paper controls: each must be enabled (a tap opens its menu),
  offer exactly one entry, and that entry must not be a concrete size. The step records
  the entry's text verbatim, which is how the first run on a device will report the
  app's actual label. At 7489efe the core guarantees one sentinel entry
  (PrintFlowModels.kt:469-470, PaperSize.UNKNOWN / PaperSource.AUTO), so the failure
  this rules out is a disabled field: a disabled field with a badge tells the user they
  cannot choose, which is not the same as telling them the printer will decide.
  It does not prove: that the probe's timeout is the same on every transport. The step
  only watches the manual-add probe; SNMP, LPD and raw silence are checked by the
  runner's traffic assertions, not here.

Common to all seven
  A pass proves the app's own screens showed the asserted strings on the device the
  runner booted, in the language it booted in (Arabic by default). It never proves the
  printer received the document, that the document was valid, or that any of it would
  work on real hardware.
