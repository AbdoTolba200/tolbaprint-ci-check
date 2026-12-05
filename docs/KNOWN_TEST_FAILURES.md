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

## Open: expected failures (7)

These are real disagreements between the tests and the app, not test rot. They are being
ruled on from the spec; nothing in this repo may fix, skip, or mark them expected by any
other means.

| Test file | Test name |
| --- | --- |
| `flutter_ui/test/b_visual_fixes_320_test.dart` | `HomeStatCardsNumbersStandOut_en_light` |
| `flutter_ui/test/b_visual_fixes_320_test.dart` | `HomeStatCardsNumbersStandOut_en_dark` |
| `flutter_ui/test/b_visual_fixes_320_test.dart` | `HomeStatCardsNumbersStandOut_ar_light` |
| `flutter_ui/test/b_visual_fixes_320_test.dart` | `HomeStatCardsNumbersStandOut_ar_dark` |
| `flutter_ui/test/s1_screens_test.dart` | `DashboardScreen with zero printers (empty-data guards) quick actions still navigate and the hero offers Discover — no .first crash, no fake printer` |
| `flutter_ui/test/row42_4_scan_notice_test.dart` | `Row42_4_NoNoticeFromTheHostMeansNoInventedNotice_AndTheScanStarts` |
| `flutter_ui/test/row42_network_trust_test.dart` | `Row42_3AllowAndMissingHostMethodDoNotBlock` |

What each one currently says:

- **HomeStatCardsNumbersStandOut (4 variants)** — the four locale/theme variants disagree
  about the home stat cards.
- **s1_screens dashboard empty data** — expects exactly 3 `EmptyState` widgets and finds 4,
  one of them keyed `dash-active-empty`. The question is whether the dashboard should
  render that fourth empty state.
- **Row42_4 scan notice** — the no-notice-from-the-host case.
- **Row42_3 network trust** — the allow-and-missing-host-method case.

## Repaired from the baseline (16 of the 23)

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
