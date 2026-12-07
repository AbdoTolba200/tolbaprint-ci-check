//! 10.3 Job Tracking: follow a submitted job to a state the DEVICE reported, or to an honest
//! Unknown.
//!
//! The rule this module exists for: a job's state is only ever what the printer answered. A
//! transport ack, a resend or silence is not a completion, and a tracking that runs out of time
//! says so instead of picking the answer that looks tidiest. Unknown is terminal here and is never
//! upgraded by a later reply that reports no terminal state.
//!
//! The tracker takes its poll and its sleep as closures, so the whole state machine is tested
//! without a socket and without a real second passing: the test owns both the answers and the
//! clock.

use serde::Serialize;

// RFC 8011 5.3.7 job-state values, in the spec's own numbering: 3 is pending and 4 is
// pending-held. The names must follow the numbers, not the other way round - a swapped pair here
// puts the wrong word on the screen for a job the printer merely parked.
pub const JOB_STATE_PENDING: i32 = 3;
pub const JOB_STATE_PENDING_HELD: i32 = 4;
pub const JOB_STATE_PROCESSING: i32 = 5;
pub const JOB_STATE_PROCESSING_STOPPED: i32 = 6;
pub const JOB_STATE_CANCELED: i32 = 7;
pub const JOB_STATE_ABORTED: i32 = 8;
pub const JOB_STATE_COMPLETED: i32 = 9;

/// The bounds tracking runs under. Every number is caller-supplied; these are the defaults the
/// tests pin.
#[derive(Debug, Clone, PartialEq)]
pub struct TrackerPolicy {
    /// How long a job may stay pending-held/pending, never started, before tracking ends Unknown.
    /// This is a fact worth reporting: the printer took the job and never began it.
    pub start_bound_ms: u64,
    /// The cadence of the polls. It decides WHEN to ask, never what the answer means.
    pub poll_interval_ms: u64,
    /// The wall over the whole track. Tracking always ends; it ends Unknown rather than inventing
    /// a verdict, because a printer can legitimately spend a long time processing and this engine
    /// has no way to tell a slow print from a hung one.
    pub hard_cap_ms: u64,
    /// Consecutive transport-level poll failures that mean the channel is gone. One failure is a
    /// blip and must not end anything.
    pub max_consecutive_poll_failures: u32,
}

impl Default for TrackerPolicy {
    fn default() -> Self {
        Self {
            start_bound_ms: 30_000,
            poll_interval_ms: 1_000,
            hard_cap_ms: 1_800_000,
            max_consecutive_poll_failures: 3,
        }
    }
}

/// What one poll produced: a state the device reported, or the fact that the question could not
/// be answered. A failure is never read as "still running" and never as "finished".
#[derive(Debug, Clone, PartialEq)]
pub enum PollAnswer {
    State(i32),
    Failed(String),
}

/// How a track ended. Every returned outcome is terminal: the caller never has to ask again.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerOutcome {
    /// "completed" | "canceled" | "aborted" | "unknown". Nothing else is ever produced.
    pub outcome: String,
    /// The last job-state the device actually reported, or 0 when it never reported one.
    pub last_job_state: i32,
    pub last_job_state_name: String,
    /// Recorded for diagnostics. It decides nothing.
    pub polls: u32,
    pub consecutive_failures: u32,
    pub elapsed_ms: u64,
    /// Carried unchanged from the send result: tracking never raises what the send established.
    pub confirmation_level: String,
    /// Says what was and was not observed - the last state, the polls made, the elapsed time -
    /// rather than the word "timed out".
    pub reason: String,
}

/// RFC 8011 5.3.7 job-state names, for the reason text only.
///
/// One table in this crate names a job state, and it is ipp.rs's: this function asks it for every
/// number the spec defines. Only the two answers the spec does not define are decided here, and
/// they are decided differently on purpose - a printer that reported no state at all said
/// something other than a number this engine does not know, and collapsing the two into ipp.rs's
/// single "unknown" would be the same class of mistake as the transposition this table had.
pub fn job_state_name(state: i32) -> &'static str {
    match state {
        0 => "not reported",
        JOB_STATE_PENDING..=JOB_STATE_COMPLETED => crate::ipp::job_state_name(state),
        _ => "unrecognised",
    }
}

/// Tracks one job to a terminal outcome.
///
/// `poll` is asked once per interval and answers with the device's state or a failure; `sleep` is
/// handed the interval so a real caller sleeps and a test advances its own clock. The elapsed time
/// is the sum of the intervals slept, which is exact for both.
pub fn track_job<P, S>(
    job_id: i32,
    confirmation_level: &str,
    policy: &TrackerPolicy,
    mut poll: P,
    mut sleep: S,
) -> TrackerOutcome
where
    P: FnMut(i32) -> PollAnswer,
    S: FnMut(u64),
{
    let mut elapsed_ms: u64 = 0;
    let mut polls: u32 = 0;
    let mut consecutive_failures: u32 = 0;
    let mut last_state: i32 = 0;
    let mut started = false;

    loop {
        polls += 1;
        match poll(job_id) {
            PollAnswer::Failed(error) => {
                consecutive_failures += 1;
                if consecutive_failures >= policy.max_consecutive_poll_failures {
                    return outcome(
                        "unknown",
                        last_state,
                        polls,
                        consecutive_failures,
                        elapsed_ms,
                        confirmation_level,
                        format!(
                            "The printer could not be asked about job {} {} times in a row ({}). Its state is unknown: {} poll(s) made over {} ms, last reported state {}.",
                            job_id,
                            consecutive_failures,
                            error,
                            polls,
                            elapsed_ms,
                            job_state_name(last_state)
                        ),
                    );
                }
            }
            PollAnswer::State(state) => {
                consecutive_failures = 0;
                last_state = state;
                match state {
                    JOB_STATE_CANCELED => {
                        return outcome(
                            "canceled",
                            last_state,
                            polls,
                            consecutive_failures,
                            elapsed_ms,
                            confirmation_level,
                            format!(
                                "The printer reported job {} canceled after {} poll(s) over {} ms.",
                                job_id, polls, elapsed_ms
                            ),
                        )
                    }
                    JOB_STATE_ABORTED => {
                        return outcome(
                            "aborted",
                            last_state,
                            polls,
                            consecutive_failures,
                            elapsed_ms,
                            confirmation_level,
                            format!(
                                "The printer reported job {} aborted after {} poll(s) over {} ms.",
                                job_id, polls, elapsed_ms
                            ),
                        )
                    }
                    JOB_STATE_COMPLETED => {
                        return outcome(
                            "completed",
                            last_state,
                            polls,
                            consecutive_failures,
                            elapsed_ms,
                            confirmation_level,
                            format!(
                                "The printer reported job {} completed after {} poll(s) over {} ms.",
                                job_id, polls, elapsed_ms
                            ),
                        )
                    }
                    JOB_STATE_PROCESSING | JOB_STATE_PROCESSING_STOPPED => {
                        // The job is printing. There is no idle bound from here: a slow print and
                        // a hung one look the same to this engine, and guessing between them would
                        // put a verdict on a document that may be in the tray.
                        started = true;
                    }
                    // pending-held, pending, and every number this engine does not know: not
                    // terminal, so tracking continues and the state is kept for the reason.
                    _ => {}
                }
            }
        }

        if elapsed_ms >= policy.hard_cap_ms {
            return outcome(
                "unknown",
                last_state,
                polls,
                consecutive_failures,
                elapsed_ms,
                confirmation_level,
                format!(
                    "Tracking of job {} reached its {} ms cap without a terminal state. Last reported state {}, {} poll(s) made, {} ms elapsed.",
                    job_id,
                    policy.hard_cap_ms,
                    job_state_name(last_state),
                    polls,
                    elapsed_ms
                ),
            );
        }
        if !started
            && (last_state == JOB_STATE_PENDING_HELD || last_state == JOB_STATE_PENDING)
            && elapsed_ms >= policy.start_bound_ms
        {
            return outcome(
                "unknown",
                last_state,
                polls,
                consecutive_failures,
                elapsed_ms,
                confirmation_level,
                format!(
                    "The printer took job {} and did not start it within {} ms. Last reported state {}, {} poll(s) made.",
                    job_id,
                    policy.start_bound_ms,
                    job_state_name(last_state),
                    polls
                ),
            );
        }

        sleep(policy.poll_interval_ms);
        elapsed_ms += policy.poll_interval_ms;
    }
}

#[allow(clippy::too_many_arguments)]
fn outcome(
    outcome: &str,
    last_state: i32,
    polls: u32,
    consecutive_failures: u32,
    elapsed_ms: u64,
    confirmation_level: &str,
    reason: String,
) -> TrackerOutcome {
    TrackerOutcome {
        outcome: outcome.to_string(),
        last_job_state: last_state,
        last_job_state_name: job_state_name(last_state).to_string(),
        polls,
        consecutive_failures,
        elapsed_ms,
        // Never raised here, whatever the outcome: the send established this and tracking only
        // carries it.
        confirmation_level: confirmation_level.to_string(),
        reason,
    }
}
