import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// 50.51: the scan shortcut opens the scan centre - on a cold start and with the app already open.
///
/// The defect this file is about was on the cold start only, and it was not in the activity: the extra was read
/// correctly all the way through (shortcuts.xml -> LaunchRequest.onColdStart -> OpenSection.normalize -> the
/// launch_request event), and the shell then dropped it. The door arrives while `_bootstrap` is still awaiting, so
/// the listener parks it in `_doorSection` because `!_ready`; the bootstrap used to clear that field when onboarding
/// was off and then land on `launchedSection ?? default`, and `launchedSection` was already null because the
/// listener had taken the request. The door was honoured for one frame and overwritten by Home - which is why the
/// rig saw a stable Home rather than a flicker.
///
/// Three cases, because the fix must not buy the cold door by breaking the other two:
///  - a door delivered during the bootstrap await lands on the scan centre;
///  - a door delivered once the shell is ready lands on the scan centre (the warm path, which worked before);
///  - no door at all lands on the same default it lands on today.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late bool holdBootstrap;
  late bool uiPrefsAsked;

  setUp(() {
    pendingSharedFile.value = null;
    shareArrived.value = false;
    holdBootstrap = false;
    uiPrefsAsked = false;
  });

  void mockHost() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          uiPrefsAsked = true;
          // The window the real host's event lands in: the bridge opens the event channel at the end of
          // TolbaBridge.bootstrap(), so the launch_request arrives while AppState._bootstrap is still awaiting
          // getUiPrefs - after the listener is attached, before the shell is ready.
          // A fake-time delay, so a pump advances it: the real host's event lands in this window.
          if (holdBootstrap) await Future<void>.delayed(const Duration(milliseconds: 200));
          return {'hasSeenOnboarding': true};
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  /// The host's own event, on the host's own channel: the same shape FlutterFrontendActivity.flushPendingLaunch
  /// sends for the scan shortcut.
  Future<void> deliverScanShortcut() async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
      _events.name,
      _codec.encodeSuccessEnvelope(<String, dynamic>{
        'type': 'launch_request',
        'data': <String, dynamic>{'section': 'scanCenter'},
      }),
      (_) {},
    );
  }

  testWidgets('a scan shortcut on a cold start lands on the scan centre', (t) async {
    mockHost();
    holdBootstrap = true;
    await t.pumpWidget(const TolbaPrintFlutterApp());
    // Run the bridge's own bootstrap until the shell is awaiting the host's prefs - that is the window the real
    // event lands in, because the event channel is opened at the end of TolbaBridge.bootstrap().
    for (var i = 0; i < 30 && !uiPrefsAsked; i++) {
      await t.pump(const Duration(milliseconds: 10));
    }
    expect(uiPrefsAsked, isTrue, reason: 'the shell must reach its prefs read, or this test is not in the window');
    await deliverScanShortcut();
    await t.pump();
    // Not pumpAndSettle: the shell keeps a frame scheduled while it loads, so settling never comes. Pump until the
    // landing is on screen instead, which is also what the rig's poll does.
    for (var i = 0; i < 60; i++) {
      await t.pump(const Duration(milliseconds: 100));
      if (find.byType(ScanCenterScreen).evaluate().isNotEmpty ||
          find.byType(DashboardScreen).evaluate().isNotEmpty) {
        break;
      }
    }
    expect(find.byType(ScanCenterScreen), findsOneWidget);
    expect(find.byType(DashboardScreen), findsNothing);
  });

  testWidgets('a scan shortcut with the app already open lands on the scan centre', (t) async {
    mockHost();
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    expect(find.byType(DashboardScreen), findsOneWidget);
    await deliverScanShortcut();
    await t.pumpAndSettle();
    expect(find.byType(ScanCenterScreen), findsOneWidget);
  });

  testWidgets('with no door the shell still lands where it lands today', (t) async {
    mockHost();
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    expect(find.byType(DashboardScreen), findsOneWidget);
    expect(find.byType(ScanCenterScreen), findsNothing);
  });
}
