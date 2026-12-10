# Pumping widget tests in this tree

## The bridge rule

**A test that calls `bootstrap()` or `trackHeldJob()` disposes the bridge in its own body, not in a
teardown.**

The test binding checks for pending timers at the end of the test body, before `addTearDown` and
`tearDown` callbacks run. A bridge disposed in a teardown is therefore still holding its ticker when
that check fires, and the failure names a pending timer rather than the thing the test was about.
This bit three separate tests in one night, each time because the dispose was in a teardown.

```dart
final bridge = TolbaBridge();
await bridge.bootstrap();
try {
  // ... the test, including its assertions ...
} finally {
  bridge.dispose();          // in the body, before the binding's check
}
```

`TolbaBridge.dispose()` cancels the ticker, the hold ticker and the event subscription, so one call
is the whole release. If a screen is still mounted on the bridge, pump it away first
(`await tester.pumpWidget(const SizedBox())`), then dispose.

Read this before writing a widget test that asserts on a screen's contents.

`StaggeredEntrance` schedules entrance timers for the widgets it wraps: up to a 300 ms stagger
across the children, then a 180 ms entrance per child. A test that calls `pump()` once and then
asserts is asserting while those timers are still pending, and the failure it gets is the test
binding complaining about a pending timer, not a statement about the thing under test. That reads
like a real bug in the screen and sends you looking in the wrong place.

Pump past the stagger before asserting:

```dart
await tester.pumpWidget(const MaterialApp(home: MyScreen()));
await tester.pump(const Duration(milliseconds: 600));
expect(find.text('Ready'), findsOneWidget);
```

`pumpAndSettle()` works too when nothing on the screen animates forever (a progress indicator or a
looping animation will time it out). The explicit 600 ms pump is the safer default.

Two related points from the same failures:

- A test that only fails under `pump()` and passes under a 600 ms pump is telling you about the
  stagger, not about the screen. Fix the pump, then check whether the assertion still fails.
- When the screen renders a value that comes from the printer, assert the value the printer
  reported. A test that asserts a hard-coded default passes whether or not the reported value ever
  reaches the screen.

# CI test totals are not stable between runs

Do not predict a suite's total and treat a mismatch as a real change, and do not go looking for
tests nobody wrote when a total rises.

Measured on the rust job: between two runs whose commits added two `#[test]` functions, the total
rose by 12; between the next two, which added one, it rose by 9, with nine of the eleven test
binaries each gaining exactly one. The tree itself gained exactly three `#[test]` functions across
those three runs (`grep -c '#\[test\]'` per file: ipp.rs 103 -> 105, merge.rs 22 -> 23). A test
function cannot add a test to nine binaries, so the per-binary counts drift on their own.

What that means in practice:

- Report the raw number and the number of binaries. Do not present a predicted total as a check.
- A rise with no matching change in `#[test]` counts is noise. Say so and move on.
- The signals that do mean something are the failure, error and skip counts, and whether the job
  concluded success. Those have matched every time.

# addTearDown is not where a timer gets released

The pending-timer invariant is checked at the end of the test body, before tearDown callbacks run.
A test that starts a timer and releases it from `addTearDown` therefore still fails the invariant -
`TolbaBridge.bootstrap()` starts a 15 s ticker, `StaggeredEntrance` starts entrance timers - and a
test that passes in that shape is passing because the check did not run, which is indistinguishable
from passing because the behaviour is right.

Release it inside the body, through the same path the app uses:

```dart
final bridge = TolbaBridge();
await bridge.bootstrap();
// ... assertions ...
bridge.dispose(); // last line of the body, not addTearDown
```

`addTearDown` is for cleanup that cannot fail the test if it runs late: a viewport reset, a mock
handler being removed. It is not for a timer the test itself started.
