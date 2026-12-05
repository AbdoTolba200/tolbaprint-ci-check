# Performance and reliability budget (spec 47)

Status column is honest: "guarded" means a unit test fails on regression; "not measured" means
nobody has measured it yet. Nothing here has been measured on a device. A script that would
measure is not a measurement; the commands below are how a number is produced, not numbers.

| Target (spec 47) | How to measure | Status |
|---|---|---|
| Discovery <= 5 s on a /24 | Stopwatch from scan start to last result on a real /24 with >= 1 printer; logcat pair below (47.2-D) | not measured |
| App open <= 2 s | `adb shell am start -W` (TotalTime), cold start, mid-range phone (47.2-C) | not measured |
| First preview page <= 1 s for a 50-page PDF | Log timestamp: file picked -> first thumbnail drawn; fixed 50-page fixture (47.2-P). Preview timing markers are not logged yet - see Gap G2 | not measurable yet (needs markers) |
| Memory < 300 MB | `adb shell dumpsys meminfo com.mtolba.printerhubpro` TOTAL PSS after previewing the 50-page PDF (47.2-M) | not measured |
| APK size < 40 MB per ABI | `.github/workflows/apk-size.yml` fails at or above 40 MiB per split APK (47.2-S; exactly 40 MiB fails, matching the strict `< 40 MB` in the spec and the strict constants in `PerformanceBudget.kt`). The file is added but has never run in CI: **not enforced** | not measured |
| Discovery success >= 95% | Declared device set + N runs each; success = printer found with correct address (47.3) | not measured (needs devices) |
| Model identification >= 90% | Same device set; compare identity.rs output with the printer's real model (47.3) | not measured (needs devices) |
| Opt-in field logging (protocol version + per-stage result, no user data) | Schema + writer in `native/printer_core/src/perf_budget.rs` (`FieldLogRecord` / `FieldLogWriter`), unit-tested as Row47_4FieldLoggingTest. lib.rs now compiles the module in all builds; `data/FieldLoggingStore.kt` is the Android store. Not wired: no stage call sites, no JNI sink, no Dart toggle (Gap G1) | implemented, not wired |
| Engine merge+serialize CPU cost | `cargo test perf_budget -- --nocapture` prints avg ms; fails above 20 ms | guarded (CI) |

## 47.2 measurement scripts (one command per target; scripts, not results)

Package: `com.mtolba.printerhubpro`. Launcher activity: `.FlutterFrontendActivity`.
Run each on a mid-range physical phone (the report row names the device), USB debugging on,
app installed from the release build under test.

### 47.2-C cold start <= 2 s

```sh
adb shell am force-stop com.mtolba.printerhubpro && sleep 2 && \
adb shell am start -W -n com.mtolba.printerhubpro/.FlutterFrontendActivity | grep -E 'TotalTime|WaitTime'
```

Record `TotalTime` (ms). Repeat 5 times with `force-stop` between runs; the report row carries
the median and the device. Cold start only: a warm start does not count.

### 47.2-M memory < 300 MB

Open the 50-page PDF fixture, page through the preview, then:

```sh
adb shell dumpsys meminfo com.mtolba.printerhubpro | grep -E 'TOTAL PSS|TOTAL:'
```

Record TOTAL PSS (kB) / 1024 = MB. Budget: < 300 MB.

### 47.2-D discovery <= 5 s on a /24

The app already logs the pipeline boundaries (`AndroidDiscoveryTools`):

```sh
adb logcat -c && adb logcat -v threadtime -s AndroidDiscoveryTools:D > /tmp/disco.log &
# trigger a full LAN discovery in the app on a /24 with at least one printer, then:
grep -E 'DISCOVERY PIPELINE (START|END)' /tmp/disco.log
```

The number is the timestamp delta between `=== DISCOVERY PIPELINE START ===` and
`=== DISCOVERY PIPELINE END ===`. The run is valid only on a real /24 (`ip addr` on the phone
shows a /24 Wi-Fi interface) with >= 1 printer answering.

### 47.2-P first preview page <= 1 s (not measurable yet - Gap G2)

The spec number is file-picked -> first thumbnail drawn for a fixed 50-page PDF. Neither
boundary is logged today. The measurement, once the markers land:

```sh
adb logcat -v threadtime | grep -E 'PREVIEW_PICKED|PREVIEW_FIRST_PAGE_DRAWN'
```

Gap G2: `data/PreviewTimingMarkers.kt` is the clock (injected time, unit-tested). Not called anywhere. The preview/builder slices must call it: emit `PREVIEW_PICKED` at document
selection and `PREVIEW_FIRST_PAGE_DRAWN` when the first page bitmap hits the screen. Until
then this row stays "not measurable", not "passed".

### 47.2-S APK size < 40 MB per ABI (CI workflow added, never run: not enforced)

The workflow file `.github/workflows/apk-size.yml` is added (ci.yml is untouched) but no CI run of it exists, so nothing enforces the budget yet. Its pins match ci.yml (Flutter 3.47.7, NDK 28.2.13676358, Java 17, platforms;android-34, build-tools 34.0.0). Its check step:

```yaml
      - name: APK size budget (spec 47.2, 40 MiB per ABI)
        run: |
          set -e
          found=0
          for apk in app/build/outputs/apk/release/*.apk; do
            [ -e "$apk" ] || continue
            found=1
            size=$(stat -c%s "$apk")
            echo "$apk: $((size / 1024 / 1024)) MiB ($size bytes)"
            if [ "$size" -ge 41943040 ]; then
              echo "::error::$apk reaches or exceeds the 40 MiB per-ABI budget (spec 47.2)"
              exit 1
            fi
          done
          [ "$found" = 1 ] || { echo "no release APKs produced"; exit 1; }
```

Status stays "not measured" until this step runs in CI or the same check is run by hand on a
release build and the number lands in the report table.

## 47.3 reliability on a named device set

Both 47.3 targets are ratios over a declared device set, not one-off observations. The named
set, the run count per device, and the per-run outcomes are recorded through the acceptance
harness (`docs/ACCEPTANCE_HARNESS.md`, Row38_23RealDeviceMatrixTest); each run's discovery
time comes from 47.2-D and each model identification is compared against the printer's real
model as printed on its label or web page. No devices have been named yet, so both rows stay
"not measured (needs devices)".

## 47.4 opt-in field logging: what exists and what is missing

Exists (this slice, unit-tested):

- `FieldLogRecord` / `FieldProtocol` / `FieldStage` / `FieldResult` /
  `FieldLogWriter` in `native/printer_core/src/perf_budget.rs`.
- The schema is structurally incapable of carrying user data or document content: every
  payload field is a closed enum or a number (protocol version, stage, result class,
  duration, timestamp). There is no message, host, job, file or document field to abuse.
- Default is off: `FieldLogWriter::disabled` drops every record; logging is opt-in per spec.

Missing (owned by other builders; nothing here is claimed done):

- **Gap G1a - engine wiring (Rust, lib.rs owner):** lib.rs currently declares
  `#[cfg(test)] mod perf_budget;`. Shipping needs the cfg gate dropped and
  `FieldLogWriter` records emitted at the discovery/identify/connect/submit/status stages.
- **Gap G1b - Android sink + toggle (Kotlin half, patch-ready below):** a DataStore flag
  (default off) and a sink appending JSON Lines to an app-private file with a size cap.
- **Gap G1c - settings UI (Dart, owned by B6):** the opt-in toggle bound to the flag.

Patch-ready Kotlin half (G1b) - new file, not applied, placed here because the owning slice's
file list is not mine:

```kotlin
// app/src/main/java/com/mtolba/printerhubpro/data/FieldLoggingStore.kt  (this is the file now in the tree; kept here as the original sketch)
package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.fieldLogDataStore by preferencesDataStore(name = "tolbaprint_field_log")

/**
 * Spec 47.4: opt-in field logging. Default OFF. When on, the engine's FieldLogWriter lines
 * (protocol version + per-stage result, no user data, no document content) are appended to
 * an app-private JSONL file, rotated at 256 KiB by simple truncation of the oldest half.
 * The file never leaves the device except by an explicit user share action.
 */
class FieldLoggingStore(private val context: Context) {

    private object Keys {
        val enabled = booleanPreferencesKey("fieldLoggingEnabled")
    }

    val enabled: Flow<Boolean> = context.fieldLogDataStore.data.map { it[Keys.enabled] ?: false }

    suspend fun setEnabled(value: Boolean) {
        context.fieldLogDataStore.edit { it[Keys.enabled] = value }
    }

    /** App-private destination for the Rust writer's JSONL output. */
    fun logFile(): File = File(context.filesDir, "field_log.jsonl")
}
```

The Dart toggle (G1c) reads/writes `fieldLoggingEnabled` through the settings channel; the
exact Dart file belongs to B6 and is deliberately not sketched here.

## 47.5 the report the spec asks for

One row per target with: device model, Android version, date, measured value, pass/fail.
A row without a device and a number stays "not measured". Today's report, complete:

| Target | Device model | Android version | Date | Measured value | Pass/fail |
|---|---|---|---|---|---|
| Discovery <= 5 s on a /24 | - | - | - | not measured | - |
| App open <= 2 s | - | - | - | not measured | - |
| First preview page <= 1 s (50-page PDF) | - | - | - | not measurable yet (Gap G2) | - |
| Memory < 300 MB | - | - | - | not measured | - |
| APK size < 40 MB per ABI | - | - | - | not measured | - |
| Discovery success >= 95% | - | - | - | not measured (needs devices) | - |
| Model identification >= 90% | - | - | - | not measured (needs devices) | - |
| Field logging off by default | any emulator | any | - | Row47_4FieldLoggingTest unit tests (cargo test) | guarded in CI once compiled |
| Engine merge+serialize < 20 ms avg | CI runner | - | - | `cargo test perf_budget` prints the number | guarded (CI) |

## Rules

- Nobody edits a "not measured" into a number without the command output in hand.
- Nobody widens the 47.4 schema without changing the spec and Row47_4FieldLoggingTest.
