//! signal_weights: the weight of every signal in the table, pinned by the score it moves.
//!
//! classification_band.rs walks a real device over a socket, which proves the path; it cannot
//! prove that any one weight is the number the spec gives it, because every other signal in that
//! walk moves the score too. Here each signal is the only thing present, and the assertion is the
//! difference it makes to the confidence number - so deleting a weight, zeroing it or changing it
//! turns a named row red instead of leaving the suite green.
//!
//! The expected numbers are the spec's, written in each case with its row. They are deliberately
//! not read from the source: a test that asserts `WEIGHT == 15` is a test of the source file.
//!
//! What it would catch:
//!   - §51.8: the certificate subject's 15 being zeroed or changed, which would leave a device
//!     whose only printer evidence is its TLS certificate scored as if it had none;
//!   - §51.13: any weight in the table drifting from the spec - the case names the row, so the
//!     failure says which signal moved and not merely that a number changed;
//!   - §51.22: a user correction changing the band but not the confidence number, which is the
//!     shape where the card says "printer" and the stored score still says 20.

use printer_core::discovery::fingerprint::{
    apply_user_correction, evaluate, Band, Signals, UserCorrection, CANDIDATE_THRESHOLD,
    CONFIRMED_THRESHOLD,
};

/// Every signal absent: the engine's zero, from which one signal is added at a time.
fn signals() -> Signals {
    Signals {
        ip: "192.168.1.50".to_string(),
        observed_at_ms: 1_764_000_000_000,
        mac_vendor: String::new(),
        mac_address: String::new(),
        open_ports: Vec::new(),
        responding_ports: Vec::new(),
        ipp_attributes_answered: false,
        raw_greeting_has_pjl: false,
        lpd_acked: false,
        pjl_info_id_model: String::new(),
        http_title: String::new(),
        http_server: String::new(),
        http_body_has_printer_keywords: false,
        favicon_hash: String::new(),
        favicon_vendor: String::new(),
        manual_model: String::new(),
        tls_common_name: String::new(),
        tls_organization: String::new(),
        snmp_sys_descr: String::new(),
        snmp_hr_device_descr: String::new(),
        snmp_printer_name: String::new(),
        snmp_model: String::new(),
        mdns_service_types: Vec::new(),
        mdns_txt_model: String::new(),
        mdns_txt_pdl: Vec::new(),
        mdns_txt_note: String::new(),
        ssdp_manufacturer: String::new(),
        ssdp_model_name: String::new(),
        ssdp_device_type: String::new(),
        reverse_dns_name: String::new(),
        vendor_tokens: Vec::new(),
        non_printer_tokens: Vec::new(),
    }
}

fn confidence(signals: &Signals) -> u8 {
    evaluate(signals).confidence
}

#[test]
fn row_51_8_certificate_evidence_moves_the_confidence_by_15() {
    // §51.8: the certificate subject is worth 15. A device whose certificate names a printer and
    // which answers nothing else must score exactly 15, and the same device without the
    // certificate must score 0 - the 15 is the whole difference the certificate makes.
    let absent = signals();
    assert_eq!(confidence(&absent), 0, "a device with no signal scores zero");

    let mut present = signals();
    present.tls_common_name = "TolbaPrint Lab LP-100".to_string();
    present.tls_organization = "TolbaPrint Printer Division".to_string();
    assert_eq!(
        confidence(&present) - confidence(&absent),
        15,
        "§51.8: the certificate subject weighs 15, so adding it moves the score by 15"
    );

    // The weight is the certificate's own claim: the certificate text alone, with no marker in it,
    // is not evidence at all (§51.8 requires the subject to name a printer).
    let mut unrelated = signals();
    unrelated.tls_common_name = "*.cdn.example.net".to_string();
    unrelated.tls_organization = "Example CDN Ltd".to_string();
    assert_eq!(
        confidence(&unrelated),
        0,
        "a certificate that names nothing printer-like carries no weight"
    );
}

#[test]
fn row_51_13_each_signal_carries_the_weight_the_table_gives_it() {
    // §51.13: the confidence is the sum of the weights of what was observed. Each case below is
    // one signal on its own, so the score is that signal's weight and nothing else. The expected
    // value and the row that gives it are in the case itself.
    struct Case {
        row: &'static str,
        weight: u8,
        apply: fn(&mut Signals),
    }

    let cases = [
        // §51.4 MAC OUI.
        Case {
            row: "51.4 MAC OUI vendor",
            weight: 30,
            apply: |s| {
                s.mac_vendor = "HP".to_string();
                s.mac_address = "3c:52:82:11:22:33".to_string();
            },
        },
        // §51.5 a print-range port that accepted a connection and said nothing.
        Case {
            row: "51.5 print port, connection only",
            weight: 25,
            apply: |s| s.open_ports = vec![9100],
        },
        // §51.5 a print-range port that answered.
        Case {
            row: "51.5 print port that answered",
            weight: 30,
            apply: |s| {
                s.open_ports = vec![9100];
                s.responding_ports = vec![9100];
            },
        },
        // §51.5/§51.18 the read-only IPP attribute probe.
        Case {
            row: "51.5 IPP attributes answered",
            weight: 55,
            apply: |s| s.ipp_attributes_answered = true,
        },
        // §51.5 the read-only LPD queue-status probe.
        Case {
            row: "51.5 LPD queue status answered",
            weight: 25,
            apply: |s| s.lpd_acked = true,
        },
        // §51.6 the passive greeting on the raw channel.
        Case {
            row: "51.6 PJL marker in the passive greeting",
            weight: 40,
            apply: |s| s.raw_greeting_has_pjl = true,
        },
        // §51.6 the active PJL INFO ID read.
        Case {
            row: "51.6 PJL INFO ID model",
            weight: 40,
            apply: |s| s.pjl_info_id_model = "HP LaserJet M404".to_string(),
        },
        // §51.7 the page title, which only counts when it names a printer family.
        Case {
            row: "51.7 HTTP title naming a printer family",
            weight: 18,
            apply: |s| s.http_title = "HP LaserJet M404 status".to_string(),
        },
        // §51.7 the Server header, which only counts when it names a printer stack.
        Case {
            row: "51.7 HTTP Server header naming a printer stack",
            weight: 12,
            apply: |s| s.http_server = "HP LaserJet firmware".to_string(),
        },
        // §51.7 printer wording in the page body.
        Case {
            row: "51.7 printer wording in the page body",
            weight: 10,
            apply: |s| s.http_body_has_printer_keywords = true,
        },
        // §51.7 the icon the device served, resolved through the catalog.
        Case {
            row: "51.7 favicon hash resolved to a vendor",
            weight: 6,
            apply: |s| {
                s.favicon_hash = "9f2c1b".to_string();
                s.favicon_vendor = "HP".to_string();
            },
        },
        // §51.24 the model the user typed.
        Case {
            row: "51.24 model the user typed",
            weight: 10,
            apply: |s| s.manual_model = "HP LaserJet M404".to_string(),
        },
        // §51.9 SNMP identity that names a printer.
        Case {
            row: "51.9 SNMP identity naming a printer",
            weight: 30,
            apply: |s| s.snmp_sys_descr = "HP LaserJet M404".to_string(),
        },
        // §51.9 SNMP identity that says nothing about printers.
        Case {
            row: "51.9 SNMP identity not naming a printer",
            weight: 12,
            apply: |s| s.snmp_sys_descr = "Embedded Linux 5.15".to_string(),
        },
        // §51.9 the SNMP model field. The model is also one of the four identity fields, so it
        // arrives with the unnamed identity signal: 12 + 10. Both numbers are pinned here; the
        // named-identity case above pins the 30 that replaces the 12.
        Case {
            row: "51.9 SNMP model field (identity 12 + model 10)",
            weight: 22,
            apply: |s| s.snmp_model = "M404dn".to_string(),
        },
        // §51.10 an mDNS service type that is a printing service.
        Case {
            row: "51.10 mDNS printing service type",
            weight: 25,
            apply: |s| s.mdns_service_types = vec!["_ipp._tcp".to_string()],
        },
        // §51.10 the TXT record's page-description languages.
        Case {
            row: "51.10 mDNS TXT pdl",
            weight: 8,
            apply: |s| s.mdns_txt_pdl = vec!["application/pdf".to_string()],
        },
        // §51.10 the TXT record's model.
        Case {
            row: "51.10 mDNS TXT model",
            weight: 8,
            apply: |s| s.mdns_txt_model = "HP LaserJet M404".to_string(),
        },
        // §51.11 the SSDP device type, which is the device saying what it is.
        Case {
            row: "51.11 SSDP device type naming a printer",
            weight: 50,
            apply: |s| s.ssdp_device_type = "urn:schemas-upnp-org:device:Printer:1".to_string(),
        },
        // §51.11 the SSDP manufacturer/modelName pair.
        Case {
            row: "51.11 SSDP manufacturer/modelName naming a printer",
            weight: 10,
            apply: |s| s.ssdp_model_name = "HP LaserJet M404".to_string(),
        },
        // §51.12 the hostname the device answers to: the reverse-DNS name signal (8) and, because
        // the name carries a vendor, the vendor-hostname-pattern signal (7). Both are pinned.
        Case {
            row: "51.12 reverse DNS name naming a printer (name 8 + vendor pattern 7)",
            weight: 15,
            apply: |s| s.reverse_dns_name = "hp-laserjet.local".to_string(),
        },
    ];

    for case in cases {
        let mut present = signals();
        (case.apply)(&mut present);
        assert_eq!(
            confidence(&present),
            case.weight,
            "{}: the signal alone must score its own weight",
            case.row
        );

        // And it has to be that signal doing the work: with it removed the score is zero.
        assert_eq!(
            confidence(&signals()),
            0,
            "{}: the baseline without the signal is zero",
            case.row
        );
    }
}

#[test]
fn row_51_22_a_user_correction_moves_the_confidence_number_not_only_the_band() {
    // §51.22: the user's correction is a number change, not a label change. A device scored 20
    // (unknown) that the user calls a printer candidate must come out at the candidate line, and
    // a device scored 90 that the user calls unknown must come out below it - if the band moved
    // and the score did not, the card and the stored score would disagree.
    let mut weak = signals();
    weak.mdns_txt_model = "HP LaserJet M404".to_string();
    weak.mdns_txt_pdl = vec!["application/pdf".to_string()];
    let verdict = evaluate(&weak);
    assert_eq!(verdict.confidence, 16, "two mDNS TXT signals score 8 + 8");
    assert_eq!(verdict.band, Band::UnknownDevice);

    let corrected = apply_user_correction(
        &verdict,
        &UserCorrection {
            band: Band::PrinterCandidate,
            corrected_at_ms: 1_764_000_100_000,
        },
    );
    assert_eq!(corrected.band, Band::PrinterCandidate);
    assert_eq!(
        corrected.confidence, CANDIDATE_THRESHOLD,
        "§51.22: a correction up to candidate lifts the number to the candidate line, not just the band"
    );

    let mut strong = signals();
    strong.ipp_attributes_answered = true;
    strong.lpd_acked = true;
    strong.raw_greeting_has_pjl = true;
    let strong_verdict = evaluate(&strong);
    assert_eq!(
        strong_verdict.confidence, 100,
        "IPP 55 + LPD 25 + PJL 40 is 120, clamped to 100"
    );
    assert_eq!(strong_verdict.band, Band::ConfirmedPrinter);

    let demoted = apply_user_correction(
        &strong_verdict,
        &UserCorrection {
            band: Band::UnknownDevice,
            corrected_at_ms: 1_764_000_100_000,
        },
    );
    assert_eq!(demoted.band, Band::UnknownDevice);
    assert_eq!(
        demoted.confidence,
        CANDIDATE_THRESHOLD - 1,
        "§51.22: a correction down to unknown drops the number below the candidate line"
    );
    assert!(
        demoted.confidence < CANDIDATE_THRESHOLD && demoted.confidence < strong_verdict.confidence,
        "the number moved down, not only the band"
    );
    assert!(
        strong_verdict.confidence >= CONFIRMED_THRESHOLD,
        "the uncorrected verdict was in the confirmed band before the correction"
    );
}
