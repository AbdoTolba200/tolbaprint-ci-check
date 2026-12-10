import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// Row 50.56, the Flutter half: a shortcut lands you where it says, with no taps.
///
/// The chain is: res/xml/shortcuts.xml -> an intent the host handles -> the host emits a
/// "launch_request" event -> the bridge turns the name into a section -> app.dart switches to it.
/// The Kotlin links in that chain (shortcut to intent to a LaunchRequest, core/LaunchRequest.kt)
/// cannot be tested from here. The last two links can, and nothing tested them: a grep across this
/// directory for the old event name came back empty before this file. The event was renamed from
/// "open_section" to "launch_request" when every door became one request; the payload key that
/// carries the section name did not change.
///
/// Removal proof: delete `if (!request.asksForNothing) launchRequest.value = request;` from
/// tolba_bridge.dart and the first test fails with the app still on the dashboard; make the bridge
/// fall back to a default section for a name it does not know and the second test fails.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  void mockHost() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          return {'hasSeenOnboarding': true};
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
    await t.pump(const Duration(milliseconds: 150));
  }

  testWidgets('a shortcut that names a section opens that section, with no tap', (t) async {
    mockHost();
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    expect(find.byType(ScanCenterScreen), findsNothing,
        reason: 'the app starts somewhere else, or the next assertion proves nothing');
    expect(find.byType(DashboardScreen), findsOneWidget,
        reason: 'the app starts on the dashboard, so what follows proves the section moved it');

    // The start_scan shortcut carries OPEN_SECTION=scanCenter (res/xml/shortcuts.xml).
    await emit(t, <String, dynamic>{
      'type': 'launch_request',
      'data': <String, dynamic>{'section': 'scanCenter'},
    });

    expect(find.byType(ScanCenterScreen), findsOneWidget,
        reason: 'the shortcut named a section and the app opened it without the user tapping');
    expect(find.byType(DashboardScreen), findsNothing,
        reason: 'the named section replaced the dashboard. A section name that arrived empty would '
            'leave the dashboard exactly where it was and still show no scan screen, so both halves '
            'are asserted: present, and no longer on the screen it started from');
    await t.pumpWidget(const SizedBox());
    await t.pump();
  });

  testWidgets('a section name the shell does not have opens nothing, not the wrong screen',
      (t) async {
    mockHost();
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();

    await emit(t, <String, dynamic>{
      'type': 'launch_request',
      'data': <String, dynamic>{'section': 'notASection'},
    });

    expect(find.byType(ScanCenterScreen), findsNothing,
        reason: 'an unknown name must not fall back to a default section');
    expect(find.byType(DashboardScreen), findsOneWidget,
        reason: 'a name the shell does not have opens nothing, so the app is still where it started');
    await t.pumpWidget(const SizedBox());
    await t.pump();
  });
}
