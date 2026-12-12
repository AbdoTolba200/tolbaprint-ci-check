import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// Spec 50.72, screens batch 1: live job, print source and print confirm show
/// their digits in the saved style, and follow a change without a restart.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job() => {
        'id': 'j1', 'traceId': 't', 'documentName': 'Doc', 'printerName': 'P',
        'status': 'printing', 'protocol': 'IPP', 'createdAtText': '', 'fileType': 'pdf',
        'pagesPrinted': 3, 'totalPages': 12, 'progress': 0.25, 'explanation': '',
        'failureReason': '', 'canRetry': false, 'canCancel': true,
      };

  Map<String, dynamic> setup() => {
        'fileName': 'report.pdf', 'mimeType': 'application/pdf', 'pageCount': 12,
        'pageRange': 'All', 'selectedPages': const <int>[], 'supportsPageSelection': true,
        'protocolOptions': [{'id': 'AUTO', 'label': 'Auto'}],
        'paperSizes': [{'id': 'A4', 'label': 'A4'}],
        'colorModes': [{'id': 'AUTO', 'label': 'Auto'}],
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
          'protocol': 'AUTO', 'copies': 2, 'orientation': 'PORTRAIT', 'paperSize': 'A4',
          'paperSource': 'AUTO', 'quality': 'NORMAL', 'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX', 'scalingMode': 'Fit', 'mediaType': 'Auto',
        },
        'warnings': const <String>[], 'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP'},
        'capabilityTruth': 'CONFIRMED', 'capabilitySource': 'ipp',
      };

  Future<TolbaBridge> boot() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {'id': 'p1', 'displayName': 'P', 'model': 'M', 'onlineState': 'ONLINE',
               'readinessState': 'READY', 'isDefault': true}
            ],
            'jobs': [job()],
            'settings': const {},
            'preview': {
              'hasSource': true, 'previewKind': 'pdf', 'fileName': 'report.pdf',
              'mimeType': 'application/pdf', 'sizeBytes': 2048, 'pageSelectionSupported': true,
              'totalPages': 12, 'selectedPages': const <int>[], 'pageRange': 'All',
              'canSubmit': true, 'previewAvailable': true,
            },
          };
        case 'getPrintSetupState':
          return setup();
        case 'getNumeralStyle':
          return {'ok': true, 'numeralStyle': null};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    return b;
  }

  Widget host(TolbaBridge b, Widget Function() child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ListenableBuilder(listenable: b, builder: (_, __) => child()),
        ),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(800, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  testWidgets('live job: pages and percent follow the numeral style', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(host(b, () => LiveJobScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    // The pages card says it as a sentence now ("3 من 12"), not two numbers around a slash: the slash reversed on an
    // Arabic screen. Both numeral styles still reach it, which is what this test is for.
    expect(find.text('3 من 12'), findsOneWidget);
    expect(find.text('25%'), findsWidgets);
    b.numerals.value = NumeralStyle.hindi;
    await t.pumpAndSettle();
    expect(find.text('٣ من ١٢'), findsOneWidget);
    expect(find.text('٢٥%'), findsWidgets);
    expect(find.text('3 من 12'), findsNothing);
    b.dispose();
  });

  testWidgets('print source: pages and size follow the numeral style', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(host(b, () => PrintSourceScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(find.textContaining('2.0 KB'), findsOneWidget);
    b.numerals.value = NumeralStyle.hindi;
    await t.pumpAndSettle();
    expect(find.textContaining('٢.٠ KB'), findsOneWidget);
    expect(find.textContaining('2.0 KB'), findsNothing);
    b.dispose();
  });

  testWidgets('print confirm: copies follow the numeral style', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(host(b, () => PrintConfirmScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(find.text('2'), findsWidgets);
    b.numerals.value = NumeralStyle.hindi;
    await t.pumpAndSettle();
    expect(find.text('٢'), findsWidgets);
    b.dispose();
    await t.pump(const Duration(seconds: 3));
  });
}
