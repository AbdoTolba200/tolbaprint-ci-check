# Performance and reliability budget (spec 47)

Status column is honest: "guarded" means a unit test fails on regression; "not measured" means nobody has measured it yet. Nothing here has been measured on a device.

| Target (spec 47) | How to measure | Status |
|---|---|---|
| Discovery <= 5 s on a /24 | Stopwatch from scan start to last result on a real /24 with >= 1 printer; log from DiscoveryCoreEngine | not measured |
| App open <= 2 s | `adb shell am start -W` (TotalTime), cold start, mid-range phone | not measured |
| First preview page <= 1 s for a 50-page PDF | Log timestamp: file picked -> first thumbnail drawn; use a fixed 50-page fixture | not measured |
| Memory < 300 MB | `adb shell dumpsys meminfo <pkg>` after previewing the 50-page PDF | not measured |
| APK size < 40 MB per ABI | CI step printing `ls -l` of split APKs | not measured |
| Discovery success >= 95% | Declared device set + N runs each; success = printer found with correct address | not measured (needs devices) |
| Model identification >= 90% | Same device set; compare identity.rs output with the printer's real model | not measured (needs devices) |
| Opt-in field logging (protocol version + per-stage result, no user data) | Not implemented; needs a settings toggle, a schema and a destination | not implemented |
| Engine merge+serialize CPU cost | `cargo test perf_budget -- --nocapture` prints avg ms; fails above 20 ms | guarded (CI) |

## Rules for the report the spec asks for
One row per target with: device model, Android version, date, measured value, pass/fail. A row without a device and a number stays "not measured".

## Suggested CI addition (not applied)
Print split-APK sizes and fail above 40 MB. I did not touch the workflow files.
