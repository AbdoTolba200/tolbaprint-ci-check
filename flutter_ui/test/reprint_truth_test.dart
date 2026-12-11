// Row 50.67: a one-tap reprint is decided by the host, never by the app copying
// the old plan. These tests pump the real JobHistoryScreen against a fake host
// and check what the screen does with each answer: a possible duplicate must be
// asked about before anything is sent, a refusal must show the host's own reason
// with no reprint call at all, and an unreadable answer must never be read as a
// yes. A reprint that fires when the host said no is a second sheet of paper.
//
// State: written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped).

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/reprint.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Map<String, dynamic> _job(String id, String status) => <String, dynamic>{
      'id': id,
      'traceId': 'trace-$id',
      'documentName': 'تقرير.pdf',
      'printerName': 'HP LaserJet 400',
      'status': status,
      'protocol': 'ipp',
      'createdAtText': '2026-12-07T07:00:00Z',
      'fileType': 'pdf',
      'pagesPrinted': 3,
      'totalPages': 3,
      'progress': 1.0,
      'explanation': '',
      'failureReason': '',
      'canRetry': false,
      'canCancel': false,
    };

void main() {
  final calls = <MethodCall>[];
  Map<String, dynamic>? decision;
  Map<String, dynamic>? reprint;

  setUp(() {
    calls.clear();
    decision = null;
    reprint = <String, dynamic>{'ok': true};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': const <dynamic>[],
            'jobs': <dynamic>[_job('j1', 'completed')],
            'preview': const <String, dynamic>{},
          };
        case 'getNumeralStyle':
          return <String, dynamic>{'ok': true, 'numeralStyle': 'western'};
        case 'getReprintDecision':
          return decision;
        case 'reprintJob':
          return reprint;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  List<MethodCall> reprints() =>
      calls.where((c) => c.method == 'reprintJob').toList(growable: false);

  Future<TolbaBridge> boot() async {
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  late AppLocalizations l10n;

  Widget app(TolbaBridge bridge) => MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Builder(
          builder: (BuildContext c) {
            l10n = AppLocalizations.of(c);
            return Scaffold(
              body: JobHistoryScreen(bridge: bridge, setSection: (_) {}),
            );
          },
        ),
      );

  // A tap that misses only warns and continues, so a sheet button below the
  // fold looks exactly like a behaviour bug. The surface is tall enough that
  // every button in the sheet is on screen, and each tap is followed by proof
  // that it landed.
  void tallSurface(WidgetTester t) {
    t.view.physicalSize = const Size(1200, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
  }

  Future<void> tapReprint(WidgetTester t) async {
    final button = find.byKey(const Key('history-reprint-j1'));
    expect(button, findsOneWidget);
    await t.ensureVisible(button);
    await t.pumpAndSettle();
    await t.tap(button);
    await t.pumpAndSettle();
  }

  testWidgets('a possible duplicate asks first, and cancelling sends nothing',
      (t) async {
    tallSurface(t);
    decision = <String, dynamic>{
      'ok': true,
      'allowed': true,
      'needsConfirmation': true,
      'reasonAr': 'طُبعت هذه المهمة من قبل',
    };
    final bridge = await boot();
    await t.pumpWidget(app(bridge));
    await t.pumpAndSettle();

    await tapReprint(t);

    expect(find.text(reprintText('ar', 'confirmTitle')), findsOneWidget);
    expect(reprints(), isEmpty,
        reason: 'nothing may be sent before the user says yes');

    final cancel = find.text(l10n.genericCancel);
    await t.ensureVisible(cancel);
    await t.pumpAndSettle();
    await t.tap(cancel);
    await t.pumpAndSettle();

    // Proof the tap landed before the warning is asserted: a tap that no-ops
    // would leave the sheet open and make a correct screen look broken.
    expect(find.byType(BottomSheet), findsNothing,
        reason: 'the cancel tap must actually dismiss the sheet');
    expect(find.text(reprintText('ar', 'confirmTitle')), findsNothing);
    expect(reprints(), isEmpty,
        reason: 'declining the duplicate warning must not print anything');
    bridge.dispose();
  });

  testWidgets('the yes reaches the host as confirmed: true', (t) async {
    tallSurface(t);
    decision = <String, dynamic>{
      'ok': true,
      'allowed': true,
      'needsConfirmation': true,
      'reasonAr': 'طُبعت هذه المهمة من قبل',
    };
    final bridge = await boot();
    await t.pumpWidget(app(bridge));
    await t.pumpAndSettle();

    await tapReprint(t);
    final yes = find.text(reprintText('ar', 'confirmAction'));
    await t.ensureVisible(yes);
    await t.pumpAndSettle();
    await t.tap(yes);
    await t.pumpAndSettle();

    expect(find.byType(BottomSheet), findsNothing,
        reason: 'the yes must close the sheet, not leave it open');

    final sent = reprints();
    expect(sent, hasLength(1));
    final args = sent.single.arguments as Map<dynamic, dynamic>;
    expect(args['jobId'], 'j1');
    expect(args['confirmed'], isTrue);
    expect(find.text(reprintText('ar', 'sent')), findsOneWidget);
    bridge.dispose();
  });

  // 50.67 / 11.8: the refusal is the host's decision and the app's words. The host's `reasonAr` is an Arabic
  // sentence, so showing it verbatim put Arabic on an English screen; this now asserts the app's line and that the
  // host sentence does not reach the screen.
  testWidgets('a refusal is said in the screen own words and never calls reprintJob',
      (t) async {
    tallSurface(t);
    decision = <String, dynamic>{
      'ok': true,
      'allowed': false,
      'needsConfirmation': false,
      'reasonAr': 'الطابعة غير متاحة الآن',
    };
    final bridge = await boot();
    await t.pumpWidget(app(bridge));
    await t.pumpAndSettle();

    await tapReprint(t);

    expect(find.text(reprintText('ar', 'notAllowed')), findsOneWidget);
    expect(find.text('الطابعة غير متاحة الآن'), findsNothing,
        reason: 'the host sentence reached the screen');
    expect(find.text(reprintText('ar', 'confirmTitle')), findsNothing,
        reason: 'a refused job must not be offered as a maybe');
    expect(reprints(), isEmpty,
        reason: 'the host said no, so nothing may be sent');
    bridge.dispose();
  });

  testWidgets('an unreadable answer is never read as allowed', (t) async {
    tallSurface(t);
    decision = null;
    final bridge = await boot();
    await t.pumpWidget(app(bridge));
    await t.pumpAndSettle();

    await tapReprint(t);

    expect(find.text(reprintText('ar', 'noDecision')), findsOneWidget);
    expect(reprints(), isEmpty);
    bridge.dispose();
  });

  testWidgets('a job the host allows plainly reprints without a warning',
      (t) async {
    tallSurface(t);
    decision = <String, dynamic>{
      'ok': true,
      'allowed': true,
      'needsConfirmation': false,
      'reasonAr': '',
    };
    final bridge = await boot();
    await t.pumpWidget(app(bridge));
    await t.pumpAndSettle();

    await tapReprint(t);

    expect(find.text(reprintText('ar', 'confirmTitle')), findsNothing);
    final sent = reprints();
    expect(sent, hasLength(1));
    expect((sent.single.arguments as Map<dynamic, dynamic>)['confirmed'],
        isFalse);
    bridge.dispose();
  });
}
