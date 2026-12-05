# Done definition (spec section 48, rows 48.1 to 48.3)

The spec's own correction: do not run everything as one uninterrupted pass, because that produces
completion reports that prove nothing. Work moves between workstreams without asking permission, but
a workstream counts as done only with all four of these:

1. Code in the tree.
2. Integration across the layers (Flutter, Kotlin, Rust).
3. A test that asserts it.
4. Inspectable evidence: a log, a screenshot, a short recording, or test output.

A workstream that is not complete is named with its reason, never grouped with the finished ones.

How this repository applies it:

| Gate | Where it is enforced |
|---|---|
| Rust tests | .github/workflows/ci.yml `rust-tests` |
| Flutter analyze (counts ratcheted against .github/analyze-baseline.json) | ci.yml `flutter-analyze` |
| Flutter tests | ci.yml `flutter-test` |
| Kotlin unit tests and debug build | ci.yml `android-unit-tests` |
| APK size | .github/workflows/apk-size.yml |
| Printer simulator wire and emulator steps | .github/workflows/printer-sim.yml |
| Release signing and contents | .github/workflows/release.yml (owner secrets required) |

Not enforced by anything: item 4 (attached evidence) and anything on a real printer. The per-row
status report is docs/SPEC_STATUS_AREA_F.md; it is a document, and no test checks it.
