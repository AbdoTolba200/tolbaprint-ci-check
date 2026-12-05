import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.65, acceptance line: «الوصول إلى أي مهمة قديمة في ثلاث خطوات أو أقل، وإعادة طباعتها دون المرور بكل شاشات
/// الإعداد» - reach any old job in three steps or fewer, and reprint it without crossing the whole setup flow.
///
/// The steps this counts: the history list is one, the job's own row is two, its reprint control is three. What the test
/// holds is that the reprint crosses no section at all - the screen's setSection is never called - so no setup screen
/// can be inserted between the row and the print without failing here. The other half, that the printer is really
/// reachable, is the host's live re-check, which is why the decision is asked for before anything is sent.
///
/// Add a setSection call to the reprint path - say, sending the user to print setup first - and the first test fails
/// by name.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const MethodChannel channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  final List<MethodCall> calls = <MethodCall>[];
  bool needsConfirmation = false;

  Map<String, Object?> theJob() => <String, Object?>{
        'id': 'job-1',
        'documentName': 'doc.pdf',
        'printerName': 'Printer One',
        'status': 'completed',
        'createdAtText': '2026-12-05T09:00:00',
        'fileType': 'pdf',
        'totalPages': 2,
        'pagesPrinted': 2,
      };

  setUp(() {
    calls.clear();
    needsConfirmation = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall call) async {
      calls.add(call);
      switch (call.method) {
        case 'getJobs':
          return <Object?>[theJob()];
        case 'getPrinters':
          return <Object?>[
            <String, Object?>{'id': 'prn-1', 'displayName': 'Printer One'},
          ];
        case 'getDiscoveryState':
          return <String, Object?>{};
        case 'getReprintDecision':
          // The host's reply carries ok, per FlutterUiBridgeContract and the FlutterFrontendActivity
          // branch: {ok: true, allowed, needsConfirmation, reasonAr}. ReprintDecision.fromMap reads any
          // reply without ok == true as "no usable answer", so a fixture that leaves it out can never
          // reach the reprint path and would quietly stop testing it.
          return <String, Object?>{
            'ok': true,
            'allowed': true,
            'needsConfirmation': needsConfirmation,
            'reasonAr': '',
          };
        case 'reprintJob':
          return <String, Object?>{'ok': true, 'code': 'OK'};
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<List<AppSection>> pumpAndReprint(WidgetTester tester) async {
    final List<AppSection> sections = <AppSection>[];
    await tester.binding.setSurfaceSize(const Size(600, 1600));
    final TolbaBridge bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: JobHistoryScreen(bridge: bridge, setSection: sections.add)),
    ));
    await tester.pump();
    // The row enters through StaggeredEntrance: initState schedules a Future.delayed, and
    // _controller.forward() only runs when that timer fires. Advancing the clock by 250ms fires the
    // timer and then draws that frame, which is the animation's first tick at t=0 - opacity still 0,
    // and a FadeTransition at zero opacity does not hit test, so the tap fell through to the scroll
    // view. One more frame past the 150ms fade puts the row on screen and tappable.
    await tester.pump(const Duration(milliseconds: 250));
    await tester.pump(const Duration(milliseconds: 250));

    final Finder reprint = find.byKey(const Key('history-reprint-job-1'));
    await tester.ensureVisible(reprint);
    await tester.pump();
    // Diagnostic: name the state instead of inferring it. Two signals disagreed - the row is built
    // with busy: false and the button reads enabled in the source, yet no bridge call was recorded -
    // so the next run says whether onPressed is null at the moment of the tap.
    final IconButton control = tester.widget<IconButton>(reprint);
    expect(control.onPressed, isNotNull,
        reason: 'the reprint control must be enabled before the tap, or the tap cannot do anything');
    await tester.tap(reprint);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 250));
    return sections;
  }

  testWidgets('reprinting from the row crosses no setup screen', (tester) async {
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final List<AppSection> sections = await pumpAndReprint(tester);

    expect(sections, isEmpty, reason: 'the reprint must not route through setup, or any other section');
    final List<MethodCall> sent = calls.where((MethodCall c) => c.method == 'reprintJob').toList();
    expect(sent, hasLength(1), reason: 'one tap reprints, and it reprints once');
  });

  testWidgets('a possible duplicate asks before it sends, and still crosses no section', (tester) async {
    addTearDown(() => tester.binding.setSurfaceSize(null));
    needsConfirmation = true;
    final List<AppSection> sections = await pumpAndReprint(tester);

    expect(sections, isEmpty);
    expect(calls.where((MethodCall c) => c.method == 'getReprintDecision'), isNotEmpty);
    expect(calls.where((MethodCall c) => c.method == 'reprintJob'), isEmpty,
        reason: 'a duplicate risk must not send on the strength of one tap');
  });
}
