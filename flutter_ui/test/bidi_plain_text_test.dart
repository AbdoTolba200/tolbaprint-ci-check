import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/failure_reroute.dart';
import 'package:tolbaprint_flutter_ui/src/models/history_query.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_plan_record.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/share_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/failure_reroute_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_adjustments_block.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_plan_section.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_card.dart';

/// The screens that still drew a host value with a plain Text. A plain Text inherits the ambient direction, so in an
/// English (LTR) interface an Arabic printer name with a Latin model in it renders in the wrong order. Each test
/// mounts the real screen or widget under an English locale and reads the widget that actually paints the value:
/// the line must declare its own direction and must carry the isolated Latin run. Before the change the line has no
/// direction of its own (null) and no isolate, so every one of these fails for its own reason.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  // A document name and a printer name as the host reports them: Arabic words with a Latin model inside.
  const doc = 'تقرير HP LaserJet M404dn';
  const printer = 'طابعة المكتب HP LaserJet';
  const hostReason = 'الطابعة 192.168.1.50 لا تستجيب';

  Widget english(Widget child) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  /// A bare card or tile has no scroll view of its own.
  Widget englishScroll(Widget child) => english(SingleChildScrollView(child: child));

  /// A lazy ListView only builds what fits; a tall surface keeps the line in the tree.
  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(900, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  Text? lineShowing(WidgetTester t, String needle) {
    for (final w in t.widgetList<Text>(find.byType(Text))) {
      if ((w.data ?? '').contains(needle)) return w;
    }
    return null;
  }

  /// The value reads in its own direction (RTL) inside an LTR interface, and the Latin run inside it is isolated.
  void expectOwnDirection(WidgetTester t, String needle) {
    final w = lineShowing(t, needle);
    expect(w, isNotNull, reason: 'no line shows "$needle"');
    expect(w!.data, contains('\u2068'), reason: 'the Latin run inside "$needle" is isolated');
    expect(w.textDirection, TextDirection.rtl,
        reason: '"$needle" reads in its own direction, not the interface direction');
  }

  Map<String, dynamic> job() => {
        'id': 'j1',
        'traceId': 't1',
        'documentName': doc,
        'printerName': printer,
        'status': 'printing',
        'protocol': 'IPP',
        'createdAtText': '2026-12-05 10:00:00',
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 5,
        'progress': 0.2,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': true,
      };

  Map<String, dynamic> printerMap({bool isDefault = false}) => {
        'id': 'p1',
        'displayName': printer,
        'model': 'HP LaserJet',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'isDefault': isDefault,
        'ipAddress': '192.168.1.50',
      };

  Future<TolbaBridge> boot({Map<String, dynamic>? adjustments}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': [job()],
          'settings': const {},
        };
      }
      if (call.method == 'getPresetAdjustmentsForJob') return adjustments;
      if (call.method == 'takePendingSharedFile') return {'hasFile': false};
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> finish(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  testWidgets('live job: the document and the printer read in their own direction', (t) async {
    tall(t);
    final b = await boot();
    b.selectJob('j1');
    await t.pumpWidget(english(LiveJobScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'M404dn');
    expectOwnDirection(t, 'طابعة المكتب');
    await finish(t, b);
  });

  testWidgets('banner: a host message with a Latin model inside it reads in its own direction', (t) async {
    tall(t);
    await t.pumpWidget(englishScroll(const InlineBanner(
      variant: InlineBannerVariant.warning,
      message: 'طابعة المكتب HP LaserJet لا تستجيب',
    )));
    final w = lineShowing(t, 'لا تستجيب');
    expect(w, isNotNull, reason: 'the banner shows the host message');
    expect(w!.data, contains('\u2068'), reason: 'the Latin model inside the message is isolated');
    expect(w.textDirection, TextDirection.rtl,
        reason: 'the message reads in its own direction, not the interface direction');
  });

  testWidgets('queue tile: an Arabic printer name beside a Latin state reads in its own direction', (t) async {
    tall(t);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getQueueRows') {
        return {
          'rows': [
            {
              'jobId': 'j1',
              'printerId': 'p1',
              'printerName': printer,
              'state': 'PRINTING',
              'priority': 'NORMAL',
              'estimateConfidence': 'confirmed',
              'progressPercent': 20,
            },
          ],
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await t.pumpWidget(english(QueuePanel(bridge: b, lang: 'en')));
    await t.pumpAndSettle();
    final w = lineShowing(t, 'طابعة المكتب');
    expect(w, isNotNull, reason: 'the queue shows the job row');
    expect(w!.data, contains('\u2068'), reason: 'the Latin state token beside the name is isolated');
    expect(w.textDirection, TextDirection.rtl,
        reason: 'the name reads in its own direction, not the interface direction');
    b.dispose();
  });

  testWidgets('job details: the subtitle reads in its own direction', (t) async {
    tall(t);
    final b = await boot();
    b.selectJob('j1');
    await t.pumpWidget(english(JobDetailsScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'M404dn');
    await finish(t, b);
  });

  testWidgets('job history: the card lines read in their own direction', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(english(JobHistoryScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'M404dn');
    expectOwnDirection(t, 'طابعة المكتب');
    await finish(t, b);
  });

  testWidgets('job details: a recorded host value reads in its own direction', (t) async {
    tall(t);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': [job()],
          'settings': const {},
        };
      }
      if (call.method == 'getJobDetails') {
        return {
          'lines': [
            {'label': 'Printer', 'value': printer, 'recorded': true},
          ],
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    await t.pumpWidget(english(JobDetailsScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    // Scoped to the detail row, not the header: the header already isolates the printer name, so a finder
    // that took the first line carrying the name would pass without this row being fixed at all.
    final row = find.byKey(const ValueKey('job-detail-line-0'));
    final value = t
        .widgetList<Text>(find.descendant(of: row, matching: find.byType(Text)))
        .firstWhere((w) => (w.data ?? '').contains('طابعة المكتب'));
    expect(value.data, contains('\u2068'), reason: 'the recorded value isolates the Latin model inside the name');
    expect(value.textDirection, TextDirection.rtl,
        reason: 'the recorded value reads in its own direction, not the interface direction');
    await finish(t, b);
  });

  testWidgets('history tiles: the document and the printer line read in their own direction', (t) async {
    tall(t);
    final entry = HistoryEntry(
      id: 'h1',
      documentName: doc,
      printerName: printer,
      docType: 'pdf',
      result: HistoryResult.confirmed,
      at: DateTime(2026, 12, 5, 10),
    );
    await t.pumpWidget(englishScroll(HistoryGroupTile(
      group: HistoryGroup([entry]),
      localeName: 'en',
      recheck: (_) async => const PrinterNow(exists: true, online: true, supportsDocType: true),
      onReprint: (_) {},
    )));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'M404dn');
    expectOwnDirection(t, 'طابعة المكتب');
  });

  testWidgets('undo hold card: the printer line reads in its own direction', (t) async {
    tall(t);
    await t.pumpWidget(englishScroll(UndoHoldCard(
      load: () async => {
        'ok': true,
        'state': 'HELD',
        'holdId': 'h1',
        'remainingMs': 3000,
        'label': 'Held before sending',
        'printerName': printer,
        'failureCode': null,
        'failureKey': null,
        'undoPossible': true,
      },
      undo: (_) async => {'ok': true},
      onInterrupted: (_) async {},
    )));
    await t.pump();
    await t.pump(const Duration(milliseconds: 100));
    expectOwnDirection(t, 'طابعة المكتب');
    await t.pumpWidget(const SizedBox());
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('share confirm: the address in the printer picker reads left to right', (t) async {
    tall(t);
    final b = await boot();
    pendingSharedFile.value = const SharedFileVm(
      hasFile: true,
      count: 1,
      fileName: 'tolba-sim.pdf',
      mimeType: 'application/pdf',
      sizeBytes: 1024,
      verdict: '',
      label: '',
      note: '',
      opensFirstOnly: false,
    );
    addTearDown(() => pendingSharedFile.value = null);
    await t.pumpWidget(english(ShareConfirmScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    final pick = find.byKey(const Key('share-pick-printer'));
    await t.ensureVisible(pick);
    await t.pumpAndSettle();
    await t.tap(pick);
    await t.pumpAndSettle();
    // A pure Latin value has no direction trouble of its own, so the claim here is the routing: the address line goes
    // through BidiText and declares LTR instead of inheriting the interface's.
    expect(find.byWidgetPredicate((w) => w is BidiText && w.text == '192.168.1.50'), findsOneWidget);
    final w = lineShowing(t, '192.168.1.50');
    expect(w?.textDirection, TextDirection.ltr);
    await finish(t, b);
  });

  testWidgets('manual add: the probe result and the snackbar read in their own direction', (t) async {
    tall(t);
    Object? probeAnswer = {'reachable': false, 'message': hostReason};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': const [], 'settings': const {}};
      }
      if (call.method == 'probeHostAddress') {
        final a = probeAnswer;
        if (a is Exception) throw a;
        return a;
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    final en = AppLocalizationsEn();
    await t.pumpWidget(english(ManualAddPrinterScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    await t.enterText(find.widgetWithText(TextFormField, en.friendlyNameLabel), 'Copy Room');
    await t.enterText(find.widgetWithText(TextFormField, en.hostLabel), '192.168.1.50');
    await t.enterText(find.widgetWithText(TextFormField, en.portLabel), '9100');
    await t.pump();
    final probe = find.widgetWithText(OutlinedButton, en.testConnection);
    await t.ensureVisible(probe);
    await t.pumpAndSettle();
    await t.tap(probe);
    await t.pumpAndSettle();
    // The host's own words in the probe-result card.
    expectOwnDirection(t, 'لا تستجيب');

    // An older host has no probe method. Unlike host verdict text, the snackbar follows the UI locale.
    probeAnswer = MissingPluginException('probeHostAddress');
    await t.tap(probe);
    await t.pumpAndSettle();
    final snack = t.widget<Text>(
        find.descendant(of: find.byType(SnackBar), matching: find.byType(Text)).first);
    expect(snack.data, 'Checking a connection by hand is not available in the installed app build.');
    expect(snack.textDirection, TextDirection.ltr,
        reason: 'the localized snackbar follows the English screen, unlike the Arabic host message');
    await finish(t, b);
  });

  testWidgets('failure reroute: the reason reads in its own direction', (t) async {
    tall(t);
    await t.pumpWidget(englishScroll(FailureRerouteCard(
      localeName: 'en',
      counts: const FailureCounts(confirmed: 1, unconfirmed: 0, notSent: 2),
      reason: hostReason,
      diffs: const [],
      onReroute: (_) {},
    )));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'لا تستجيب');
  });

  testWidgets('job adjustments: the recorded reason reads in its own direction', (t) async {
    tall(t);
    final b = await boot(adjustments: {
      'jobId': 'j1',
      'recorded': true,
      'adjustments': [
        {'field': 'paperSize', 'from': 'A4', 'to': 'A3', 'reason': hostReason},
      ],
    });
    await t.pumpWidget(englishScroll(JobAdjustmentsBlock(bridge: b, jobId: 'j1')));
    await t.pumpAndSettle();
    expectOwnDirection(t, 'لا تستجيب');
    // The field line is pure Latin, so its direction claim is vacuous under an LTR interface; what the test can say
    // is that the line is routed through BidiText, which is what keeps it in order when the interface is Arabic.
    expect(find.byWidgetPredicate((w) => w is BidiText && w.text.contains('paperSize')), findsOneWidget);
    await finish(t, b);
  });
  /// The labels the printer filter's pills paint, keyed to that row. The filter sits above the job cards in the
  /// tree, so [lineShowing] returns whichever line comes first, which is the pill: that is where this failure hid.
  /// Reading the row by key is what keeps the assertion from going green on the card's line instead.
  List<Text> printerPillLines(WidgetTester t, String needle) => t
      .widgetList<Text>(find.descendant(
        of: find.byKey(const Key('history-filter-printer')),
        matching: find.byType(Text),
      ))
      .where((w) => (w.data ?? '').contains(needle))
      .toList();

  testWidgets('job history printer filter: the pill label reads in its own direction', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(english(JobHistoryScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    // The filter pills sit inside the folded filter control now; open it before
    // reading them, the assertions themselves are unchanged.
    await t.tap(find.byKey(const Key('history-filters-toggle')));
    await t.pumpAndSettle();
    final pills = printerPillLines(t, 'طابعة المكتب');
    expect(pills, isNotEmpty, reason: 'the printer filter shows a pill for the printer name');
    for (final w in pills) {
      expect(w.data, contains('\u2068'), reason: 'the pill label isolates the Latin run inside the name');
      expect(w.textDirection, TextDirection.rtl,
          reason: 'the pill label reads in its own direction, not the interface direction');
    }
    await finish(t, b);
  });

  testWidgets('interrupted send: the printer line isolates the name from the label before it', (t) async {
    tall(t);
    await t.pumpWidget(english(Builder(
      builder: (ctx) => TextButton(
        onPressed: () => showInterruptedSendDialog(ctx, canContinue: true, printerName: printer),
        child: const Text('open'),
      ),
    )));
    await t.tap(find.text('open'));
    await t.pumpAndSettle();
    final line = t.widget<Text>(find.byKey(const ValueKey('interrupted-printer-name')));
    expect(line.data, contains('\u2068'), reason: 'the printer name is isolated from the Arabic label before it');
    await t.pumpWidget(const SizedBox());
  });

  testWidgets('print plan section: the plan line isolates the printer name', (t) async {
    tall(t);
    await t.pumpWidget(englishScroll(PrintPlanSection(
      plans: const [
        PrintPlanRecordVm(id: 'p1', printerName: printer, createdAt: 0, totalPages: 10, keptPages: 7),
      ],
      localeName: 'en',
    )));
    final line = t.widget<Text>(find.byKey(const ValueKey('plan-p1')));
    expect(line.data, contains('\u2068'), reason: 'the printer name is isolated from the plan line after it');
  });

}
