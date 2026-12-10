import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 50.93 - "الإمساك بالوصول نصفه مبنيّ: المستخدم يستطيع أن يُمسك مهمة جارية حتى شرط، ولا
/// يستطيع التطبيق أن يُظهر ما هو ممسوك."
///
/// The half this file proves: a screen shows what is held. The bridge could already read the
/// holds the host still has after a restart (refreshArrivalHolds), and a tile could already draw
/// one, but nothing put the two together - the section had no production importer, so a hold taken
/// before a restart existed in the host and nowhere a person could see it.
///
/// What it does NOT prove: that the host actually keeps a hold across a restart. That is Kotlin,
/// and this test answers getArrivalHolds from a mock, so it witnesses the screen's half only.
///
/// Mutations that must make these fail:
///  * unmounting ArrivalHoldSection from the diagnostics screen, or mounting it with a constant empty
///    list, leaves no tile for a hold the bridge knows about;
///  * dropping `bridge.arrivalHolds` in favour of the per-job getter leaves nothing to iterate;
///  * passing no onCancel drops the cancel button, and the second test then finds no 'held-cancel'.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  /// One hold, in the record shape `getArrivalHolds` answers with.
  Map<String, dynamic> holdRow() => <String, dynamic>{
        'holdId': 'h1',
        'jobId': 'job-7',
        'holdKind': 'network',
        'holdValue': 'HomeNet',
        'holdTimeoutMinutes': 120,
        'createdAt': DateTime.now().toUtc().millisecondsSinceEpoch,
        'status': 'waiting',
      };

  Future<TolbaBridge> boot(
    List<Map<String, dynamic>> holds,
    List<MethodCall> calls, {
    bool diagnosticsFails = false,
  }) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return <String, Object?>{
            'printers': [
              {
                'id': 'p1',
                'displayName': 'Office LaserJet',
                'vendor': 'HP',
                'model': 'Laser 400',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
                'connectionKind': 'network',
                'isFavorite': false,
                'isDefault': false,
              },
            ],
            'jobs': const <Object?>[],
            'settings': const <String, Object?>{},
          };
        case 'getArrivalHolds':
          return holds;
        // The diagnostics screen draws the queue, and the section with it, only once it has an
        // answer to show. An empty map is that answer: nothing invented, nothing refused.
        case 'getPrinterDiagnostics':
          if (diagnosticsFails) {
            throw PlatformException(code: 'UNAVAILABLE', message: 'host did not answer');
          }
          return <String, dynamic>{};
        case 'getPrinterCapabilities':
          return <String, dynamic>{};
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget app(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: DiagnosticsScreen(bridge: bridge),
      );

  testWidgets('a hold the host still has is shown on a screen, in words', (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final calls = <MethodCall>[];
    final bridge = await boot([holdRow()], calls);
    await tester.pumpWidget(app(bridge));
    await tester.pumpAndSettle();

    // The bridge read the host's holds at start; the screen must show that read, not a guess.
    expect(calls.map((c) => c.method), contains('getArrivalHolds'));
    expect(bridge.arrivalHolds, hasLength(1));

    // The section sits with the queue, which is far down a long list, so scroll to it the way a
    // person would rather than growing the viewport until it happens to be built.
    await tester.scrollUntilVisible(
      find.byKey(const ValueKey('held-jobs-live')),
      400,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('held-job-h1')), findsOneWidget,
        reason: 'a hold the bridge knows about has to be on a screen, not only in the bridge');
    // The line names the condition the user set, from the same table the queue uses.
    expect(find.text(holdText('ar', 'heldNetwork', 'HomeNet')), findsOneWidget);
    // And it says nothing was sent, which is the consequence a held job has.
    expect(find.text(holdText('ar', 'notSent')), findsOneWidget);

    bridge.dispose();
  });

  testWidgets('cancelling a held job asks the host, and the tile goes', (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final calls = <MethodCall>[];
    final bridge = await boot([holdRow()], calls);
    await tester.pumpWidget(app(bridge));
    await tester.pumpAndSettle();

    await tester.scrollUntilVisible(
      find.byKey(const Key('held-jobs-live')),
      400,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('held-cancel')));
    await tester.pumpAndSettle();

    final cancels = calls.where((c) => c.method == 'cancelHeldJob').toList();
    expect(cancels, hasLength(1),
        reason: 'cancelling has to reach the host: the queue job is the host\'s to cancel');
    expect((cancels.single.arguments as Map)['holdId'], 'h1');
    expect(find.byKey(const Key('held-job-h1')), findsNothing,
        reason: 'a cancelled hold is not still shown as held');
    expect(bridge.arrivalHolds, isEmpty);

    bridge.dispose();
  });

  testWidgets('no holds draws no section at all', (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final calls = <MethodCall>[];
    final bridge = await boot(const <Map<String, dynamic>>[], calls);
    await tester.pumpWidget(app(bridge));
    await tester.pumpAndSettle();

    expect(calls.map((c) => c.method), contains('getArrivalHolds'));
    expect(find.byKey(const ValueKey('held-jobs-live')), findsNothing,
        reason: 'an empty section is the host listing no holds, and it is not a card saying so');
    expect(find.byType(HeldJobTile), findsNothing);

    bridge.dispose();
  });

  testWidgets('a hold is shown even when the diagnostics load could not answer',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final calls = <MethodCall>[];
    final bridge = await boot([holdRow()], calls, diagnosticsFails: true);
    await tester.pumpWidget(app(bridge));
    await tester.pumpAndSettle();

    // The rest of the screen failed, and that is the point: a hold is not a diagnostics fact, so a
    // load failure elsewhere must not be able to hide that something is held.
    expect(find.byKey(const Key('held-job-h1')), findsOneWidget,
        reason: 'the section sits above the diagnostics conditional for exactly this case');

    bridge.dispose();
  });
}
