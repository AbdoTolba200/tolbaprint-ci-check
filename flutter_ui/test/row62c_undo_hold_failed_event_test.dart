import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

/// 62c/62d: the undo window's failure event, and whether it reaches the watcher at all.
///
/// The host sends `undo_hold_failed` FLAT: type, holdId and failureCode at the top of the map
/// (FlutterFrontendActivity.kt:5089-5096, the same shape as url_fetch_progress at :1241-1244).
/// The Dart handler read it out of `data`, which this event does not have, so the payload was
/// dropped every time and `undoHoldFailure` never changed: a hold that failed while dispatching
/// was never noticed, and the card kept waiting for its next poll to say so.
///
/// What this proves: a flat event sets the notifier and wakes the watcher (the poll count goes up),
/// a nested one still does for any sender that wraps it, and an event with no hold id wakes
/// nothing - it is not the failure of any hold.
///
/// Red by mutation: read `data` only again (test 1), drop the `raw` fallback for a wrapped event
/// (test 2), or set the notifier with an empty hold id (test 3).
///
/// Where the defect came from, because the fix is one case and the lesson is every comment in that
/// contract: the class comment above the switch lists the event shapes as
/// {"type": ..., "data": {...}} and that is true of most of them, so the handler read `data` for
/// every case. url_fetch_progress, eight lines above this one, is flat and reads `raw` - the same
/// switch already knew, in a comment, that not every event nests. This is the second time tonight
/// a comment cost hours: METHOD_RELEASE_HELD_JOB is described as the undo-window release, and the
/// undo window uses a different call. A comment in that contract is read as a specification, so a
/// wrong one is a defect with a longer life than the code it describes.
///
/// What it does NOT cover: the Kotlin side, which sends the event (FlutterFrontendActivity.kt is
/// not this lane's file, and the emission is read, not run). And it does not prove the card that
/// listens actually refreshes its text: this asserts the bridge's own effect - the notifier and the
/// extra poll - which is what the card's listener hangs off.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late int polls;

  void mockHost() {
    polls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          return {'hasSeenOnboarding': true};
        case 'getUndoHoldState':
          polls++;
          return null; // the engine did not describe the hold: the watch keeps looking
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  /// The host's own event, on the channel it really uses.
  Future<void> emit(WidgetTester t, Map<String, dynamic> event) async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .handlePlatformMessage(_events.name, _codec.encodeSuccessEnvelope(event), (_) {});
    await t.pump();
    await t.pump(const Duration(milliseconds: 50));
  }

  /// The bridge is handed back rather than disposed in a tear-down: the binding checks for pending
  /// timers at the end of the test body, before tear-downs run, and bootstrap and trackHeldJob both
  /// leave periodic timers alive.
  Future<TolbaBridge> started(WidgetTester t) async {
    final bridge = TolbaBridge();
    await t.pumpWidget(const SizedBox());
    await bridge.bootstrap();
    await t.pump();
    return bridge;
  }

  testWidgets('a flat undo_hold_failed event reaches the hold watcher', (t) async {
    mockHost();
    final bridge = await started(t);
    try {
      bridge.trackHeldJob('h1', 'trace-1');
      await t.pump();
      final afterStart = polls;
      expect(afterStart, greaterThanOrEqualTo(1), reason: 'starting a watch looks at the hold once');

      // Exactly the host's shape: no `data`, the three keys at the top.
      await emit(t, <String, dynamic>{
        'type': 'undo_hold_failed',
        'holdId': 'h1',
        'failureCode': 'DISPATCH_FAILED',
      });

      expect(bridge.undoHoldFailure.value?['holdId'], 'h1');
      expect(bridge.undoHoldFailure.value?['failureCode'], 'DISPATCH_FAILED');
      expect(polls, greaterThan(afterStart),
          reason: 'the event must make the bridge look at the held job again, not wait for the ticker');
    } finally {
      bridge.dispose();
    }
  });

  testWidgets('the same event nested under data still reaches it', (t) async {
    mockHost();
    final bridge = await started(t);
    try {
      bridge.trackHeldJob('h2', 'trace-2');
      await t.pump();
      final afterStart = polls;

      await emit(t, <String, dynamic>{
        'type': 'undo_hold_failed',
        'data': <String, dynamic>{'holdId': 'h2', 'failureCode': 'SEND_LOST'},
      });

      expect(bridge.undoHoldFailure.value?['holdId'], 'h2');
      expect(bridge.undoHoldFailure.value?['failureCode'], 'SEND_LOST');
      expect(polls, greaterThan(afterStart));
    } finally {
      bridge.dispose();
    }
  });

  testWidgets('an event with no hold id wakes nothing', (t) async {
    mockHost();
    final bridge = await started(t);
    try {
      bridge.trackHeldJob('h3', 'trace-3');
      await t.pump();
      final afterStart = polls;

      await emit(t, <String, dynamic>{'type': 'undo_hold_failed', 'failureCode': 'DISPATCH_FAILED'});

      expect(bridge.undoHoldFailure.value, isNull,
          reason: 'a failure with no hold id is not the failure of any hold');
      expect(polls, afterStart, reason: 'and it must not send the watcher looking for one');
    } finally {
      bridge.dispose();
    }
  });
}
