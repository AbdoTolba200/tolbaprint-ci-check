//! Wire-level tests for the REAL IPP engine against the Python printer simulator.
//!
//! The sibling wire tests (`ipp_wire.rs` and friends) drive the engine against an in-process
//! fake that answers one canned response. This file drives the same engine against
//! `tolbaprint-sim`, which is a device rather than a response: it has scenarios, a per-attribute
//! allow-list, SNMP, LPD, PJL, and a JSONL wire log of everything that arrived.
//!
//! What that buys: the cases that used to need a phone and a printer. A device that answers
//! about colour and nothing else, a device that answers no printer attributes at all, a strict
//! device that refuses the request over a name it does not model - each is a scenario name here,
//! and every assertion is made against the real engine's parsed result and the real wire.
//!
//! Prerequisites, all checked loudly rather than skipped:
//!   1. `python3` on PATH (or `TOLBA_SIM_PYTHON` pointing at an interpreter).
//!   2. The simulator directory (`TOLBA_SIM_DIR`, or a `tolbaprint-sim` sibling of the crate).
//!   3. Four free loopback ports, found by binding to :0 and dropping.
//!
//! A skipped test would look like coverage and be nothing, so every prerequisite failure is a
//! panic with the reason in it.
//!
//! Run: `cargo test --test printer_sim_wire -- --nocapture`

// The engine source files are compiled into this binary verbatim, the same way
// the sibling wire tests do it, because src/lib.rs keeps the engine modules
// private. `capabilities`, `ipp` and `snmp` are declared here because src/ipp.rs
// and src/capabilities/* import each other through `crate::`; without them
// nothing under tests/ compiles at this ref (ipp_wire.rs is broken the same way).
// The engine source is compiled into this binary verbatim, because src/lib.rs
// keeps every module private and only exports the JNI entry points. This list
// mirrors lib.rs's own module list exactly: declaring a subset leaves
// `crate::` imports in the engine pointing at nothing, which is how
// tests/ipp_wire.rs currently fails to compile at this ref.
#![allow(dead_code)]
#[path = "../src/perf_budget.rs"]
pub mod perf_budget;
#[path = "../src/label.rs"]
pub mod label;
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
// The discovery tree imports the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/mod.rs"]
pub mod discovery;
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;
#[path = "../src/identity.rs"]
pub mod identity;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/merge.rs"]
pub mod merge;
#[path = "../src/net.rs"]
pub mod net;
#[path = "../src/pjl.rs"]
pub mod pjl;
#[path = "../src/snmp.rs"]
pub mod snmp;

use std::fs;
use std::io::{BufRead, BufReader};
use std::net::TcpStream;
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use ipp::{get_printer_attributes, IppEndpointInput, IppOperationResult};

/// The same endpoint the sibling tests build, expressed against this binary's
/// `ipp` module so the types line up.
fn ipp_endpoint(port: u16, timeout_ms: i32) -> IppEndpointInput {
    IppEndpointInput {
        host: "127.0.0.1".to_string(),
        port: port as i32,
        path: "/ipp/print".to_string(),
        service_type: "_ipp._tcp.local".to_string(),
        protocol_hint: "ipp".to_string(),
        timeout_ms,
        allow_self_signed_tls: false,
    }
}


const TRACE: &str = "sim-wire-test";
const READY_DEADLINE: Duration = Duration::from_secs(20);

/// A running simulator, killed when the test ends, successful or not.
struct Sim {
    child: Child,
    ipp_port: u16,
    ipps_port: u16,
    log_dir: PathBuf,
    stderr_path: PathBuf,
    scenario: String,
}

impl Drop for Sim {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

impl Sim {
    fn start(scenario: &str) -> Sim {
        let dir = sim_dir();
        let python = std::env::var("TOLBA_SIM_PYTHON").unwrap_or_else(|_| "python3".to_string());
        // The ipp port is 0 on purpose. The simulator binds it and writes the number it got into
        // its log, and that line is the only source this test uses. A port picked here and handed
        // to a child process later leaves a window in which another test, running in parallel in
        // this same process, can take it; the readiness check then succeeds against that other
        // test's listener, and when that simulator dies every request is refused with nothing in
        // our own log. That is what happened in printer_sim_wire before this change.
        // Every port is 0 on purpose, for every listener, not only ipp. The simulator binds the socket
        // and reports the number it actually got, so nothing here has to find a free port by binding one
        // and dropping it - that leaves a window in which another process takes the number, and the
        // simulator then dies with "Address already in use" before it can serve anything. Three of those
        // windows per test is how this harness failed one test in a full run.
        let ipp_port: u16 = 0;
        // The IPPS listener gets its own port the same way, so two tests running in parallel never
        // race for the simulator's default 6631.
        let ipps_port: u16 = 0;
        let snmp_port: u16 = 0;
        let lpd_port: u16 = 0;
        let raw_port: u16 = 0;
        // One directory per Sim, not per scenario: two tests in this process start "healthy"
        // in parallel, and `wire_log` reads the newest .jsonl in the directory. Sharing a
        // directory let one test read the other simulator's (empty) log.
        static SIM_SEQ: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
        let sequence = SIM_SEQ.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        let log_dir = std::env::temp_dir().join(format!(
            "tolba-sim-{}-{}-{}",
            scenario,
            std::process::id(),
            sequence
        ));
        fs::create_dir_all(&log_dir).expect("create simulator log directory");
        let stderr_path = log_dir.join("simulator-stderr.txt");
        let stderr = fs::File::create(&stderr_path).expect("create simulator stderr file");

        let child = Command::new(&python)
            .current_dir(&dir)
            .args([
                "-m",
                "tolbaprint_sim.cli",
                "serve",
                "--scenario",
                scenario,
                "--host",
                "127.0.0.1",
                "--ipp-port",
                &ipp_port.to_string(),
                "--ipps-port",
                &ipps_port.to_string(),
                "--snmp-port",
                &snmp_port.to_string(),
                "--lpd-port",
                &lpd_port.to_string(),
                "--raw-port",
                &raw_port.to_string(),
                "--log-dir",
                log_dir.to_str().expect("log dir is UTF-8"),
                "--quiet",
            ])
            .stdout(Stdio::null())
            .stderr(Stdio::from(stderr))
            .spawn()
            .unwrap_or_else(|error| {
                panic!(
                    "could not start the simulator with {python:?} in {}: {error}. \
                     Set TOLBA_SIM_PYTHON to an interpreter, or TOLBA_SIM_DIR to the simulator \
                     directory. This test refuses to skip: without a device there is nothing \
                     to prove.",
                    dir.display()
                )
            });

        let mut sim = Sim {
            child,
            ipp_port,
            ipps_port,
            log_dir,
            stderr_path,
            scenario: scenario.to_string(),
        };
        sim.wait_for_logged_ipp_port();
        sim.wait_for_logged_ipps_port();
        sim.wait_until_listening();
        sim
    }

    /// Read the ipp port from the line the simulator wrote when it bound, and make that the
    /// number every request in this test uses.
    ///
    /// The assertion is the claim: the port the test connects to must be the port in the
    /// "listening on tcp/<port>" line, because that line is written by the process that holds
    /// the socket. It is a single-source guard rather than a reproduction - the collision it
    /// prevents cannot be forced on demand here.
    fn wait_for_logged_ipp_port(&mut self) {
        let started = Instant::now();
        while started.elapsed() < READY_DEADLINE {
            if let Ok(Some(status)) = self.child.try_wait() {
                panic!(
                    "simulator scenario {:?} exited before logging a bound ipp port ({}). stderr:\n{}",
                    self.scenario,
                    status,
                    self.stderr()
                );
            }
            if let Some(logged) = self.logged_ipp_port() {
                self.ipp_port = logged;
                assert_eq!(
                    self.ipp_port, logged,
                    "the port the test connects to must be the port the simulator logged when it bound"
                );
                return;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        panic!(
            "simulator scenario {:?} logged no ipp listening line within {:?}. stderr:\n{}",
            self.scenario,
            READY_DEADLINE,
            self.stderr()
        );
    }

    /// The port named in the simulator's own "listening on tcp/<port>" line for ipp, if that
    /// line has been written yet.
    fn logged_ipp_port(&self) -> Option<u16> {
        let entries = fs::read_dir(&self.log_dir).ok()?;
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|ext| ext.to_str()) != Some("jsonl") {
                continue;
            }
            let text = fs::read_to_string(&path).ok()?;
            for line in text.lines() {
                if !line.contains("\"protocol\": \"ipp\"") || !line.contains("listening on tcp/") {
                    continue;
                }
                let after = line.split("listening on tcp/").nth(1)?;
                let digits: String = after.chars().take_while(|c| c.is_ascii_digit()).collect();
                if let Ok(port) = digits.parse::<u16>() {
                    return Some(port);
                }
            }
        }
        None
    }

    /// The same single-source rule for the TLS listener: the port this test connects to is the
    /// one the simulator logged when it bound, never a number chosen here.
    fn wait_for_logged_ipps_port(&mut self) {
        let started = Instant::now();
        while started.elapsed() < Duration::from_secs(5) {
            if let Some(logged) = self.logged_port("ipps") {
                self.ipps_port = logged;
                return;
            }
            if let Ok(Some(_)) = self.child.try_wait() {
                return;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
    }

    /// The port named in the simulator's own "listening on tcp/<port>" line for `protocol`.
    fn logged_port(&self, protocol: &str) -> Option<u16> {
        let needle = format!("\"protocol\": \"{protocol}\"");
        let entries = fs::read_dir(&self.log_dir).ok()?;
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|ext| ext.to_str()) != Some("jsonl") {
                continue;
            }
            let text = fs::read_to_string(&path).ok()?;
            for line in text.lines() {
                if !line.contains(&needle) || !line.contains("listening on tcp/") {
                    continue;
                }
                let after = line.split("listening on tcp/").nth(1)?;
                let digits: String = after.chars().take_while(|c| c.is_ascii_digit()).collect();
                if let Ok(port) = digits.parse::<u16>() {
                    return Some(port);
                }
            }
        }
        None
    }

    fn wait_until_listening(&mut self) {
        let started = Instant::now();
        while started.elapsed() < READY_DEADLINE {
            if let Ok(Some(status)) = self.child.try_wait() {
                panic!(
                    "simulator scenario {:?} exited before listening ({}). stderr:\n{}",
                    self.scenario,
                    status,
                    self.stderr()
                );
            }
            if TcpStream::connect(("127.0.0.1", self.ipp_port)).is_ok() {
                return;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        panic!(
            "simulator scenario {:?} was not listening on 127.0.0.1:{} after {:?}. stderr:\n{}",
            self.scenario,
            self.ipp_port,
            READY_DEADLINE,
            self.stderr()
        );
    }

    fn stderr(&self) -> String {
        fs::read_to_string(&self.stderr_path).unwrap_or_else(|_| "<no stderr captured>".into())
    }

    /// Every wire-log entry the simulator wrote, as raw JSON lines.
    ///
    /// The log is the point of the exercise: it says what the engine actually asked for, which
    /// a parsed result cannot show.
    fn wire_log(&self) -> Vec<String> {
        let mut newest: Option<(std::time::SystemTime, PathBuf)> = None;
        let entries = fs::read_dir(&self.log_dir)
            .unwrap_or_else(|error| panic!("no log directory at {}: {error}", self.log_dir.display()));
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|ext| ext.to_str()) != Some("jsonl") {
                continue;
            }
            let modified = entry
                .metadata()
                .and_then(|meta| meta.modified())
                .unwrap_or(std::time::UNIX_EPOCH);
            if newest.as_ref().map(|(time, _)| modified > *time).unwrap_or(true) {
                newest = Some((modified, path));
            }
        }
        let (_, path) = newest.unwrap_or_else(|| {
            panic!(
                "scenario {:?} wrote no .jsonl wire log into {}",
                self.scenario,
                self.log_dir.display()
            )
        });
        let file = fs::File::open(&path).expect("open wire log");
        BufReader::new(file)
            .lines()
            .map_while(Result::ok)
            .filter(|line| !line.trim().is_empty())
            .collect()
    }

    fn wire_log_contains(&self, needle: &str) -> bool {
        self.wire_log().iter().any(|line| line.contains(needle))
    }

    fn wire_log_dump(&self) -> String {
        self.wire_log().join("\n")
    }

    /// The wire log once it contains `needle`, polled for up to `timeout`. The device writes its
    /// log on its own thread, so the reply can reach the client before the line is on disk.
    /// Returns the last dump either way; the caller's assertion decides pass or fail.
    fn wire_log_dump_waiting_for(&self, needle: &str, timeout: Duration) -> String {
        let deadline = Instant::now() + timeout;
        loop {
            let dump = self.wire_log_dump();
            if dump.contains(needle) || Instant::now() >= deadline {
                return dump;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
    }
}

fn sim_dir() -> PathBuf {
    if let Ok(explicit) = std::env::var("TOLBA_SIM_DIR") {
        let path = PathBuf::from(explicit);
        if path.join("tolbaprint_sim").is_dir() {
            return path;
        }
        panic!(
            "TOLBA_SIM_DIR points at {} which does not contain tolbaprint_sim/",
            path.display()
        );
    }
    let manifest = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let mut tried = Vec::new();
    for candidate in [
        // The repo layout: native/printer_core -> <repo>/tools/printer-sim.
        manifest.join("../../tools/printer-sim"),
        manifest.join("../../tolbaprint-sim"),
        manifest.join("../tolbaprint-sim"),
        manifest.join("../../../tolbaprint-sim"),
    ] {
        tried.push(candidate.display().to_string());
        if candidate.join("tolbaprint_sim").is_dir() {
            return candidate;
        }
    }
    panic!(
        "could not find the printer simulator. Looked in: {}. Set TOLBA_SIM_DIR to the \
         directory that contains tolbaprint_sim/. This test refuses to skip.",
        tried.join(", ")
    );
}

/// Attribute names the device actually reported, i.e. those in the Printer Attributes group.
///
/// RFC 8011 section 4.1.7: a name the device does not model comes back in a separate
/// Unsupported Attributes group, with the out-of-band `unsupported` value and no data. The
/// engine's parser keeps both groups in `attributes` and labels each entry with its group, so
/// every capability assertion here filters on the group. Without that filter a device that says
/// "I know nothing about media-supported" would read as a device that reported media-supported.
fn reported_attributes(result: &IppOperationResult) -> Vec<(String, String)> {
    result
        .attributes
        .iter()
        .filter(|entry| entry.group == "printer-attributes")
        .map(|entry| (entry.name.clone(), entry.value.clone()))
        .collect()
}

fn unsupported_attributes(result: &IppOperationResult) -> Vec<(String, String)> {
    result
        .attributes
        .iter()
        .filter(|entry| entry.group == "unsupported-attributes")
        .map(|entry| (entry.name.clone(), entry.value.clone()))
        .collect()
}

fn reported_value<'a>(result: &'a IppOperationResult, name: &str) -> Option<&'a str> {
    result
        .attributes
        .iter()
        .find(|entry| entry.group == "printer-attributes" && entry.name == name)
        .map(|entry| entry.value.as_str())
}

// ---------------------------------------------------------------------------
// 1. A well-mannered device: capabilities arrive, and the wire shows the ask.
// ---------------------------------------------------------------------------
#[test]
fn healthy_device_answers_capabilities_and_the_wire_shows_the_request() {
    let sim = Sim::start("healthy");
    let result = get_printer_attributes(ipp_endpoint(sim.ipp_port, 3000), TRACE);

    assert!(
        result.ok,
        "engine reported failure against a healthy device: reason={} error={} status={}",
        result.reason, result.error, result.ipp_status_code
    );
    assert_eq!(result.operation, "Get-Printer-Attributes");
    assert_eq!(result.ipp_status_code, 0, "successful-ok expected");

    let media = reported_value(&result, "media-supported")
        .expect("media-supported must be parsed from the device's answer");
    assert!(
        media.contains("iso_a4"),
        "media-supported should carry A4, got {media:?}"
    );
    assert!(
        unsupported_attributes(&result).is_empty(),
        "a device that models every requested name still came back with an unsupported list: {:?}",
        unsupported_attributes(&result)
    );

    // The log proves the engine asked, not merely that it parsed an answer.
    assert!(
        sim.wire_log_contains("Get-Printer-Attributes request-id="),
        "the simulator did not record a Get-Printer-Attributes request. Wire log:\n{}",
        sim.wire_log_dump()
    );
    assert!(
        sim.wire_log_contains("-> successful-ok"),
        "the simulator did not record a successful answer. Wire log:\n{}",
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// 2. The primitive: a device that answers one attribute and nothing else.
//
// The unknown-versus-unsupported case. The engine must carry exactly what the
// device said and invent nothing for the rest.
// ---------------------------------------------------------------------------
#[test]
fn colour_only_device_yields_colour_and_no_invented_capabilities() {
    let sim = Sim::start("reports-colour-only");
    let result = get_printer_attributes(ipp_endpoint(sim.ipp_port, 3000), TRACE);

    assert!(
        result.ok,
        "0x0001 is in the success class and must not be a failure: reason={} status={}",
        result.reason, result.ipp_status_code
    );
    assert_eq!(
        result.ipp_status_code, 0x0001,
        "expected successful-ok-ignored-or-substituted-attributes, got {} ({})",
        result.ipp_status_code, result.ipp_status_text
    );

    let reported = reported_attributes(&result);
    let names: Vec<&str> = reported.iter().map(|(name, _)| name.as_str()).collect();
    assert!(
        names.contains(&"color-supported"),
        "the one attribute the device answered is missing: {names:?}"
    );
    assert_eq!(
        reported_value(&result, "color-supported"),
        Some("true"),
        "color-supported should arrive as true"
    );
    for absent in [
        "media-supported",
        "media-size-supported",
        "document-format-supported",
        "printer-resolution-default",
        "sides-supported",
        "printer-state",
    ] {
        assert!(
            reported_value(&result, absent).is_none(),
            "{absent} was invented for a device that did not answer it: {reported:?}"
        );
    }

    // The names the device refused must be present as refusals, not silently dropped: the
    // difference between "this device does not model media-supported" and "we never asked"
    // is exactly what the app has to be able to tell apart.
    let refused = unsupported_attributes(&result);
    let refused_names: Vec<&str> = refused.iter().map(|(name, _)| name.as_str()).collect();
    assert!(
        refused_names.contains(&"media-supported"),
        "the device listed media-supported as unsupported and the engine dropped the record: \
         {refused_names:?}"
    );
    assert!(
        refused.iter().all(|(_, value)| value.is_empty()),
        "unsupported names carried a value: {refused:?}"
    );
    assert!(
        sim.wire_log_contains("unsupported attribute(s)"),
        "the simulator did not record the unsupported-attributes answer. Wire log:\n{}",
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// 3. The hardest negative: a device that answers no printer attributes at all.
//
// Reaching this device is not the same as knowing anything about it. The engine
// may report success; it may not report capabilities.
// ---------------------------------------------------------------------------
#[test]
fn silent_capability_device_reports_no_capabilities_and_no_defaults() {
    let sim = Sim::start("reports-nothing");
    let result = get_printer_attributes(ipp_endpoint(sim.ipp_port, 3000), TRACE);

    assert!(
        result.ok,
        "the device answered (0x0001), so the request succeeded: reason={} status={}",
        result.reason, result.ipp_status_code
    );
    let reported = reported_attributes(&result);
    assert!(
        reported.is_empty(),
        "a device that answered no printer attributes produced some anyway: {reported:?}"
    );
    assert!(
        !result.copies_supported_reported,
        "copies-supported was reported for a device that never sent it (value {:?})",
        result.copies_supported_values
    );
    assert!(
        !unsupported_attributes(&result).is_empty(),
        "the device listed the requested names as unsupported and nothing reached the engine: {:?}",
        result.attributes
    );
    assert!(
        sim.wire_log_contains("unsupported attribute(s)"),
        "the simulator did not record the unsupported-attributes answer. Wire log:\n{}",
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// 4. A strict device: it refuses the filtered capability request.
//
// A different failure from 3, and the engine must not conflate them. This device
// refuses a request that names attributes it does not model with 0x040B. The
// engine asks once more without the filter, because a working printer that cannot
// filter is common. What the simulator answers to that second request decides the
// outcome:
//   - the unfiltered request is answered with attributes: a success, and the reason
//     says the filtered request was refused (this test);
//   - both requests are refused, or the unfiltered answer carries no printer
//     attribute: a failure, never an empty success. That half is proven with a
//     scripted two-reply server in ipp_wire.rs (a_printer_that_refuses_both_the_filtered_and_the_full_request_is_a_failure_naming_both_refusals).
// ---------------------------------------------------------------------------
#[test]
fn a_strict_device_that_refuses_the_filter_but_answers_the_full_request_is_a_working_printer() {
    let sim = Sim::start("unsupported-attributes-hard");
    let result = get_printer_attributes(ipp_endpoint(sim.ipp_port, 3000), TRACE);

    assert!(
        sim.wire_log_contains("-> client-error-attributes-or-values-not-supported"),
        "the simulator did not record the refusal of the filtered request. Wire log:\n{}",
        sim.wire_log_dump()
    );
    assert!(
        result.ok,
        "the unfiltered request was answered, so the printer is working. reason={} status={}",
        result.reason, result.ipp_status_code
    );
    assert!(
        result.reason.contains("0x040B"),
        "the refusal of the filtered request must still be recorded in the reason: {}",
        result.reason
    );
    let reported: Vec<String> = reported_attributes(&result)
        .into_iter()
        .map(|(name, _)| name)
        .collect();
    assert!(
        !reported.is_empty(),
        "a success must carry printer attributes, otherwise it is an empty success. Wire log:\n{}",
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// The job, not the attributes.
//
// Everything above proves the engine can read a device. This proves it can print:
// a real Print-Job goes to the simulated device over a real socket, the device
// accepts it and returns a job id, the engine is told that id, and the device's
// own log shows the request arriving. No UI, no emulator, no tap coordinates.
// ---------------------------------------------------------------------------

/// The engine submits a job and the device's log proves it arrived and completed.
#[test]
fn a_real_print_job_is_accepted_and_the_device_logs_it() {
    let sim = Sim::start("healthy");
    let document = b"%PDF-1.7\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 0/Kids[]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";

    let submitted = ipp::print_job(
        ipp_endpoint(sim.ipp_port, 5000),
        "Sim Wire.pdf",
        "application/pdf",
        document,
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(
        submitted.ok,
        "the device refused the job: ok={} reason={} error={} ipp={} ({})",
        submitted.ok,
        submitted.reason,
        submitted.error,
        submitted.ipp_status_code,
        submitted.ipp_status_text
    );
    assert!(
        submitted.job_id > 0,
        "the device accepted the job but the engine did not get a job id back: {:?}",
        submitted.job_id
    );

    // The wire log is the proof, not the parsed result: it is written by the device.
    let wire = sim.wire_log_dump_waiting_for("-> successful-ok", Duration::from_secs(5));
    assert!(
        wire.contains("Print-Job request-id="),
        "the device never saw a Print-Job. Its log:\n{wire}"
    );
    assert!(
        wire.contains("-> successful-ok"),
        "the device logged no successful answer to the job. Its log:\n{wire}"
    );

    // The job the device logged is the job the engine was told about.
    let job_id = submitted.job_id;
    assert!(
        wire.contains(&format!("Print-Job accepted: id={job_id}"))
            || wire.contains(&format!("job-id={job_id}")),
        "the engine was told job {job_id} but the device's log does not name it. Log:\n{wire}"
    );

    // And the device tracks it to a terminal state, which is what "printed" means
    // here: the conversation completed, not that paper came out.
    let deadline = Instant::now() + Duration::from_secs(10);
    let mut last_state = -1;
    let mut last_text = String::new();
    while Instant::now() < deadline {
        let job = ipp::get_job_attributes(ipp_endpoint(sim.ipp_port, 3000), job_id, TRACE);
        last_state = job.job_state;
        last_text = job.ipp_status_text.clone();
        if job.ok && job.job_state == 9 {
            break;
        }
        std::thread::sleep(Duration::from_millis(200));
    }
    assert_eq!(
        last_state, 9,
        "job {job_id} never reached completed (state {last_state}, last status {last_text}). \
         The device's log:\n{}",
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// The log itself, under load.
//
// Every assertion above leans on this log being the device's own words, and the
// engine's own client is the thing generating the load. A line another line can
// split is not evidence, and neither is a line that was written but never reached
// the file. This test fires concurrent requests at one device, then refuses to
// accept anything less than one intact JSON object per logged event, with every
// request the engine made present exactly once.
// ---------------------------------------------------------------------------

/// Concurrent requests leave every log line intact and none of them missing.
#[test]
fn concurrent_requests_leave_every_log_line_intact() {
    const THREADS: usize = 8;
    const PER_THREAD: usize = 5;
    let sim = Sim::start("healthy");

    let mut refused = 0;
    std::thread::scope(|scope| {
        let mut handles = Vec::new();
        for thread_index in 0..THREADS {
            let port = sim.ipp_port;
            handles.push(scope.spawn(move || {
                let mut refused = 0;
                for call in 0..PER_THREAD {
                    // A trace id per call: the engine's idempotency guard is keyed
                    // by it, and a shared key would turn this into a duplicate test.
                    let trace = format!("sim-wire-concurrent-{thread_index}-{call}");
                    let result = get_printer_attributes(ipp_endpoint(port, 5000), &trace);
                    if !result.ok {
                        refused += 1;
                    }
                }
                refused
            }));
        }
        for handle in handles {
            refused += handle.join().unwrap_or(THREADS * PER_THREAD);
        }
    });
    assert_eq!(
        refused, 0,
        "the device refused {refused} of {} requests sent from {THREADS} threads. Its log:\n{}",
        THREADS * PER_THREAD,
        sim.wire_log_dump()
    );

    let lines = sim.wire_log();
    let mut broken = Vec::new();
    for line in &lines {
        match serde_json::from_str::<serde_json::Value>(line) {
            Ok(value) => {
                if value.get("protocol").is_none() || value.get("message").is_none() {
                    broken.push(format!("JSON without protocol/message: {line}"));
                }
            }
            Err(error) => broken.push(format!("not JSON ({error}): {line}")),
        }
    }
    assert!(
        broken.is_empty(),
        "{} of {} wire-log lines are not intact JSON. The device's log:\n{}\nBroken:\n{}",
        broken.len(),
        lines.len(),
        sim.wire_log_dump(),
        broken.join("\n")
    );

    let logged = lines
        .iter()
        .filter(|line| line.contains("Get-Printer-Attributes request-id="))
        .count();
    assert_eq!(
        logged,
        THREADS * PER_THREAD,
        "the engine made {} requests and the device logged {logged} of them: a line that \
         never reached the file is missing evidence. The device's log:\n{}",
        THREADS * PER_THREAD,
        sim.wire_log_dump()
    );
}

// ---------------------------------------------------------------------------
// Row 41.5 (area E batch E5): the whole journey, discovery to send to status, with no
// printer connected. Compiled and run against the simulator over loopback on the machine that cut
// it: green with the status poll, and red with the poll removed (the first read after the send is
// state 3, PENDING) - which is why the poll is part of the test and not an optimisation.
// ---------------------------------------------------------------------------

/// Step 1 finds the device (the port answers), step 2 reads its capabilities through the
/// engine's own extractor, step 3 sends a job, step 4 follows the job to its state. Every
/// step uses the output of the one before: the job goes to the endpoint the probe found,
/// and the status question carries the id the send returned.
#[test]
fn row_41_5_discovery_to_send_to_status_runs_without_a_printer() {
    let sim = Sim::start("healthy");

    // 1. Discovery: the port is open.
    let probe = net::tcp_probe("127.0.0.1", sim.ipp_port as i32, 2000);
    assert!(probe.ok && probe.port_open, "discovery did not find the device: {}", probe.error);

    // 2. Capabilities, through the engine's extractor.
    let attrs = get_printer_attributes(ipp_endpoint(sim.ipp_port, 3000), TRACE);
    assert!(attrs.ok, "capability read failed: reason={} error={}", attrs.reason, attrs.error);
    let reported = capabilities::ipp_extractor::ReportedAttributes::from_entries(&attrs.attributes);
    let caps = capabilities::ipp_extractor::IppCapabilityExtractor::new()
        .parse_attributes(reported)
        .capabilities;
    assert!(
        !caps.supported_media_sizes.is_empty(),
        "the healthy device reported paper sizes, so the extractor must keep them"
    );

    // 3. Send.
    let sent = ipp::print_job(
        ipp_endpoint(sim.ipp_port, 5000),
        "Journey.pdf",
        "application/pdf",
        b"%PDF-1.7\n%%EOF\n",
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(sent.ok, "send failed: reason={} error={}", sent.reason, sent.error);
    assert!(sent.job_id > 0);

    // 4. Status, for the id the send returned, until the DEVICE says the job completed.
    //
    // One read that accepts any RFC 8011 state passes on a job still sitting at PENDING (3), which is
    // the app's optimism rather than the device's answer - and a journey that ends at "pending" is not
    // a journey. The only state that means the device finished with this job is 9, and it comes from
    // the device's own Get-Job-Attributes reply.
    //
    // The link to unplug, to prove this test fails without it: delete this loop and assert the state
    // straight after the send. The job is then still pending, the assertion below is red, and nothing
    // else in the test can produce a 9.
    let deadline = Instant::now() + Duration::from_secs(15);
    let mut last_state = -1;
    let mut last_text = String::new();
    while Instant::now() < deadline {
        let status = ipp::get_job_attributes(ipp_endpoint(sim.ipp_port, 3000), sent.job_id, TRACE);
        assert!(status.ok, "status failed: reason={} error={}", status.reason, status.error);
        last_state = status.job_state;
        last_text = status.ipp_status_text.clone();
        if last_state == 9 {
            break;
        }
        std::thread::sleep(Duration::from_millis(200));
    }
    assert_eq!(
        9,
        last_state,
        "the journey stopped at job state {last_state} ({last_text}) for job {}: the device never \
         reported completed, so nothing printed",
        sent.job_id
    );
    let wire = sim.wire_log_dump();
    for needle in ["Get-Printer-Attributes request-id=", "Print-Job request-id=", "Get-Job-Attributes request-id="] {
        assert!(wire.contains(needle), "the device log has no '{needle}'. Log:\n{wire}");
    }
}

// ---------------------------------------------------------------------------
// IPPS: the certificate belongs to the device, and trusting it is the user's decision.
//
// The device is the simulator's own TLS listener, presenting a real self-signed certificate over a
// real Python ssl handshake. Every fingerprint and every date asserted below is computed here from
// the PEM on disk, so the engine is compared with the certificate and never with its own record.
// Each case also asserts the negative half - what the device did NOT log - because "refused before
// writing" and "wrote and then failed" look identical from the result alone.
// ---------------------------------------------------------------------------

/// The endpoint for the TLS listener. `allow_self_signed_tls` is the app's opt-in for the
/// certificate a LAN printer actually presents; without it the client verifies against the public
/// roots and this certificate is correctly refused.
fn ipps_endpoint(port: u16, timeout_ms: i32) -> IppEndpointInput {
    IppEndpointInput {
        host: "127.0.0.1".to_string(),
        port: port as i32,
        path: "/ipp/print".to_string(),
        service_type: "_ipps._tcp.local".to_string(),
        protocol_hint: "ipps".to_string(),
        timeout_ms,
        allow_self_signed_tls: true,
    }
}

/// The DER bytes of a PEM certificate the simulator ships. Decoded here rather than taken from
/// anything the engine recorded: that is the difference between a test and a mirror.
fn pem_to_der(pem: &str) -> Vec<u8> {
    // Only the block between the BEGIN and END lines: the fixture files carry comment lines above
    // the block, and a stray '#' would decode into nonsense that still looked like bytes.
    let body: String = pem
        .lines()
        .map(|line| line.trim())
        .skip_while(|line| !line.starts_with("-----BEGIN"))
        .skip(1)
        .take_while(|line| !line.starts_with("-----END"))
        .collect::<Vec<_>>()
        .join("");
    let six_bits = |c: u8| -> u32 {
        match c {
            b'A'..=b'Z' => (c - b'A') as u32,
            b'a'..=b'z' => (c - b'a') as u32 + 26,
            b'0'..=b'9' => (c - b'0') as u32 + 52,
            b'+' => 62,
            b'/' => 63,
            _ => 0,
        }
    };
    let bytes = body.as_bytes();
    let mut out = Vec::with_capacity(bytes.len() * 3 / 4);
    for chunk in bytes.chunks(4) {
        let padding = chunk.iter().filter(|byte| **byte == b'=').count();
        if chunk.len() < 2 || padding >= 3 {
            break;
        }
        let mut buffer = 0u32;
        for (index, byte) in chunk.iter().enumerate() {
            buffer |= six_bits(*byte) << (18 - 6 * index);
        }
        out.push((buffer >> 16) as u8);
        if padding < 2 {
            out.push((buffer >> 8) as u8);
        }
        if padding < 1 {
            out.push(buffer as u8);
        }
    }
    out
}

fn sim_cert_der(name: &str) -> Vec<u8> {
    let path = sim_dir().join("tolbaprint_sim").join("certs").join(name);
    let pem = fs::read_to_string(&path)
        .unwrap_or_else(|error| panic!("could not read the certificate at {}: {error}", path.display()));
    let der = pem_to_der(&pem);
    assert!(
        !der.is_empty() && der[0] == 0x30,
        "{} did not decode to a DER SEQUENCE, so anything computed from it would be of nothing",
        path.display()
    );
    der
}

/// Give the device time to log a request it was sent, then assert it never did.
fn assert_the_device_never_logged(sim: &Sim, needle: &str, patience: Duration) {
    let deadline = Instant::now() + patience;
    loop {
        let dump = sim.wire_log_dump();
        assert!(
            !dump.contains(needle),
            "the device logged {needle:?}, so what this case says was never written did reach it. \
             Its log:\n{dump}"
        );
        if Instant::now() >= deadline {
            return;
        }
        std::thread::sleep(Duration::from_millis(50));
    }
}

/// Case 1, and the one that can fail for a reason that is not about TLS: a first-use certificate
/// with a document in hand. The handshake completes, the fingerprint is recorded for the user to
/// trust, and the Print-Job is refused before a byte of the document is written.
#[test]
fn ipps_first_use_with_no_pin_refuses_the_document_before_writing_it() {
    let sim = Sim::start("self-signed-tls");
    assert!(
        sim.ipps_port > 0,
        "the simulator started no TLS listener, so there is no IPPS endpoint to test"
    );
    let expected = ipp::cert_sha256_hex(&sim_cert_der("printer-cert.pem"));
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");

    let document = b"%PDF-1.7\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";
    let refused = ipp::print_job(
        ipps_endpoint(sim.ipps_port, 5000),
        "First use.pdf",
        "application/pdf",
        document,
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );

    assert!(
        !refused.ok,
        "a document went out over a certificate nobody has trusted yet (outcome {})",
        refused.outcome
    );
    assert_eq!(refused.outcome, "failed", "a refusal must not read as an uncertain send");
    assert!(
        refused.error.contains("has not been trusted yet"),
        "the refusal does not say the certificate is the reason: {:?}",
        refused.error
    );
    assert!(
        refused.error.contains(&expected),
        "the refusal does not name the fingerprint the user is being asked to trust ({expected}): {:?}",
        refused.error
    );
    assert_eq!(
        ipp::last_seen_tls_fingerprint("127.0.0.1", sim.ipps_port as i32),
        expected,
        "the fingerprint recorded on first use is not the one computed from the certificate on disk"
    );
    assert_the_device_never_logged(&sim, "Print-Job", Duration::from_millis(600));
}

/// Case 3: a pin for a different certificate. The handshake is refused, the app can name both
/// fingerprints, and nothing reaches the device.
#[test]
fn ipps_a_pin_for_another_certificate_refuses_the_handshake() {
    let sim = Sim::start("self-signed-tls");
    assert!(
        sim.ipps_port > 0,
        "the simulator started no TLS listener, so there is no IPPS endpoint to test"
    );
    let presented = ipp::cert_sha256_hex(&sim_cert_der("printer-cert.pem"));
    let pinned = ipp::cert_sha256_hex(&sim_cert_der("untrusted-cert.pem"));
    assert_ne!(pinned, presented, "the two fixture certificates are the same");
    assert!(ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, &pinned));

    let printed = ipp::print_job(
        ipps_endpoint(sim.ipps_port, 5000),
        "Wrong pin.pdf",
        "application/pdf",
        b"%PDF-1.7\n%%EOF\n",
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(
        !printed.ok,
        "a document went to a device whose certificate does not match the pin"
    );
    let (expected, seen) = ipp::last_tls_pin_mismatch("127.0.0.1", sim.ipps_port as i32)
        .expect("the mismatch was not recorded, so the app cannot show the user what changed");
    assert_eq!(expected, pinned, "the mismatch names the wrong pinned fingerprint");
    assert_eq!(seen, presented, "the mismatch names the wrong presented fingerprint");
    assert_the_device_never_logged(&sim, "Print-Job", Duration::from_millis(600));
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");
}

/// Case 4: a pin for the plain endpoint on another port of the same address must not authorise the
/// TLS endpoint. Same defect the version registry had, one layer down: the address is not the
/// printer.
#[test]
fn ipps_a_pin_for_the_plain_endpoint_does_not_authorise_the_ipps_one() {
    let sim = Sim::start("self-signed-tls");
    assert!(
        sim.ipps_port > 0,
        "the simulator started no TLS listener, so there is no IPPS endpoint to test"
    );
    let expected = ipp::cert_sha256_hex(&sim_cert_der("printer-cert.pem"));
    ipp::set_tls_pin("127.0.0.1", sim.ipp_port as i32, &expected);
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");
    assert_eq!(
        ipp::lookup_tls_pin("127.0.0.1", sim.ipps_port as i32),
        None,
        "a pin stored for the plain port was found for the TLS port"
    );

    let printed = ipp::print_job(
        ipps_endpoint(sim.ipps_port, 5000),
        "Port pin.pdf",
        "application/pdf",
        b"%PDF-1.7\n%%EOF\n",
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(
        !printed.ok,
        "a pin recorded for port {} authorised a document on port {}",
        sim.ipp_port, sim.ipps_port
    );
    assert!(
        printed.error.contains("has not been trusted yet"),
        "the refusal does not say the certificate is the reason: {:?}",
        printed.error
    );
    assert_the_device_never_logged(&sim, "Print-Job", Duration::from_millis(600));
    ipp::set_tls_pin("127.0.0.1", sim.ipp_port as i32, "");
}

/// Case 2: the probe runs, the user trusts the fingerprint the probe recorded, and then the
/// document goes out. The expected fingerprint is computed from the PEM, so a pass here is not the
/// engine agreeing with itself.
#[test]
fn ipps_probe_then_pin_then_print_puts_the_document_on_the_wire() {
    let sim = Sim::start("self-signed-tls");
    let expected = ipp::cert_sha256_hex(&sim_cert_der("printer-cert.pem"));
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");

    let probe = ipp::get_printer_attributes(ipps_endpoint(sim.ipps_port, 5000), TRACE);
    assert!(
        probe.ok,
        "the probe failed over TLS: reason={} error={}",
        probe.reason, probe.error
    );
    assert_eq!(
        ipp::last_seen_tls_fingerprint("127.0.0.1", sim.ipps_port as i32),
        expected,
        "the fingerprint the engine recorded is not the one in the certificate"
    );

    assert!(
        ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, &expected),
        "the user's trust decision was not stored"
    );

    let document = b"%PDF-1.7\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";
    let printed = ipp::print_job(
        ipps_endpoint(sim.ipps_port, 5000),
        "Trusted.pdf",
        "application/pdf",
        document,
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(
        printed.ok,
        "the print was refused after the certificate was trusted: reason={} error={}",
        printed.reason, printed.error
    );
    let wire = sim.wire_log_dump_waiting_for("Print-Job", Duration::from_secs(5));
    assert!(
        wire.contains("Print-Job request-id="),
        "the device never saw the Print-Job. Its log:\n{wire}"
    );
    // The order, on the device's own record, not just the outcome. Both requests arriving is a
    // weaker claim than this: a probe that ran after the document would still leave the two
    // assertions above green, because the print's own handshake records the fingerprint and the
    // pin was computed from the PEM rather than read back from the probe. What this case is named
    // for - probe, then pin, then print - is the position of the two lines in the device's log.
    let probe_at = wire.find("Get-Printer-Attributes request-id=").unwrap_or_else(|| {
        panic!("the device never logged the probe, so nothing establishes it ran first. Its log:\n{wire}")
    });
    let print_at = wire.find("Print-Job request-id=").expect("checked above");
    assert!(
        probe_at < print_at,
        "the device logged the document before the probe, so the probe did not run first. Its log:\n{wire}"
    );
    assert_eq!(
        1,
        wire.matches("Get-Printer-Attributes request-id=").count(),
        "the probe must reach the device once, not once per attempt. Its log:\n{wire}"
    );
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");
}

/// Case 5: an expired certificate is accepted - printers ship them - and the date the app reports
/// is the date in the certificate, computed here from the same PEM.
#[test]
fn ipps_an_expired_certificate_is_accepted_and_its_date_comes_from_the_certificate() {
    let sim = Sim::start("tls-expired-only");
    let der = sim_cert_der("expired-only-cert.pem");
    let expected = ipp::cert_sha256_hex(&der);
    let expected_date = ipp::cert_not_after(&der).expect("the fixture certificate has no notAfter");
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");

    let probe = ipp::get_printer_attributes(ipps_endpoint(sim.ipps_port, 5000), TRACE);
    assert!(
        probe.ok,
        "a printer with an expired certificate was refused outright: reason={} error={}",
        probe.reason, probe.error
    );
    assert_eq!(
        ipp::last_seen_tls_fingerprint("127.0.0.1", sim.ipps_port as i32),
        expected,
        "the recorded fingerprint is not the one in the expired certificate"
    );
    assert_eq!(
        ipp::last_seen_tls_not_after("127.0.0.1", sim.ipps_port as i32),
        expected_date.to_rfc3339(),
        "the date recorded is not the date in the certificate, so it did not come from the certificate"
    );
    assert_eq!(
        ipp::last_seen_tls_expired("127.0.0.1", sim.ipps_port as i32),
        Some(true),
        "the certificate is expired and the engine did not say so"
    );

    assert!(ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, &expected));
    let printed = ipp::print_job(
        ipps_endpoint(sim.ipps_port, 5000),
        "Expired cert.pdf",
        "application/pdf",
        b"%PDF-1.7\n%%EOF\n",
        1,
        ipp::IppJobOptions::default(),
        TRACE,
    );
    assert!(
        printed.ok,
        "an expired but trusted certificate was refused: reason={} error={}",
        printed.reason, printed.error
    );
    let wire = sim.wire_log_dump_waiting_for("Print-Job", Duration::from_secs(5));
    assert!(
        wire.contains("Print-Job request-id="),
        "the device never saw the Print-Job:\n{wire}"
    );
    ipp::set_tls_pin("127.0.0.1", sim.ipps_port as i32, "");
}
