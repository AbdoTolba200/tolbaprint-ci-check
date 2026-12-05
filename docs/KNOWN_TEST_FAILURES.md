# Known test failures: the CI gate baseline

CI on the public mirror is not expected to be all-green while this file lists open
failures. The gate is:

> **Both jobs compile, both jobs execute their tests, and the set of failures is exactly
> the set below.** Any failure that is not on this list blocks a merge; any listed failure
> that starts passing should be removed from this list, not left to rot.

The list is deliberately in the repo and not in someone's head, so a run is compared
against a document rather than against a feeling.

## Baseline

- Run: **47507830655** (ci.yml, mirror main `ba0f892`), 2026-12-05 10:01Z
- Flutter: **1161 passed, 23 failed, 3 skipped** — the first run in which the Flutter
  tests executed at all (the analyze step had failed in every run since `485c9aa`).
- Kotlin: did not compile on this run (see "Repaired" below); the baseline for that job is
  the first run after `3bc90cd`.

## Open: expected failures (2)

These are real disagreements between the tests and the app, not test rot. Nothing in this
repo may fix, skip, or mark them expected by any other means.

| Job | Test | First seen |
| --- | --- | --- |
| android | `CloudGatewayTest > consent_requiresVersionProviderAndClasses` | 47508274913 |
| android | `RetryGatePolicyTest > anOldStoredInterruptedStageStillLoadsAndStillAsksTheUser` | 47508274913 |

Both are Kotlin and both were there in the first run in which that job compiled at all
(`47508274913`, mirror `3bc90cd`). The first is the consent gate's version/provider/classes
requirement; the second is an old stored interrupted stage loading and still asking the
user. Neither has been ruled on yet.

## Gate met

Recorded, so a later run cannot quietly redefine what "met" means:

- **47510716617** (mirror `21392c4`), 2026-12-05 10:42Z: rust-tests **2542 passed**;
  flutter **1183 passed, 0 failed, 3 skipped**; android-unit-tests **3054 tests
  completed, 2 failed, 15 skipped** - the two above and nothing else. That Flutter figure
  came from the single job then called `flutter-analyze-test`, which ran the analyzer and the
  tests in one place; since 8f5fdb3 they are `flutter-analyze` and `flutter-test`, so the
  number here is the test job's and the name is history rather than a job you can look for.
- Confirmed by the two runs before it on the same test tree: 47509770792 (`f83c786`) and
  47509844775 (`484ca30`), both 3054 / 2 / 15 with the same two names, and both Flutter
  green.

The baseline below is kept as the record of where the day started, not as the current set.

## Repaired since the baseline

Flutter, from the 23 failures in `47507830655`:

| Cause | Tests | Fix |
| --- | --- | --- |
| `DropdownButtonFormField.items` removed in Flutter 3.47 (3 analyze errors) | `row7_setup_capabilities_test.dart` | `547b338`, then `250a838` (return type), then `c772430` (read the DropdownButton's own items) |
| Bridge polling `Timer` not disposed inside the test body | 15 tests across `row7_setup_capabilities`, `row9_preview`, `row19_11_dashboard_tiles`, `row19_12_dashboard_empty_states`, `row19_14_mode_single_source` | `c48e37d` |
| Stat strip count (four vs five tiles; 19.11 names five) | `b_visual_fixes_320_test.dart`, 4 locale/theme variants | `dbd607a` - asserts five, by label, plus `dash-stat-unknown` absent |
| Dashboard empty-state count | `s1_screens_test.dart` | `3ee5236` - asserts each section by its own text or key |
| Stale "a blank notice starts the scan" | `row42_4_scan_notice_test.dart` | `4ad7c38` - removed; the surviving gate test is `Row42_4ScanStartGateTest.row42_4_a_blank_notice_is_a_failure_not_permission_to_scan` |
| ALLOW with no notice starts the scan | `row42_network_trust_test.dart` | `f75d34f` - ALLOW now carries the notice and continues through it |

Kotlin, from the first runs in which that job compiled (`47508274913`, then `47509572483`):

| Cause | Tests | Fix |
| --- | --- | --- |
| `isEmpty()` called on `DiscoveryResult` | `Row3_2DiscoveryFeaturesTest.kt` | `e7fe497`, then `985bda8` (the test needs a trust decision it can pass without the native core) |
| `PrintPayload` referenced unqualified after it moved to `model` | `AttributeCheckTableTest.kt`, `TransportOwnershipScalingTest.kt` | `25fcfd6` |
| Migration-chain tests hard-coded the chain ending at 20 | `PrintJobSettingsSentTests`, `Row11_3MigrationChainTest` | `ec57c2a` - assert the chain is contiguous and ends at `DATABASE_VERSION` |
| Index set did not allow SQLite's own TEXT-primary-key autoindex | `FaultEventMigrationTest` | `ec57c2a` - excludes `sqlite_autoindex_*` by name |
| `body.contains(code)` matched digits inside `expiresAt`/`ttlMs` | `LocalWebServiceHardeningTest` | `51075d6` - asserts the key set, the field values and a delimited token; body in every failure message |

The timer one is worth knowing about: `addTearDown(bridge.dispose)` is too late.
`flutter_test` checks for pending timers before tear-downs run, so the bridge has to be
disposed at the end of the test body, the way `printers_cluster_test.dart` does it.



These were in the 23 but are fixed, not listed as expected. Each was a pre-existing
defect that had never been seen because the gate had not run.

| Cause | Tests | Fix |
| --- | --- | --- |
| `DropdownButtonFormField.items` removed in Flutter 3.47 (3 analyze errors) | `row7_setup_capabilities_test.dart` | `547b338`, then `250a838` (return type), then `c772430` (read the DropdownButton's own items) |
| `isEmpty()` called on `DiscoveryResult` | `Row3_2DiscoveryFeaturesTest.kt` | `e7fe497` |
| `PrintPayload` referenced unqualified after it moved to `model` | `AttributeCheckTableTest.kt`, `TransportOwnershipScalingTest.kt` | `25fcfd6` |
| Bridge polling `Timer` not disposed inside the test body | 15 tests across `row7_setup_capabilities`, `row9_preview`, `row19_11_dashboard_tiles`, `row19_12_dashboard_empty_states`, `row19_14_mode_single_source` | `c48e37d` |

The timer one is worth knowing about: `addTearDown(bridge.dispose)` is too late.
`flutter_test` checks for pending timers before tear-downs run, so the bridge has to be
disposed at the end of the test body, the way `printers_cluster_test.dart` does it.

## A green here is a green on a copy

CI builds the public mirror, not the private branch. Production source is identical
between them; the mirror carries its own CI adaptations, and at the time of this baseline
two Flutter test files (`live_cancel_result_test.dart`, `print_summary_before_send_test.dart`)
were older on the mirror than on the branch. A green therefore covers the mirror's copies.
Check the two trees' `flutter_ui/test` and `app/src/test` directories when that matters.
