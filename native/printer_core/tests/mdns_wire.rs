//! mDNS decisions moved into the engine: the tests that used to live in `MdnsParsingTest.kt`,
//! plus tests for the dedupe, the resolve order and the plan, which had no test in Kotlin.
//!
//! The inputs are written out by hand, so every expected value is a literal. NsdManager itself
//! cannot run here; these cover everything decided after it reports.
//! Each test says in a line what it would catch.

use printer_core::discovery::mdns::{
    endpoint_path, interpret, merge_by_service_name, normalize_service_type, plan, protocol_flags,
    protocol_guess, results, txt_records_string, Run, ResolvedService, PRINT_SERVICE_TYPES,
};

fn types(list: &[&str]) -> Vec<String> {
    list.iter().map(|t| t.to_string()).collect()
}

fn kv(list: &[(&str, &str)]) -> Vec<(String, String)> {
    list.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect()
}

fn service(name: &str, kind: &str, host: &str, port: i32, txt: &[(&str, &str)]) -> ResolvedService {
    ResolvedService {
        service_name: name.into(),
        service_type: kind.into(),
        host_address: host.into(),
        port,
        txt: kv(txt),
        // These cases are about what a record says, not which interface it arrived on, so the
        // helper states the empty answer explicitly. Where it was heard is asserted by
        // `mdns::tests::a_merged_mdns_result_says_which_interface_it_came_from`, which builds its
        // own records with an interface on them.
        interface_address: String::new(),
    }
}

// ---- txt string ----

#[test]
fn txt_attributes_serialize_sorted_as_kv_pairs() {
    // Catches a changed sort or separator in the stored endpointTxtRecords string.
    let out = txt_records_string(&kv(&[
        ("rp", "/ipp/print"),
        ("ty", "HP LaserJet"),
        ("qtotal", "1"),
        ("note", "المكتب"),
    ]));
    assert_eq!("note=المكتب;qtotal=1;rp=/ipp/print;ty=HP LaserJet", out);
}

#[test]
fn empty_txt_attributes_produce_an_empty_string() {
    assert_eq!("", txt_records_string(&[]));
}

#[test]
fn txt_keys_sort_without_case_and_blank_keys_are_dropped() {
    // Catches a case-sensitive sort ("B" would come before "a") and a kept blank key.
    assert_eq!("a=1;B=2", txt_records_string(&kv(&[("B", "2"), ("a", "1"), ("  ", "x")])));
}

#[test]
fn names_sort_by_utf16_unit_like_kotlin_not_by_utf8_byte() {
    // U+1F5A8 (printer emoji, a surrogate pair 0xD83D..) sorts BEFORE U+FF21 in UTF-16 but AFTER
    // it in UTF-8 bytes. Catches a plain Rust string compare, which would swap these two.
    let merged = merge_by_service_name(&[
        service("\u{FF41}", "_ipp._tcp.", "10.0.0.1", 631, &[]),
        service("\u{1F5A8}", "_ipp._tcp.", "10.0.0.2", 631, &[]),
    ]);
    let names: Vec<&str> = merged.iter().map(|m| m.service_name.as_str()).collect();
    assert_eq!(vec!["\u{1F5A8}", "\u{FF41}"], names);
}

// ---- endpoint path ----

#[test]
fn absent_or_blank_rp_yields_no_path_guess() {
    assert_eq!("", endpoint_path(&types(&["_ipp._tcp."]), None));
    assert_eq!("", endpoint_path(&types(&["_ipp._tcp."]), Some("   ")));
}

#[test]
fn absolute_rp_is_used_as_is() {
    assert_eq!("/ipp/print", endpoint_path(&types(&["_ipp._tcp."]), Some("/ipp/print")));
    assert_eq!("/custom/queue", endpoint_path(&types(&["_printer._tcp."]), Some("/custom/queue")));
}

#[test]
fn relative_rp_gets_ipp_print_for_ipp_types() {
    // Catches the IPP type rule being lost: a relative rp would come out as "/print".
    assert_eq!("/ipp/print", endpoint_path(&types(&["_ipp._tcp."]), Some("ipp/print")));
    assert_eq!("/ipp/print", endpoint_path(&types(&["_ipps._tcp."]), Some("print")));
}

#[test]
fn relative_rp_on_non_ipp_types_gets_a_leading_slash() {
    assert_eq!("/print", endpoint_path(&types(&["_printer._tcp."]), Some("print")));
    assert_eq!("/queue", endpoint_path(&[], Some("queue")));
}

// ---- flags and guess ----

#[test]
fn ipp_type_claims_only_ipp() {
    // (ipp, raw, lpd, prints_documents)
    assert_eq!((true, false, false, true), protocol_flags(&types(&["_ipp._tcp."])));
}

#[test]
fn pdl_datastream_claims_only_raw() {
    assert_eq!((false, true, false, true), protocol_flags(&types(&["_pdl-datastream._tcp."])));
}

#[test]
fn both_types_give_both_flags() {
    assert_eq!(
        (true, true, false, true),
        protocol_flags(&types(&["_ipp._tcp.", "_pdl-datastream._tcp."]))
    );
}

#[test]
fn scanner_types_never_claim_printing() {
    // Catches a scanner being listed as a printer.
    assert_eq!((false, false, false, false), protocol_flags(&types(&["_scanner._tcp."])));
    assert_eq!((false, false, false, false), protocol_flags(&types(&["_uscan._tcp."])));
}

#[test]
fn web_is_never_claimed_from_mdns_types() {
    // Catches web=true leaking in for any asked-for type (a web UI needs a real probe).
    for kind in PRINT_SERVICE_TYPES {
        let merged = merge_by_service_name(&[service("X", kind, "10.0.0.1", 80, &[])]);
        assert!(!interpret(&merged[0]).web, "{kind}");
    }
}

#[test]
fn protocol_guess_follows_type_priority() {
    assert_eq!("IPP", protocol_guess(&types(&["_ipp._tcp."])));
    assert_eq!("IPPS", protocol_guess(&types(&["_ipps._tcp."])));
    assert_eq!("RAW", protocol_guess(&types(&["_pdl-datastream._tcp."])));
    assert_eq!("LEGACY", protocol_guess(&types(&["_printer._tcp."])));
    assert_eq!("", protocol_guess(&types(&["_scanner._tcp."])));
    // Ported from the dead PrinterNetworkTools.parseMdnsProtocolGuess tests: an unrelated type
    // names no protocol (that function said "UNKNOWN"; the live one says "").
    assert_eq!("", protocol_guess(&types(&["_http._tcp."])));
}

#[test]
fn ipps_wins_over_ipp_when_both_answered() {
    assert_eq!("IPPS", protocol_guess(&types(&["_ipp._tcp.", "_ipps._tcp."])));
}

// ---- merging ----

#[test]
fn same_name_across_types_merges_flags_types_and_txt() {
    // Catches a merge that loses one protocol, the priority order of the types, or the
    // first-wins rule for host and port.
    let merged = merge_by_service_name(&[
        service("Office Printer", "_ipp._tcp.", "192.168.1.50", 631, &[("rp", "ipp/print"), ("ty", "Office Printer")]),
        service("Office Printer", "_pdl-datastream._tcp.", "192.168.1.50", 9100, &[("qtotal", "1")]),
    ]);
    assert_eq!(1, merged.len());
    let printer = &merged[0];
    assert_eq!(types(&["_ipp._tcp.", "_pdl-datastream._tcp."]), printer.service_types);
    assert_eq!("192.168.1.50", printer.host_address);
    assert_eq!(631, printer.port);
    assert!(printer.txt.contains(&("rp".to_string(), "ipp/print".to_string())));
    assert!(printer.txt.contains(&("qtotal".to_string(), "1".to_string())));
    let said = interpret(printer);
    assert!(said.ipp && said.raw);
}

#[test]
fn types_come_out_in_priority_order_whatever_order_they_arrived() {
    // Catches arrival order leaking through: raw arrives first, ipp must still lead.
    let merged = merge_by_service_name(&[
        service("P", "_pdl-datastream._tcp.", "10.0.0.5", 9100, &[]),
        service("P", "_ipp._tcp.", "10.0.0.5", 631, &[]),
    ]);
    assert_eq!(types(&["_ipp._tcp.", "_pdl-datastream._tcp."]), merged[0].service_types);
    // The higher-priority entry is first, so its port wins too.
    assert_eq!(631, merged[0].port);
}

#[test]
fn an_unknown_type_is_kept_after_the_known_ones() {
    let merged = merge_by_service_name(&[
        service("P", "_http._tcp.", "10.0.0.5", 80, &[]),
        service("P", "_scanner._tcp.", "10.0.0.5", 80, &[]),
    ]);
    assert_eq!(types(&["_scanner._tcp.", "_http._tcp."]), merged[0].service_types);
}

#[test]
fn first_txt_value_wins_per_key_in_priority_order_and_blank_values_are_skipped() {
    // Catches a last-wins merge and a blank value hiding a real one.
    let merged = merge_by_service_name(&[
        service("P", "_pdl-datastream._tcp.", "h", 1, &[("ty", "from raw"), ("note", "x")]),
        service("P", "_ipp._tcp.", "h", 1, &[("ty", "from ipp"), ("note", "  ")]),
    ]);
    assert_eq!(kv(&[("ty", "from ipp"), ("note", "x")]), merged[0].txt);
}

#[test]
fn distinct_names_stay_distinct_and_sorted() {
    let merged = merge_by_service_name(&[
        service("B", "_pdl-datastream._tcp.", "10.0.0.3", 9100, &[]),
        service("A", "_ipp._tcp.", "10.0.0.2", 631, &[]),
    ]);
    let names: Vec<&str> = merged.iter().map(|m| m.service_name.as_str()).collect();
    assert_eq!(vec!["A", "B"], names);
}

#[test]
fn blank_host_entries_do_not_override_a_resolved_host() {
    let merged = merge_by_service_name(&[
        service("X", "_ipp._tcp.", "", 0, &[]),
        service("X", "_ipps._tcp.", "10.0.0.9", 443, &[]),
    ]);
    assert_eq!("10.0.0.9", merged[0].host_address);
    assert_eq!(443, merged[0].port);
}

#[test]
fn nothing_resolved_yields_nothing() {
    assert!(merge_by_service_name(&[]).is_empty());
    assert!(results(&[]).is_empty());
}

#[test]
fn blank_names_are_dropped_and_blank_hosts_are_not_listed() {
    // Catches a nameless record becoming a row, and a host-less one being listed.
    assert!(merge_by_service_name(&[service("  ", "_ipp._tcp.", "10.0.0.1", 631, &[])]).is_empty());
    assert!(results(&[service("NoHost", "_ipp._tcp.", "", 631, &[])]).is_empty());
}

// ---- interpretation (what the Kotlin mapper used to compute) ----

#[test]
fn an_ipp_service_is_interpreted_with_identity_and_no_extra_claims() {
    let said = &results(&[service(
        "HP Deskjet 2700",
        "_ipp._tcp.",
        "192.168.1.77",
        631,
        &[("rp", "/ipp/print"), ("ty", "HP Deskjet 2700"), ("note", "مكتب")],
    )])[0];
    assert_eq!("/ipp/print", said.endpoint_path);
    assert_eq!("IPP", said.protocol_guess);
    assert_eq!("note=مكتب;rp=/ipp/print;ty=HP Deskjet 2700", said.txt_records);
    assert_eq!("IPP (mDNS)", said.summary);
    assert_eq!("Printer candidate", said.device_kind);
    assert!(said.ipp && !said.raw && !said.web && said.prints_documents);
}

#[test]
fn a_scanner_only_service_makes_no_print_claim() {
    let said = &results(&[service("Scan Only", "_uscan._tcp.", "192.168.1.90", 80, &[("pdl", "application/pdf")])])[0];
    assert!(!said.ipp && !said.raw && !said.lpd && !said.web && !said.prints_documents);
    assert_eq!("Scanner (mDNS)", said.summary);
    assert_eq!("Scanner candidate", said.device_kind);
    assert_eq!("", said.protocol_guess);
}

#[test]
fn rp_wins_over_path_and_path_is_used_only_when_rp_is_absent() {
    // Catches the lookup order of the two TXT keys being swapped.
    let both = &results(&[service("A", "_printer._tcp.", "h", 515, &[("path", "second"), ("rp", "first")])])[0];
    assert_eq!("/first", both.endpoint_path);
    let only_path = &results(&[service("A", "_printer._tcp.", "h", 515, &[("path", "second")])])[0];
    assert_eq!("/second", only_path.endpoint_path);
}

// ---- normalisation ----

#[test]
fn service_type_normalisation_ignores_case_and_adds_one_trailing_dot() {
    assert_eq!("_ipp._tcp.", normalize_service_type("_IPP._TCP"));
    assert_eq!("_ipp._tcp.", normalize_service_type(" _ipp._tcp. "));
    assert_eq!("", normalize_service_type("   "));
}

// ---- plan, dedupe, resolve order (no Kotlin test existed for these) ----

#[test]
fn the_budget_is_clamped_to_2000_through_8000_and_split_in_half() {
    // Catches a changed clamp or split.
    let low = plan(10);
    assert_eq!((2000, 1000, 1000), (low.budget_ms, low.discovery_window_ms, low.resolve_budget_ms));
    let high = plan(60_000);
    assert_eq!((8000, 4000, 4000), (high.budget_ms, high.discovery_window_ms, high.resolve_budget_ms));
    let odd = plan(4001);
    assert_eq!((4001, 2000, 2001), (odd.budget_ms, odd.discovery_window_ms, odd.resolve_budget_ms));
    assert_eq!(1200, odd.resolve_attempt_ms);
}

#[test]
fn the_plan_asks_for_the_five_print_types_then_uscan() {
    // Catches a type dropped from the search, or the informational type moving.
    assert_eq!(
        types(&["_ipp._tcp.", "_ipps._tcp.", "_printer._tcp.", "_pdl-datastream._tcp.", "_scanner._tcp.", "_uscan._tcp."]),
        plan(4000).service_types
    );
}

#[test]
fn the_same_service_announced_twice_is_offered_once_and_type_variants_count_as_equal() {
    // Catches a changed dedupe key: the same name with the type written differently is the
    // same service; a different name or a different type is not.
    let mut run = Run::new();
    assert_eq!(0, run.offer("Office", "_ipp._tcp."));
    assert_eq!(-1, run.offer("Office", "_IPP._TCP"));
    assert_eq!(-1, run.offer("Office", " _ipp._tcp. "));
    assert_eq!(1, run.offer("Office", "_pdl-datastream._tcp."));
    assert_eq!(2, run.offer("Other", "_ipp._tcp."));
    assert_eq!(3, run.found_count());
}

#[test]
fn announcements_are_resolved_in_found_order_and_late_ones_are_still_reached() {
    // Catches a snapshot of the list at the start of resolving (the old queue walk saw
    // announcements added while it ran) and a changed order.
    let mut run = Run::new();
    run.offer("A", "_ipp._tcp.");
    run.offer("B", "_ipp._tcp.");
    assert_eq!(0, run.next_to_resolve());
    assert_eq!(1, run.next_to_resolve());
    assert_eq!(-1, run.next_to_resolve());
    run.offer("C", "_ipp._tcp.");
    assert_eq!(2, run.next_to_resolve());
    assert_eq!(-1, run.next_to_resolve());
}

#[test]
fn a_run_keeps_what_was_resolved_before_it_was_cut_short() {
    // The resolve window may end mid-way; finish still reports the ones already recorded.
    let mut run = Run::new();
    run.record_resolved(service("Done", "_ipp._tcp.", "10.0.0.1", 631, &[]));
    assert_eq!(1, run.resolved_count());
    let out = run.results();
    assert_eq!(1, out.len());
    assert_eq!("Done", out[0].service_name);
}

#[test]
fn the_bridge_json_shape_reads_into_a_resolved_service() {
    // The Kotlin bridge sends txt as [key, value] pairs. Catches a shape change on either side.
    let body = r#"{"serviceName":"P","serviceType":"_ipp._tcp.","hostAddress":"10.0.0.1","port":631,"txt":[["rp","ipp/print"],["ty","X"]]}"#;
    let parsed: ResolvedService = serde_json::from_str(body).unwrap();
    assert_eq!(service("P", "_ipp._tcp.", "10.0.0.1", 631, &[("rp", "ipp/print"), ("ty", "X")]), parsed);
}

#[test]
fn txt_keys_are_matched_exactly_so_an_upper_case_rp_is_not_read() {
    // Kotlin looked the keys up with an exact-case map get. Catches a case-insensitive lookup
    // starting to invent a path from "RP".
    let said = &results(&[service("A", "_printer._tcp.", "h", 515, &[("RP", "first")])])[0];
    assert_eq!("", said.endpoint_path);
}

// The registry is process-wide, so every assertion about it lives in this ONE test: separate tests
// would race each other through the shared state.
#[test]
fn only_one_run_at_a_time_and_a_stale_id_touches_nothing() {
    use printer_core::discovery::mdns as engine;
    // Catches two overlapping discoveries sharing state: the second is refused (id 0).
    let first = engine::begin();
    assert!(first > 0);
    assert_eq!(0, engine::begin(), "a second run while one is in flight must be refused");
    assert_eq!(0, engine::offer(first, "A", "_ipp._tcp."));
    // A caller with the wrong id (id 0 from a refusal, or a late callback) changes nothing.
    assert_eq!(-1, engine::offer(0, "Z", "_ipp._tcp."));
    assert_eq!(1, engine::found_count(first));
    engine::record_resolved(first, service("A", "_ipp._tcp.", "10.0.0.1", 631, &[]));
    // Finishing returns the results and frees the slot.
    assert_eq!(1, engine::finish(first).len());
    // Catches a finished run ending the run that started after it: the old id is stale now.
    let second = engine::begin();
    assert!(second > first);
    engine::end(first);
    assert_eq!(0, engine::offer(second, "B", "_ipp._tcp."), "a stale end must not end the new run");
    assert_eq!(-1, engine::offer(first, "C", "_ipp._tcp."), "a stale offer must not enter the new run");
    assert!(engine::finish(first).is_empty());
    // end() frees the slot even when nothing was finished (cancellation path), twice is harmless.
    engine::end(second);
    engine::end(second);
    let third = engine::begin();
    assert!(third > second);
    engine::end(third);
}
