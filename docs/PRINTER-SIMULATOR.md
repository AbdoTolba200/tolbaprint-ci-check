# Printer simulator and fixtures (spec 41)

`native/printer_core/tests/support/ipp_sim.rs` is a test fixture, not production code. It exists so
the engine can be exercised in CI without a printer, and so a test can name the failure it wants
instead of hoping a real device cooperates.

## Running it

```bash
cargo run --example ipp_sim -- --scenario ok --port 0 --log /tmp/ipp.jsonl
```

The first line printed is the bound port. `--port 0` asks the OS for a free port, which is what tests
should use.

## Scenarios

| `--scenario` | What the printer does |
|---|---|
| `ok` | Get-Printer-Attributes answers with capabilities; Print-Job is accepted and the job is held when a job-password arrives |
| `wrong-paper` | Print-Job with a media value other than A4 is refused with `client-error-attributes-or-values-not-supported` (0x040B) |
| `tray-not-ready` | Print-Job is refused with `server-error-not-accepting-jobs` (0x0506) and reason `media-empty` |
| `unsupported-format` | Print-Job with a document-format other than `application/pdf` is refused with 0x040A |
| `drop-mid-job` | The request is accepted, half a response is written, then the socket closes: a client must treat it as an uncertain outcome, never as success |
| `auth-401` | HTTP transport answers `401` with a Basic challenge before any IPP body is processed |

## What it records

Every request is appended to the `--log` file as one JSON object per line:

```json
{"transport":"raw","operation":"0x0002","media":"iso_a4_210x297mm","format":"application/pdf","jobPassword":true,"documentBytes":9}
```

That is how a test asserts what the engine really sent: the requested media, the document format, and
whether a job-password arrived at all. The password value itself is never logged, only whether one was
present.

## What it does not cover, deliberately

- **A TLS certificate that does not validate.** It needs a TLS server stack plus a committed cert/key
  pair, and printer_core already uses rustls on the client side; wiring a TLS listener belongs in its
  own change with its own fixtures. Until then, certificate validation is only covered by the existing
  unit tests around the client, not end to end.
- **RAW/JetDirect (9100), LPD (515), eSCL scanning, IPP-over-USB, IPv6.** Each needs its own fixture.
- **Real timing, real media, real ink.** The simulator answers instantly; a test that depends on timing
  is testing the simulator, not the printer.

## Honest status

This fixture was written without a Rust toolchain on the machine that produced it, so it has not been
compiled or run yet: CI is its first compile. The test file `tests/ipp_sim_test.rs` drives every
scenario above, so the first CI run is also the fixture's first real exercise.
