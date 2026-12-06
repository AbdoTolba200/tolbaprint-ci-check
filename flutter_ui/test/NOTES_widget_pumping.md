# Pumping widget tests in this tree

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
