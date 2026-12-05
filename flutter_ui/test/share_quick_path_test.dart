import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/share_confirm_screen.dart';

/// Rows 50.3 and 50.4, Flutter side. The host signal for a shared file and the
/// store of finished prints do not exist yet, so these rows stay partial.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  FinishedPrint fp(String printer, String kind, bool ok, int at, Map<String, String> s) =>
      FinishedPrint(printerId: printer, docKind: kind, succeeded: ok, settings: s, at: at);

  test('row 50.4: only options the printer lists come back', () {
    final last = fp('p1', 'pdf', true, 5, {'colorMode': 'COLOR', 'duplexMode': 'LONG', 'quality': ''});
    final seed = seedFromLastSuccess(last, {
      'colorMode': ['AUTO', 'COLOR'],
      'duplexMode': ['SIMPLEX'],
      'quality': ['NORMAL'],
    });
    expect(seed, {'colorMode': 'COLOR'});
    expect(seedFromLastSuccess(null, {'colorMode': ['AUTO']}), isEmpty);
  });

  test('row 50.3: the share flag starts down', () {
    expect(shareArrived.value, isFalse);
  });

  var submits = 0;
  final calls = <String>[];
  Object? confirmAnswer;
  var sourceAfterConfirm = false;
  var setupCanSubmit = true;
  Object? lastSuccess;
  Map<dynamic, dynamic>? lastArgs;
  Map<String, dynamic> submitAnswer = {'submitted': true, 'requestId': 'req-9', 'job': {'id': 'j-77'}};

  setUp(() {
    submits = 0;
    calls.clear();
    confirmAnswer = null;
    sourceAfterConfirm = false;
    pendingSharedFile.value = null;
    setupCanSubmit = true;
    lastSuccess = null;
    submitAnswer = {'submitted': true, 'requestId': 'req-9', 'job': {'id': 'j-77'}};
  });

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 3,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': [{'id': 'AUTO', 'label': 'Auto'}],
        'paperSizes': [{'id': 'A4', 'label': 'A4'}],
        'colorModes': [{'id': 'AUTO', 'label': 'Auto'}, {'id': 'COLOR', 'label': 'Color'}],
        'duplexModes': [{'id': 'SIMPLEX', 'label': 'Simplex'}],
        'qualities': [{'id': 'NORMAL', 'label': 'Normal'}],
        'inputTrays': [{'id': 'AUTO', 'label': 'Auto'}],
        'orientations': [{'id': 'PORTRAIT', 'label': 'Portrait'}],
        'mediaTypes': [{'id': 'Auto', 'label': 'Auto'}],
        'support': {
          'copies': 'available', 'paperSize': 'available', 'tray': 'available',
          'duplex': 'available', 'color': 'available', 'quality': 'available',
          'scaling': 'available', 'pageRange': 'available',
        },
        'defaults': {
          'protocol': 'AUTO', 'copies': 1, 'orientation': 'PORTRAIT', 'paperSize': 'A4',
          'paperSource': 'AUTO', 'quality': 'NORMAL', 'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX', 'scalingMode': 'Fit', 'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': setupCanSubmit,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Map<String, dynamic> printer(String id, String name, {bool def = false}) => {
        'id': id, 'displayName': name, 'model': 'M', 'onlineState': 'ONLINE',
        'readinessState': 'READY', 'isDefault': def,
      };

  Map<String, dynamic> preview({bool has = true}) => {
        'hasSource': has, 'previewKind': 'pdf', 'fileName': has ? 'report.pdf' : '',
        'mimeType': 'application/pdf', 'sizeBytes': 10, 'pageSelectionSupported': true,
        'totalPages': has ? 3 : 0, 'selectedPages': const <int>[], 'pageRange': 'All',
        'canSubmit': has, 'previewAvailable': has,
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> printers, {bool has = true}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'confirmSharedFile') {
        final a = confirmAnswer;
        if (a is PlatformException) throw a;
        if (a is Map) return a;
        sourceAfterConfirm = true;
        return preview();
      }
      if (call.method == 'getPreviewState') return preview(has: has || sourceAfterConfirm);
      if (call.method == 'takePendingSharedFile') {
        return {'hasFile': false};
      }
      if (call.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': const [], 'settings': const {}, 'preview': preview(has: has)};
      }
      if (call.method == 'getPrintSetupState') return setupPayload();
      if (call.method == 'getLastSuccessfulSettings') {
        lastArgs = call.arguments as Map<dynamic, dynamic>?;
        return lastSuccess;
      }
      if (call.method == 'submitPrintPlan') {
        submits++;
        return submitAnswer;
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Widget host(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  Future<void> pumpShare(WidgetTester t, TolbaBridge b, List<AppSection> went) async {
    await t.pumpWidget(host(ShareConfirmScreen(bridge: b, setSection: went.add)));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    await t.pump();
  }

  FilledButton printBtn(WidgetTester t) => t.widget<FilledButton>(find.byKey(const Key('share-print')));

  testWidgets('row 50.3: file, pages and the DEFAULT printer', (t) async {
    tall(t);
    final b = await boot([printer('p1', 'First One'), printer('p2', 'Default Two', def: true)]);
    await pumpShare(t, b, []);
    expect(find.byKey(const Key('share-file')), findsOneWidget);
    expect(t.widget<BidiText>(find.byKey(const Key('share-file'))).text, 'report.pdf');
    expect(t.widget<BidiText>(find.byKey(const Key('share-pages'))).text, '3 صفحة');
    expect(t.widget<BidiText>(find.byKey(const Key('share-printer'))).text, 'Default Two');
    expect(b.selectedPrinterId, 'p2');
    b.dispose();
  });

  testWidgets('row 50.3: one press on Print submits once, through the confirm screen', (t) async {
    tall(t);
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    expect(printBtn(t).onPressed, isNotNull);
    expect(submits, 0, reason: 'showing the card sends nothing');
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(submits, 1);
    expect(went, [AppSection.liveJob], reason: 'the confirm screen follows the job');
    expect(find.byKey(const Key('confirm-submit')), findsNothing, reason: 'one Print, not two');
    b.dispose();
    await t.pump(const Duration(seconds: 3));
  });

  testWidgets('row 50.3: a printer that cannot do the job leaves Print off and sends nothing', (t) async {
    tall(t);
    setupCanSubmit = false;
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    await pumpShare(t, b, []);
    expect(printBtn(t).onPressed, isNull);
    await t.tap(find.byKey(const Key('share-print')), warnIfMissed: false);
    await t.pump();
    expect(submits, 0);
    b.dispose();
  });

  testWidgets('row 50.3: a refused send shows its reason on the card and does not navigate', (t) async {
    tall(t);
    submitAnswer = {'submitted': false, 'error': 'PRINTER_UNREACHABLE'};
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    await t.pump();
    expect(submits, 1);
    expect(find.byKey(const Key('share-error')), findsOneWidget);
    expect(went, isEmpty);
    b.dispose();
  });

  testWidgets('row 50.3: Edit opens the full path and sends nothing', (t) async {
    tall(t);
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    await t.tap(find.byKey(const Key('share-edit')));
    await t.pump();
    expect(went, [AppSection.preview], reason: 'the file is loaded: the full path continues at preview');
    expect(submits, 0);
    b.dispose();
  });

  testWidgets('row 50.3: no default printer or no file leaves Print off', (t) async {
    tall(t);
    final b = await boot([printer('p1', 'First One')]);
    await pumpShare(t, b, []);
    expect(printBtn(t).onPressed, isNull);
    b.dispose();
    final b2 = await boot([printer('p2', 'Default Two', def: true)], has: false);
    await pumpShare(t, b2, []);
    expect(printBtn(t).onPressed, isNull);
    b2.dispose();
  });

  SharedFileVm shared({int count = 1}) => SharedFileVm(
        hasFile: true, count: count, fileName: 'shared.pdf', mimeType: 'application/pdf',
        sizeBytes: 2048, verdict: 'OK', label: '', note: '', opensFirstOnly: count > 1);

  testWidgets('row 50.3: a shared file is opened by Print, then sent once', (t) async {
    tall(t);
    final b = await boot([printer('p2', 'Default Two', def: true)], has: false);
    pendingSharedFile.value = shared();
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    expect(t.widget<Text>(find.byKey(const Key('share-file'))).data, 'shared.pdf');
    expect(printBtn(t).onPressed, isNotNull, reason: 'file and default printer are known');
    expect(calls.contains('confirmSharedFile'), isFalse, reason: 'showing the card opens nothing');
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    for (var i = 0; i < 12; i++) {
      await t.pump(const Duration(milliseconds: 150));
    }
    expect(calls.where((c) => c == 'confirmSharedFile').length, 1);
    expect(submits, 1);
    b.dispose();
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('row 50.3: a file the host cannot open shows the reason and sends nothing', (t) async {
    tall(t);
    confirmAnswer = PlatformException(code: 'SHARED_FILE_UNREADABLE', message: 'تعذر قراءة الملف');
    final b = await boot([printer('p2', 'Default Two', def: true)], has: false);
    pendingSharedFile.value = shared();
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.byKey(const Key('share-error')), findsOneWidget);
    expect(find.text('تعذر قراءة الملف'), findsOneWidget, reason: 'the host message is shown');
    expect(pendingSharedFile.value, isNotNull, reason: 'kept for a retry');
    expect(submits, 0);
    expect(went, isEmpty);
    // A retry after the host recovers opens it and sends once.
    confirmAnswer = null;
    await t.tap(find.byKey(const Key('share-print')));
    for (var i = 0; i < 12; i++) {
      await t.pump(const Duration(milliseconds: 150));
    }
    expect(submits, 1);
    b.dispose();
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('row 50.3: a shared file for a printer that cannot do it sends nothing and says so on the card', (t) async {
    tall(t);
    setupCanSubmit = false;
    final b = await boot([printer('p2', 'Default Two', def: true)], has: false);
    pendingSharedFile.value = shared();
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    for (var i = 0; i < 40; i++) {
      await t.pump(const Duration(milliseconds: 150));
    }
    expect(submits, 0);
    expect(find.byKey(const Key('share-error')), findsOneWidget);
    expect(went, isEmpty);
    b.dispose();
  });

  testWidgets('row 50.3: a reply without a source is a failure, not a success', (t) async {
    tall(t);
    confirmAnswer = preview(has: false);
    final b = await boot([printer('p2', 'Default Two', def: true)], has: false);
    pendingSharedFile.value = shared();
    await pumpShare(t, b, []);
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.byKey(const Key('share-error')), findsOneWidget);
    expect(submits, 0);
    b.dispose();
  });

  testWidgets('row 50.3: several files say only the first opens; dismiss drops the file', (t) async {
    tall(t);
    final b = await boot([printer('p2', 'Default Two', def: true)], has: false);
    pendingSharedFile.value = shared(count: 3);
    final went = <AppSection>[];
    await pumpShare(t, b, went);
    expect(find.byKey(const Key('share-first-only')), findsOneWidget);
    await t.tap(find.byKey(const Key('share-dismiss')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 200));
    expect(calls.contains('dismissSharedFile'), isTrue);
    expect(calls.contains('confirmSharedFile'), isFalse);
    expect(pendingSharedFile.value, isNull);
    expect(went, [AppSection.dashboard]);
    expect(submits, 0);
    b.dispose();
  });

  test('row 50.3: the card is switched on before getBootstrap, and no file means null', () async {
    final b = await boot([printer('p1', 'P')]);
    final enable = calls.indexOf('setQuickPrintCardAvailable');
    final boots = calls.indexOf('getBootstrap');
    expect(enable, greaterThanOrEqualTo(0));
    expect(enable, lessThan(boots));
    expect(await b.takePendingSharedFile(), isNull);
    b.dispose();
  });

  testWidgets('row 50.4: setup starts from the last successful print, never an unsupported value', (t) async {
    tall(t);
    final b = await boot([printer('p1', 'P', def: true)]);
    b.selectPrinter('p1');
    await t.pumpWidget(host(PrintSetupScreen(
      bridge: b,
      setSection: (_) {},
      finishedPrints: () => [
        fp('p1', 'pdf', true, 1, {'colorMode': 'COLOR', 'duplexMode': 'LONG_EDGE'}),
        fp('p1', 'pdf', false, 9, {'colorMode': 'AUTO'}), // newer but failed: skipped
        fp('p2', 'pdf', true, 8, {'colorMode': 'AUTO'}), // other printer: skipped
      ],
    )));
    await t.pumpAndSettle();
    expect(b.printDraft['colorMode'], 'COLOR');
    expect(b.printDraft['duplexMode'], 'SIMPLEX', reason: 'LONG_EDGE is not offered by this printer');
    b.dispose();
  });

  testWidgets('row 50.4: without a store the host defaults stay', (t) async {
    tall(t);
    final b = await boot([printer('p1', 'P', def: true)]);
    b.selectPrinter('p1');
    await t.pumpWidget(host(PrintSetupScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(b.printDraft['colorMode'], 'AUTO');
    b.dispose();
  });

  Map<String, dynamic> hostPrint(Map<String, Object?> sent, {String printer = 'p1', String type = 'pdf'}) => {
        'jobId': 'j-1',
        'documentName': 'a.pdf',
        'printerId': printer,
        'printerName': 'P',
        'fileType': type,
        'completedAt': 1700000000000,
        'confirmedPages': 3,
        'settingsSent': {
          'copies': 1, 'pageRange': null, 'paperSize': null, 'colorMode': null, 'duplex': null,
          'orientation': null, 'quality': null, 'margins': null, 'paperSource': null,
          'mediaType': null, 'presetName': null, ...sent,
        },
      };

  test('row 50.4: host entry maps to a finished print, nulls and odd types left out', () {
    final p = FinishedPrint.fromHostMap(hostPrint({'colorMode': 'COLOR', 'duplex': 'LONG_EDGE', 'copies': 2}))!;
    expect(p.printerId, 'p1');
    expect(p.docKind, 'pdf');
    expect(p.succeeded, isTrue);
    expect(p.settings, {'colorMode': 'COLOR', 'duplexMode': 'LONG_EDGE'});
    expect(FinishedPrint.fromHostMap(null), isNull);
    expect(FinishedPrint.fromHostMap({'printerId': '', 'fileType': 'pdf'}), isNull);
    expect(FinishedPrint.fromHostMap({'printerId': 'p1', 'fileType': ' '}), isNull);
  });

  testWidgets('row 50.4: the host last-successful print seeds the setup, unsupported values dropped', (t) async {
    tall(t);
    lastSuccess = {'ok': true, 'found': true, 'print': hostPrint({'colorMode': 'COLOR', 'duplex': 'LONG_EDGE'})};
    final b = await boot([printer('p1', 'P', def: true)]);
    b.selectPrinter('p1');
    await t.pumpWidget(host(PrintSetupScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(lastArgs, {'printerId': 'p1', 'fileType': 'pdf'});
    expect(b.printDraft['colorMode'], 'COLOR');
    expect(b.printDraft['duplexMode'], 'SIMPLEX', reason: 'LONG_EDGE is not offered by this printer');
    b.dispose();
  });

  testWidgets('row 50.4: found:false, ok:false or no answer keeps the host defaults', (t) async {
    for (final answer in <Object?>[
      {'ok': true, 'found': false, 'print': null},
      {'ok': false, 'code': 'X'},
      null,
    ]) {
      tall(t);
      lastSuccess = answer;
      final b = await boot([printer('p1', 'P', def: true)]);
      b.selectPrinter('p1');
      await t.pumpWidget(host(PrintSetupScreen(bridge: b, setSection: (_) {})));
      await t.pumpAndSettle();
      expect(b.printDraft['colorMode'], 'AUTO');
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('row 50.4: the share card starts from the last confirmed print, unsupported dropped', (t) async {
    tall(t);
    lastSuccess = {'ok': true, 'found': true, 'print': hostPrint({'colorMode': 'COLOR', 'duplex': 'LONG_EDGE'}, printer: 'p2')};
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    await pumpShare(t, b, []);
    await t.pump(const Duration(milliseconds: 300));
    expect(lastArgs, {'printerId': 'p2', 'fileType': 'pdf'});
    expect(b.printDraft['colorMode'], 'COLOR');
    expect(b.printDraft['duplexMode'], 'SIMPLEX');
    expect(submits, 0, reason: 'seeding sends nothing');
    b.dispose();
    await t.pump(const Duration(seconds: 3));
  });

  testWidgets('row 50.4: the share card keeps the host defaults when nothing is recorded', (t) async {
    tall(t);
    final b = await boot([printer('p2', 'Default Two', def: true)]);
    await pumpShare(t, b, []);
    await t.pump(const Duration(milliseconds: 300));
    expect(b.printDraft['colorMode'], 'AUTO');
    b.dispose();
    await t.pump(const Duration(seconds: 3));
  });
}
