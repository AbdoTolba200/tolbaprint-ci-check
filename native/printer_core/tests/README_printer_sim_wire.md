# printer_sim_wire.rs

Drives the engine's own IPP client (`src/ipp.rs`, compiled into the test binary
verbatim) against the Python printer simulator in `tools/printer-sim`, over real
loopback sockets. Five tests:

1. `healthy_device_answers_capabilities_and_the_wire_shows_the_request`
2. `colour_only_device_yields_colour_and_no_invented_capabilities`
3. `strict_device_refusal_is_a_failure_and_not_an_empty_success`
4. `silent_capability_device_reports_no_capabilities_and_no_defaults`
5. `a_real_print_job_is_accepted_and_the_device_logs_it` — submits a real
   Print-Job, checks the device returned a job id, checks the device's own JSONL
   log recorded the request, then polls Get-Job-Attributes until the job reaches
   completed (state 9).

## Run it

```
cd native/printer_core
cargo test --test printer_sim_wire
```

It looks for the simulator at `<repo>/tools/printer-sim` first, then a sibling
`tolbaprint-sim` directory; `TOLBA_SIM_DIR` overrides both. `TOLBA_SIM_PYTHON`
picks the interpreter (default `python3`). Missing interpreter or missing
simulator is a panic with the reason in it, never a skip: without a device there
is nothing to prove.

Verified: rustc 1.100.1, five tests, all passing, against the simulator at
`tools/printer-sim`, with the job test taking about 3.4 s because it waits for
the device to move the job to completed.

## The compile problem this file works around

At `f100a27` none of the existing wire tests compile:

```
ipp_wire, raw_wire, lpd_wire, adaptive_probe_wire, protocol_detector_wire   -> fail
ipp_sim_test, jni_export_contract, printer_sim_wire                        -> compile
```

Cause: `src/lib.rs` keeps every module private, so the wire tests compile engine
sources into the test binary through `#[path]`. Each one declares only what it
needed when it was written. `src/ipp.rs` now also imports `crate::capabilities::*`
and `crate::snmp::*`, so a test binary that declares only `duplicate_suppression`
leaves those imports pointing at nothing:

```
error[E0433]: cannot find `capabilities` in the crate root
 --> tests/support/../../src/ipp.rs:11:12
```

`printer_sim_wire.rs` fixes it by mirroring `src/lib.rs`'s module list in the test
binary (eleven `#[path]` declarations). The same block, trimmed to what each file
needs, fixes the other five. That is a change to files I did not own, so it is
left for whoever owns them.

One more thing the block must get right: do not declare `mod support;` in a
binary that also declares `ipp` at the root. `support` compiles a second copy of
`src/ipp.rs` under `support::engine_ipp`, and the two copies' types do not unify
(`expected &[ipp::IppAttributeEntry], found &Vec<engine_ipp::IppAttributeEntry>`).
Use the root `ipp` module and write the two tiny helpers locally, as this file
does.
