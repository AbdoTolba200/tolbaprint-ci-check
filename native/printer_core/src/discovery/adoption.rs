//! Doc 12 step 4: which probe report a row is built from, and what the row may claim.
//!
//! The Kotlin rule, at `PrinterRepository.scanNow` 2550-2590 and copied verbatim into
//! `ProbeHostAddressSupport.bestPrinterReport` 57-62, is:
//!
//! ```text
//! reports.filter { it.ok && it.isPrinterRelated && it.confidence >= 60 }.maxByOrNull { it.confidence }
//! ```
//!
//! The owner ruled that the adoption threshold disappears rather than moving, so it is
//! not here. The threshold is what let a vendor-MAC boost and an open raw port stand in
//! for an answer: a number that adopts a device without the device ever saying what it
//! is. Adoption is now one thing - an answer that identifies, `identifies_as_printer`,
//! the same predicate the verification path uses.
//!
//! # What happens to the device that is no longer adopted
//!
//! It does not vanish. A device on a raw port with a printer vendor's OUI is real, and
//! dropping it would be the opposite failure: a printer the user can see in the room,
//! missing from the list. It stays in the row with its evidence, it is listed, and it is
//! not offered for printing because nothing identified it. "Not adopted" and "discarded"
//! are different outcomes and this module keeps them different: [`RowClaims::observations`]
//! carries every report's evidence whatever was adopted, and the flags carry what was
//! actually claimed rather than what was hoped for.
//!
//! # Which report, when several identify
//!
//! The order the identifying variants are listed in `identifies_as_printer`
//! (`PrinterAttributes`, then `PjlInfoReply`, then `LpdQueueState`), and the lowest port
//! to break a remaining tie. That order is doc 08's own, not a ranking invented here, and
//! the port tiebreak is there so the same input always produces the same row.

use crate::discovery::adaptive_probe::{identifies_as_printer, AnswerContent, ProbeReport};

/// What a row may claim about one capability.
///
/// Three states, because the middle one is real: a device can announce a raw print
/// service over mDNS without ever being asked and without answering. Doc 08's rule is
/// that a capability flag is set only by an answer that identifies, so `Announced` is
/// recorded and is not the same claim as `Answered`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CapabilityClaim {
    /// Nothing was said about it.
    Unset,
    /// The device said it supports this, unprompted.
    Announced,
    /// The device answered a question in a way that identifies it.
    Answered,
}

impl CapabilityClaim {
    /// Whether the row may present the capability as proven. Only an answer is proof;
    /// an announcement is the device's own claim and is shown as one.
    pub fn is_proven(self) -> bool {
        matches!(self, CapabilityClaim::Answered)
    }

    fn upgrade(self, next: CapabilityClaim) -> CapabilityClaim {
        match (self, next) {
            (CapabilityClaim::Answered, _) => CapabilityClaim::Answered,
            (_, CapabilityClaim::Answered) => CapabilityClaim::Answered,
            (CapabilityClaim::Announced, _) => CapabilityClaim::Announced,
            (_, CapabilityClaim::Announced) => CapabilityClaim::Announced,
            _ => CapabilityClaim::Unset,
        }
    }
}

/// The flags a row already carries, so a scan that finds silence cannot quietly take
/// away what an earlier scan proved. Absent on a first scan.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RowFlags {
    pub ipp: CapabilityClaim,
    pub raw: CapabilityClaim,
    pub lpd: CapabilityClaim,
}

impl Default for CapabilityClaim {
    fn default() -> Self {
        CapabilityClaim::Unset
    }
}

/// The report a row is built from.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AdoptedReport {
    pub port: u16,
    /// The report's own protocol label, carried for the line text only.
    pub protocol: String,
    /// What the row's classification becomes: the protocol, upper case, as the Kotlin
    /// wrote it.
    pub classification: String,
    /// The diagnostic line the Kotlin wrote, in the same words.
    pub evidence_line: String,
    /// The report's own evidence lines, kept with the row.
    pub evidence: Vec<String>,
    /// A name to fall back on when the row has none, from the banner.
    pub banner_name: String,
}

/// What the row may claim after this scan.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RowClaims {
    /// The report whose answer identified the device, if one did.
    pub adopted: Option<AdoptedReport>,
    /// Every report's evidence, adopted or not, so a device that was not identified is
    /// still a device with an observation behind it.
    pub observations: Vec<String>,
    pub ipp: CapabilityClaim,
    pub raw: CapabilityClaim,
    pub lpd: CapabilityClaim,
}

impl RowClaims {
    /// Whether the row may be offered for printing. Nothing identified means no.
    pub fn may_be_offered_for_printing(&self) -> bool {
        self.adopted.is_some()
    }
}

/// Doc 12 step 4: one function for the row's classification and its capability flags.
pub fn adopt_for_row(existing: &RowFlags, reports: &[ProbeReport]) -> RowClaims {
    let mut claims = RowClaims {
        adopted: None,
        observations: Vec::new(),
        ipp: existing.ipp,
        raw: existing.raw,
        lpd: existing.lpd,
    };

    // Every report leaves its evidence with the row, whether or not it is adopted.
    for report in reports {
        for line in &report.evidence {
            if !line.trim().is_empty() {
                claims.observations.push(line.clone());
            }
        }
    }

    // The flags are claimed from answers only, and from announcements as announcements.
    for report in reports {
        match &report.answer {
            Some(AnswerContent::PrinterAttributes(_)) => {
                claims.ipp = claims.ipp.upgrade(CapabilityClaim::Answered);
            }
            Some(AnswerContent::PjlInfoReply(_)) => {
                claims.raw = claims.raw.upgrade(CapabilityClaim::Answered);
            }
            Some(AnswerContent::LpdQueueState(_)) => {
                claims.lpd = claims.lpd.upgrade(CapabilityClaim::Answered);
            }
            Some(AnswerContent::PdlDatastreamAnnounced) => {
                claims.raw = claims.raw.upgrade(CapabilityClaim::Announced);
            }
            _ => {}
        }
    }

    let adopted = reports
        .iter()
        .filter(|report| {
            report
                .answer
                .as_ref()
                .map(identifies_as_printer)
                .unwrap_or(false)
        })
        .min_by_key(|report| (answer_rank(report.answer.as_ref()), report.port));

    if let Some(report) = adopted {
        claims.adopted = Some(AdoptedReport {
            port: report.port,
            protocol: report.protocol.clone(),
            classification: report.protocol.to_uppercase(),
            evidence_line: format!(
                "adaptive: {} conf={} hints={}",
                report.protocol,
                report.confidence,
                if report.printer_identity_hints.is_empty() {
                    "-".to_string()
                } else {
                    report.printer_identity_hints.join(",")
                }
            ),
            evidence: report
                .evidence
                .iter()
                .filter(|line| !line.trim().is_empty())
                .cloned()
                .collect(),
            banner_name: report.service_banner.chars().take(60).collect(),
        });
    }

    claims
}

/// Doc 08's own order of the identifying variants, for picking between reports that all
/// identify. Lower is stronger.
fn answer_rank(answer: Option<&AnswerContent>) -> u8 {
    match answer {
        Some(AnswerContent::PrinterAttributes(_)) => 0,
        Some(AnswerContent::PjlInfoReply(_)) => 1,
        Some(AnswerContent::LpdQueueState(_)) => 2,
        _ => 3,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::discovery::adaptive_probe::LpdQueueState;

    fn report(port: u16, protocol: &str, confidence: u8, answer: Option<AnswerContent>) -> ProbeReport {
        let mut report = ProbeReport::empty(port);
        report.protocol = protocol.to_string();
        report.confidence = confidence;
        report.is_printer_related = true;
        report.answer = answer;
        report.evidence = vec![format!("probe on {} finished", port)];
        report
    }

    fn ipp(port: u16) -> ProbeReport {
        report(
            port,
            "ipp",
            92,
            AnswerContent::printer_attributes(Some("OfficeJet Pro 9010".to_string()), None),
        )
    }

    #[test]
    fn doc12_step4_an_answer_that_identifies_is_adopted() {
        let claims = adopt_for_row(&RowFlags::default(), &[ipp(631)]);
        let adopted = claims.adopted.as_ref().expect("an identifying answer is adopted");
        assert_eq!(adopted.port, 631);
        assert_eq!(adopted.classification, "IPP");
        assert_eq!(adopted.protocol, "ipp");
        assert!(adopted.evidence_line.starts_with("adaptive: ipp conf=92 hints=-"));
        assert_eq!(claims.ipp, CapabilityClaim::Answered);
        assert!(claims.may_be_offered_for_printing());
    }

    #[test]
    fn doc12_step4_a_number_that_adopted_before_no_longer_does() {
        // The same shape the old rule adopted: printer-related, confidence 70, an open
        // raw port, and nothing that identified the device. The threshold used to adopt
        // it; the ruling says the threshold does not exist, so it is not adopted and it
        // is not offered for printing.
        let boosted = report(9100, "raw-jetdirect-candidate", 70, Some(AnswerContent::ConnectOnly));
        let claims = adopt_for_row(&RowFlags::default(), &[boosted]);
        assert!(claims.adopted.is_none());
        assert!(!claims.may_be_offered_for_printing());
        assert_eq!(claims.ipp, CapabilityClaim::Unset);
        assert_eq!(claims.raw, CapabilityClaim::Unset, "an open port claims no capability");
        assert_eq!(claims.lpd, CapabilityClaim::Unset);
    }

    #[test]
    fn doc12_step4_the_device_that_is_not_adopted_is_not_discarded() {
        // The other half of the same fixture, and the half that matters to the user: the
        // host stays in the row, with its evidence, and says only what it can support.
        let boosted = report(9100, "raw-jetdirect-candidate", 70, Some(AnswerContent::ConnectOnly));
        let claims = adopt_for_row(&RowFlags::default(), &[boosted]);
        assert_eq!(claims.observations, vec!["probe on 9100 finished".to_string()]);
        assert!(claims.adopted.is_none());
        assert!(!claims.may_be_offered_for_printing());
    }

    #[test]
    fn doc12_step4_each_flag_is_set_by_its_own_answer_and_by_nothing_else() {
        let lpd_queue = report(
            515,
            "lpd",
            80,
            Some(AnswerContent::LpdQueueState(LpdQueueState {
                queue: Some("lp".to_string()),
                job_lines: 0,
            })),
        );
        let claims = adopt_for_row(&RowFlags::default(), &[lpd_queue]);
        assert_eq!(claims.lpd, CapabilityClaim::Answered);
        assert_eq!(claims.ipp, CapabilityClaim::Unset);
        assert_eq!(claims.raw, CapabilityClaim::Unset);

        // A bare ack says something answered, and it does not say what the device is.
        let ack = report(515, "lpd", 80, Some(AnswerContent::LpdAck(0)));
        let claims = adopt_for_row(&RowFlags::default(), &[ack]);
        assert_eq!(claims.lpd, CapabilityClaim::Unset);
        assert!(claims.adopted.is_none());
    }

    #[test]
    fn doc12_step4_an_announcement_is_recorded_as_an_announcement_and_never_as_proof() {
        let announced = report(9100, "raw-jetdirect-candidate", 60, Some(AnswerContent::PdlDatastreamAnnounced));
        let claims = adopt_for_row(&RowFlags::default(), &[announced]);
        assert_eq!(claims.raw, CapabilityClaim::Announced);
        assert!(!claims.raw.is_proven(), "the device said so; it did not answer");
        assert!(claims.adopted.is_none());
    }

    #[test]
    fn doc12_step4_a_proven_flag_survives_a_scan_that_finds_silence() {
        let existing = RowFlags {
            ipp: CapabilityClaim::Answered,
            raw: CapabilityClaim::Unset,
            lpd: CapabilityClaim::Unset,
        };
        let silent = report(631, "unknown", 0, None);
        let claims = adopt_for_row(&existing, &[silent]);
        assert_eq!(claims.ipp, CapabilityClaim::Answered, "a proven flag is not taken away");
        assert!(claims.adopted.is_none(), "and silence adopts nothing new");
    }

    #[test]
    fn doc12_step4_when_several_reports_identify_the_order_is_docs_and_then_the_port() {
        let queue = report(
            631,
            "lpd",
            70,
            Some(AnswerContent::LpdQueueState(LpdQueueState {
                queue: None,
                job_lines: 2,
            })),
        );
        let attributes = ipp(9100);
        // Printer attributes outrank a queue state whatever the ports are.
        let claims = adopt_for_row(&RowFlags::default(), &[queue.clone(), attributes.clone()]);
        assert_eq!(claims.adopted.as_ref().map(|a| a.port), Some(9100));

        // Two queue states: the lower port wins, so the same input always gives the same row.
        let other_queue = report(
            515,
            "lpd",
            70,
            Some(AnswerContent::LpdQueueState(LpdQueueState {
                queue: None,
                job_lines: 1,
            })),
        );
        let claims = adopt_for_row(&RowFlags::default(), &[queue, other_queue]);
        assert_eq!(claims.adopted.as_ref().map(|a| a.port), Some(515));
    }

    #[test]
    fn doc12_step4_the_legacy_confidence_model_cannot_reach_a_row() {
        // `ProbeReport::confidence` is the legacy model's number - the one the Kotlin
        // threshold compared against 60. It is interpolated into the evidence line and it
        // decides nothing here: sweeping it across its whole range changes neither the
        // adopted report nor a single flag, in either direction.
        let nothing_identifies = |confidence: u8| {
            report(9100, "raw-jetdirect-candidate", confidence, Some(AnswerContent::ConnectOnly))
        };
        let something_identifies = |confidence: u8| {
            let mut report = ipp(631);
            report.confidence = confidence;
            report
        };

        let baseline_unidentified = adopt_for_row(&RowFlags::default(), &[nothing_identifies(0)]);
        let baseline_identified = adopt_for_row(&RowFlags::default(), &[something_identifies(0)]);
        assert!(baseline_unidentified.adopted.is_none());
        assert!(baseline_identified.adopted.is_some());

        for confidence in 0u8..=100 {
            let unidentified = adopt_for_row(&RowFlags::default(), &[nothing_identifies(confidence)]);
            assert!(
                unidentified.adopted.is_none(),
                "confidence {confidence} adopted a device that identified as nothing"
            );
            assert_eq!(unidentified.ipp, baseline_unidentified.ipp);
            assert_eq!(unidentified.raw, baseline_unidentified.raw);
            assert_eq!(unidentified.lpd, baseline_unidentified.lpd);

            let identified = adopt_for_row(&RowFlags::default(), &[something_identifies(confidence)]);
            assert!(
                identified.adopted.is_some(),
                "confidence {confidence} withheld a device that identified itself"
            );
            assert_eq!(identified.ipp, CapabilityClaim::Answered);
        }
    }

    #[test]
    fn doc12_step4_every_report_leaves_its_evidence_even_when_nothing_is_adopted() {
        let reports = vec![
            report(9100, "raw-jetdirect-candidate", 40, Some(AnswerContent::ConnectOnly)),
            report(631, "http", 20, Some(AnswerContent::IppStatusOnly(0))),
        ];
        let claims = adopt_for_row(&RowFlags::default(), &reports);
        assert!(claims.adopted.is_none());
        assert_eq!(claims.observations.len(), 2);
        assert_eq!(claims.observations[0], "probe on 9100 finished");
        assert_eq!(claims.observations[1], "probe on 631 finished");
    }
}
