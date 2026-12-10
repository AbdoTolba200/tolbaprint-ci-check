//! 10.3 Job Tracking, the SEAM: the crate's own `poll_job_state` against a real IPP reply from the
//! simulated printer, which now has a job state machine (tests/support/ipp_sim.rs, JobScript).
//!
//! The tracker's unit tests drive it with an injected poll, which proves the state machine. These
//! prove the other half: what a printer actually answers becomes the `PollAnswer` the tracker
//! consumes, and a reply that did not answer never becomes a state.
//!
//! The job lives used below come from RFC 8011's job-state set (3 pending, 4 pending-held,
//! 5 processing, 6 processing-stopped, 7 canceled, 8 aborted, 9 completed) and its transition
//! rules, not from what this engine happens to expect.

#[path = "support/mod.rs"]
mod support;
#[path = "support/ipp_sim.rs"]
mod ipp_sim;

#[allow(dead_code)]
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;
// snmp.rs asks the probe allow-list at construction (spec 51.4), so this binary declares it too.
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

// The tracker comes from the CRATE, not a copy compiled by path: a second copy would give this
// test its own PollAnswer type, and a disagreement between the crate's tracker and the one the
// test believes in would be invisible.
use ipp_sim::{JobScript, Scenario, SimConfig};
use printer_core::job_tracking::{track_job, PollAnswer, TrackerOutcome, TrackerPolicy};
use std::sync::Mutex;

const DOC: &[u8] = b"%PDF-1.7 job-tracking-seam";

/// The job script is process-wide, like the engine's own registries, so the tests that use one run
/// one at a time.
static SCRIPT_LOCK: Mutex<()> = Mutex::new(());

fn sim_with(states: &[i32], error_status: Option<u16>) -> ipp_sim::RunningSim {
    let script = JobScript { states: states.to_vec(), error_status };
    ipp_sim::start_with_job_script(SimConfig { scenario: Scenario::Ok, port: 0, log_path: None }, script)
        .expect("simulator starts")
}

fn submit_job(port: u16) -> i32 {
    let print = support::print_job(
        support::ipp_endpoint(port, 3000),
        "Seam.pdf",
        "application/pdf",
        DOC,
        1,
        support::IppJobOptions::default(),
        "job-tracking-seam",
    );
    assert!(print.ok, "the simulated printer must accept the job: {}", print.reason);
    print.job_id
}

/// The production poll: the crate's own function, not a copy of its rule.
fn poll(port: u16, job_id: i32) -> PollAnswer {
    printer_core::poll_job_state("127.0.0.1", port as i32, "/ipp/print", job_id, "job-tracking-seam")
}

/// What it would catch: the seam losing the state a printer reported, which the closure-driven
/// tests cannot see - and the whole point of the row, a job that goes pending, then processes,
/// then completes.
#[test]
fn a_real_job_walks_pending_processing_completed_through_the_seam() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[3, 5, 9], None);
    let job_id = submit_job(sim.port);

    assert_eq!(poll(sim.port, job_id), PollAnswer::State(3), "first poll is pending");
    assert_eq!(poll(sim.port, job_id), PollAnswer::State(5), "then processing");
    assert_eq!(poll(sim.port, job_id), PollAnswer::State(9), "then completed");
}

/// What it would catch: the tracker and the seam disagreeing about a job's end. The same real
/// replies are fed to the crate's tracker, which must end completed - and, in the second half, a
/// cancel and an abort must end as themselves rather than as a failure or as completed.
#[test]
fn the_seams_real_replies_drive_the_tracker_to_each_terminal_state() {
    let _guard = SCRIPT_LOCK.lock().unwrap();

    let sim = sim_with(&[5, 9], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let outcome: TrackerOutcome = track_job(
        job_id,
        "transport-accepted",
        &TrackerPolicy::default(),
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(outcome.outcome, "completed");
    assert_eq!(outcome.last_job_state, 9);

    let sim = sim_with(&[5, 7], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let canceled = track_job(
        job_id,
        "transport-accepted",
        &TrackerPolicy::default(),
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(canceled.outcome, "canceled");
    assert_eq!(canceled.last_job_state, 7);

    let sim = sim_with(&[5, 8], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let aborted = track_job(
        job_id,
        "transport-accepted",
        &TrackerPolicy::default(),
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(aborted.outcome, "aborted");
    assert_eq!(aborted.last_job_state, 8);
}

/// What it would catch: a job the printer took and never began being reported as printing or as
/// finished. The device says pending-held, and the tracker must end Unknown at the start bound
/// with that state on it.
#[test]
fn a_held_job_ends_unknown_at_the_start_bound_through_the_seam() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[4], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let policy = TrackerPolicy { start_bound_ms: 3_000, ..TrackerPolicy::default() };
    let outcome = track_job(
        job_id,
        "transport-sent",
        &policy,
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.last_job_state, 4);
    assert_eq!(outcome.last_job_state_name, "pending-held");
    assert_eq!(outcome.elapsed_ms, 3_000);
    assert_eq!(outcome.confirmation_level, "transport-sent");
    assert!(outcome.reason.contains("did not start"), "reason: {}", outcome.reason);
}

/// What it would catch: a job that is processing for ever being called finished. It ends at the
/// cap, Unknown, carrying the state it last saw - never completed, and never the start bound.
#[test]
fn a_job_that_only_ever_processes_ends_unknown_at_the_cap_through_the_seam() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[5], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let policy = TrackerPolicy { hard_cap_ms: 3_000, ..TrackerPolicy::default() };
    let outcome = track_job(
        job_id,
        "transport-accepted",
        &policy,
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.last_job_state, 5);
    assert_eq!(outcome.elapsed_ms, 3_000);
    assert!(outcome.reason.contains("cap"), "reason: {}", outcome.reason);
    assert!(!outcome.reason.contains("did not start"), "reason: {}", outcome.reason);
}

/// What it would catch: a paused job being treated as an ended one. Processing-stopped (6) is what
/// a printer reports for a paper jam, an open door or a paused queue, and it is the state a person
/// is most likely to meet. A naive "the state changed, so it must be terminal" rule fires here and
/// tells the user their job is over while it is sitting in the machine. The job must pause, resume
/// and finish, with every state kept.
#[test]
fn a_paused_job_resumes_and_finishes_without_ending_at_processing_stopped() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[5, 6, 5, 9], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;

    let outcome = track_job(
        job_id,
        "transport-accepted",
        &TrackerPolicy::default(),
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(outcome.outcome, "completed", "the job resumed and finished");
    assert_eq!(outcome.last_job_state, 9);
    assert_eq!(outcome.polls, 4, "every state was polled; none ended the track early");
    assert_eq!(outcome.elapsed_ms, 3_000);
}

/// What it would catch: a job the printer stopped and never resumed being called finished, or being
/// described as never started. It ends at the cap, Unknown, carrying processing-stopped - the same
/// ending as a job that only ever processes, and a different sentence on the screen.
#[test]
fn a_job_stopped_and_never_resumed_ends_unknown_at_the_cap() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[6], None);
    let job_id = submit_job(sim.port);
    let port = sim.port;
    let policy = TrackerPolicy { hard_cap_ms: 3_000, ..TrackerPolicy::default() };

    let outcome = track_job(job_id, "transport-accepted", &policy, |_id| poll(port, job_id), |_ms| {});
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.last_job_state, 6);
    assert_eq!(outcome.last_job_state_name, "processing-stopped");
    assert_eq!(outcome.elapsed_ms, 3_000);
    assert!(outcome.reason.contains("cap"), "reason: {}", outcome.reason);
    assert!(
        !outcome.reason.contains("did not start"),
        "a stopped job did start: {}",
        outcome.reason
    );
}

/// What it would catch: a state read out of an answer that refused to give one. RFC 8011 allows an
/// unsuccessful response to carry attributes, and a printer that has stopped a job can both refuse
/// and report its state; reading job-state out of that is reading a refusal as an answer. This is
/// the test the `ok` half of the adapter's guard exists for - with it removed, this fails.
#[test]
fn a_refused_answer_that_still_carries_a_job_state_is_a_failure_not_a_state() {
    let _guard = SCRIPT_LOCK.lock().unwrap();
    let sim = sim_with(&[5], Some(0x0406));
    let job_id = submit_job(sim.port);

    match poll(sim.port, job_id) {
        PollAnswer::State(state) => panic!(
            "the device refused the poll but reported job-state {}; a refusal is not an answer",
            state
        ),
        PollAnswer::Failed(detail) => assert!(
            !detail.is_empty(),
            "the failure must carry what the device said"
        ),
    }

    let port = sim.port;
    let outcome = track_job(
        job_id,
        "transport-accepted",
        &TrackerPolicy::default(),
        |_id| poll(port, job_id),
        |_ms| {},
    );
    assert_eq!(outcome.outcome, "unknown", "a refused poll is never a completion");
    assert_eq!(outcome.last_job_state, 0, "no state was ever reported");
}
