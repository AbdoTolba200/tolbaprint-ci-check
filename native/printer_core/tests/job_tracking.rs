//! 10.3 Job Tracking: the state machine, with the poll answers and the clock both owned by the
//! test. Nothing here opens a socket and nothing sleeps, so the elapsed times asserted below are
//! exact rather than approximate.

// The tracker comes from the CRATE, not a copy compiled by path: job_tracking.rs names a job state
// through ipp.rs (crate::ipp::job_state_name), so a path-compiled copy would have to declare the
// whole module graph here to resolve it. job_tracking_seam.rs made the same choice for the same
// reason - a second copy is its own type, and a disagreement between it and the crate is invisible.
use printer_core::job_tracking::{track_job, PollAnswer, TrackerOutcome, TrackerPolicy};
use std::cell::RefCell;

/// Runs one track against a scripted device. The script is replayed in order and its last answer
/// repeats, so "a device that only ever says processing" is one entry. Returns the outcome and how
/// many times the tracker asked for a sleep.
fn run(answers: Vec<PollAnswer>, policy: TrackerPolicy) -> (TrackerOutcome, u32) {
    let script = RefCell::new(answers);
    let index = RefCell::new(0usize);
    let sleeps = RefCell::new(0u32);
    let poll = |_job_id: i32| -> PollAnswer {
        let mut i = index.borrow_mut();
        let list = script.borrow();
        let answer = list
            .get((*i).min(list.len().saturating_sub(1)))
            .cloned()
            .expect("a script with at least one answer");
        if *i < list.len().saturating_sub(1) {
            *i += 1;
        }
        answer
    };
    let sleep = |_ms: u64| {
        *sleeps.borrow_mut() += 1;
    };
    let outcome = track_job(42, "transport-accepted", &policy, poll, sleep);
    let count = *sleeps.borrow();
    (outcome, count)
}

fn states(values: &[i32]) -> Vec<PollAnswer> {
    values.iter().map(|v| PollAnswer::State(*v)).collect()
}

/// What it would catch: a completed job being reported as anything else, or tracking not stopping
/// when the device said it finished.
#[test]
fn a_completed_job_ends_completed() {
    let (outcome, _) = run(states(&[5, 9]), TrackerPolicy::default());
    assert_eq!(outcome.outcome, "completed");
    assert_eq!(outcome.last_job_state, 9);
    assert_eq!(outcome.last_job_state_name, "completed");
    assert_eq!(outcome.polls, 2);
    assert_eq!(outcome.confirmation_level, "transport-accepted");
    assert!(outcome.reason.contains("completed"), "reason: {}", outcome.reason);
}

/// What it would catch: a cancellation or an abort being flattened into "failed" or, worse, into
/// "completed" because the job did reach a terminal state.
#[test]
fn a_canceled_job_ends_canceled_and_an_aborted_one_ends_aborted() {
    let (canceled, _) = run(states(&[5, 7]), TrackerPolicy::default());
    assert_eq!(canceled.outcome, "canceled");
    assert_eq!(canceled.last_job_state, 7);

    let (aborted, _) = run(states(&[5, 8]), TrackerPolicy::default());
    assert_eq!(aborted.outcome, "aborted");
    assert_eq!(aborted.last_job_state, 8);
}

/// What it would catch: a job the printer accepted and never began being reported as "still
/// pending" forever, or as a completion. The start bound is the fact that it never started.
#[test]
fn a_job_that_never_starts_ends_unknown_at_the_start_bound() {
    let (outcome, _) = run(states(&[4]), TrackerPolicy::default());
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.last_job_state, 4);
    assert_eq!(outcome.elapsed_ms, 30_000);
    assert!(
        outcome.reason.contains("did not start it within 30000 ms"),
        "reason must say the job never started: {}",
        outcome.reason
    );
    assert_eq!(outcome.confirmation_level, "transport-accepted");
}

/// What it would catch: a healthy print being declared Unknown because it took longer than the
/// start bound. The job was already processing on the first poll, so it was never seen pending and
/// the start bound must not fire at all - it may only end at the cap, and then as Unknown with the
/// last state rather than as a verdict.
#[test]
fn a_job_already_processing_on_the_first_poll_is_never_ended_by_the_start_bound() {
    let (outcome, _) = run(states(&[5]), TrackerPolicy::default());
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.elapsed_ms, 1_800_000, "only the cap may end it");
    assert_eq!(outcome.last_job_state, 5);
    assert!(
        outcome.reason.contains("cap"),
        "reason must name the cap, not the start bound: {}",
        outcome.reason
    );
    assert!(
        !outcome.reason.contains("did not start"),
        "a processing job must never be described as never started: {}",
        outcome.reason
    );
}

/// What it would catch: a job the printer already started and then parked back in pending being
/// described as "the printer took the job and did not start it" - a false sentence about a job
/// that demonstrably started. The start bound belongs to jobs never seen processing.
#[test]
fn a_job_that_started_and_went_back_to_pending_is_not_called_never_started() {
    let (outcome, _) = run(states(&[5, 4]), TrackerPolicy::default());
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.elapsed_ms, 1_800_000, "only the cap may end it");
    assert_eq!(outcome.last_job_state, 4);
    assert!(
        !outcome.reason.contains("did not start"),
        "it did start once, so that sentence would be false: {}",
        outcome.reason
    );
}

/// What it would catch: a device that stopped answering being reported as "the printer took the
/// job and never began", which is a different and false story. Three polls, two intervals, and the
/// transport failure named.
#[test]
fn a_device_that_never_answers_ends_unknown_naming_the_transport_failure() {
    let (outcome, sleeps) = run(
        vec![PollAnswer::Failed("connection refused".to_string())],
        TrackerPolicy::default(),
    );
    assert_eq!(outcome.outcome, "unknown");
    assert_eq!(outcome.polls, 3);
    assert_eq!(outcome.consecutive_failures, 3);
    assert_eq!(sleeps, 2, "two intervals between three polls");
    assert_eq!(outcome.elapsed_ms, 2_000);
    assert!(
        outcome.reason.contains("connection refused"),
        "reason must name the failure: {}",
        outcome.reason
    );
    assert!(
        !outcome.reason.contains("did not start"),
        "a silent device is not a job that never began: {}",
        outcome.reason
    );
    assert_eq!(outcome.last_job_state, 0, "it never reported a state");
}

/// What it would catch: one dropped poll ending a track that the device then answers normally - a
/// blip must reset, not accumulate.
#[test]
fn one_poll_failure_then_an_answer_continues_the_track() {
    let answers = vec![
        PollAnswer::Failed("timeout".to_string()),
        PollAnswer::State(5),
        PollAnswer::State(9),
    ];
    let (outcome, _) = run(answers, TrackerPolicy::default());
    assert_eq!(outcome.outcome, "completed");
    assert_eq!(outcome.consecutive_failures, 0);
    assert_eq!(outcome.polls, 3);
}

/// What it would catch: an unknown job-state number being read as a completion, or ending the
/// track early. A number this engine does not know is not an answer.
#[test]
fn an_unrecognised_job_state_is_recorded_and_is_not_terminal() {
    let (outcome, _) = run(states(&[42, 9]), TrackerPolicy::default());
    assert_eq!(outcome.outcome, "completed");
    assert_eq!(outcome.polls, 2, "the unknown state must not end the track");

    let (stuck, _) = run(states(&[42]), TrackerPolicy::default());
    assert_eq!(stuck.outcome, "unknown");
    assert_eq!(stuck.last_job_state, 42);
    assert_eq!(stuck.last_job_state_name, "unrecognised");
    assert_eq!(stuck.elapsed_ms, 1_800_000);
}

/// What it would catch: tracking raising the confirmation level it was handed. Every ending
/// carries the send's own level, including the Unknown ones - a quiet device did not confirm
/// anything.
#[test]
fn every_outcome_carries_the_send_confirmation_level_unchanged() {
    for answers in [states(&[5, 9]), states(&[4]), states(&[5]), states(&[42])] {
        let (outcome, _) = run(answers, TrackerPolicy::default());
        assert_eq!(
            outcome.confirmation_level, "transport-accepted",
            "outcome {} changed the confirmation level",
            outcome.outcome
        );
    }
}

/// What it would catch: a caller-supplied bound being ignored, so the app cannot shorten tracking
/// for a device it knows is slow, or lengthen it for one it knows is quick.
#[test]
fn the_policy_numbers_are_the_callers_not_constants() {
    let policy = TrackerPolicy {
        start_bound_ms: 5_000,
        poll_interval_ms: 500,
        hard_cap_ms: 60_000,
        max_consecutive_poll_failures: 2,
    };
    let (pending, _) = run(states(&[3]), policy.clone());
    assert_eq!(pending.elapsed_ms, 5_000, "start bound comes from the policy");
    assert_eq!(pending.last_job_state, 3);

    let (silent, _) = run(vec![PollAnswer::Failed("unreachable".to_string())], policy);
    assert_eq!(silent.polls, 2, "two consecutive failures end it under this policy");
    assert_eq!(silent.elapsed_ms, 500);
}
