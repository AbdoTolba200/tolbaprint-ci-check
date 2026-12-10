// A print door opened on a first launch must survive onboarding.
//
// Row 51.62's probe (Row51_62FrameworkClassLoadTest.observeAppPrintEntryClassLoads) launches the
// app's own Quick Print door and waits for the Print Source heading. On a fresh install the heading
// never arrives, and the reason is here: onboarding is shown first, and completing it replaced the
// section the door asked for with sectionAfterOnboarding, which knows nothing about doors. The app
// then sits on discovery or the dashboard while the probe waits for a screen nobody navigated to.
//
// The door is read at bootstrap ("50.51: a door that launched the app outranks the default
// landing"), so the fix is to keep it across onboarding rather than to re-read the intent: the
// intent is gone by then, and reading it twice would reopen a screen the user has already left.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  void mockHost({required bool seenOnboarding}) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          return {'hasSeenOnboarding': seenOnboarding};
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

  testWidgets('a print door opened on a first launch still lands on Print Source', (t) async {
    mockHost(seenOnboarding: false);
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    expect(find.byType(TolbaOnboardingScreen), findsOneWidget,
        reason: 'this is a first launch, so onboarding has to be the screen before anything else');

    // The Quick Print door, delivered the way the host delivers it.
    await emit(t, <String, dynamic>{
      'type': 'launch_request',
      'data': <String, dynamic>{'section': 'printSource'},
    });
    expect(find.byType(PrintSourceScreen), findsNothing,
        reason: 'onboarding still covers the shell, so the heading cannot be on screen yet');

    await t.tap(find.byKey(const Key('onb-skip')));
    await t.pumpAndSettle();

    expect(find.byType(PrintSourceScreen), findsOneWidget,
        reason: 'the door asked for the print source step, and finishing onboarding must not '
            'replace it with the first-run default');
    await t.pumpWidget(const SizedBox());
    await t.pump();
  });

  testWidgets('a first launch with no door still lands on the first-run section', (t) async {
    // The other side of the fix: not every first launch may open the print flow.
    mockHost(seenOnboarding: false);
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    expect(find.byType(TolbaOnboardingScreen), findsOneWidget);
    await t.tap(find.byKey(const Key('onb-skip')));
    await t.pumpAndSettle();
    expect(find.byType(PrintSourceScreen), findsNothing,
        reason: 'nothing asked for the print flow, so onboarding ends where it always ended');
    await t.pumpWidget(const SizedBox());
    await t.pump();
  });
}
