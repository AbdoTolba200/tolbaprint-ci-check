import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/credentials_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_progress_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_credentials_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/secure_print_strings.dart';

/// Engine defect follow-ups: unknown job progress, `supply` components, the
/// trust-the-certificate-first error, and the plain ipp:// login warning.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  group('job progress parsing', () {
    test('progressReported false is unknown, whatever the number says', () {
      expect(JobVm.fromMap({'progress': 0.0, 'progressReported': false}).progress, isNull);
      expect(JobVm.fromMap({'progress': 1.0, 'progressReported': false}).progress, isNull);
      expect(JobVm.fromMap({'progress': 0.4, 'progressReported': 'false'}).progress, isNull);
    });
    test('missing or non-numeric progress is unknown, not 0', () {
      expect(JobVm.fromMap(const {}).progress, isNull);
      expect(JobVm.fromMap({'progress': 'x'}).progress, isNull);
      expect(JobVm.fromMap({'progress': null}).progress, isNull);
    });
    test('a reported figure is kept and clamped; a real 0 stays 0', () {
      expect(JobVm.fromMap({'progress': 0.5, 'progressReported': true}).progress, 0.5);
      expect(JobVm.fromMap({'progress': 0}).progress, 0.0);
      expect(JobVm.fromMap({'progress': 3}).progress, 1.0);
    });
    test('percent scale for the web map', () {
      expect(jobProgressFromMap({'progressPercent': 50}, key: 'progressPercent', scale: 100), 0.5);
      expect(jobProgressFromMap({'progressPercent': 50, 'progressReported': false}, key: 'progressPercent', scale: 100), isNull);
    });
    test('unknown text exists in ar and en', () {
      expect(jobProgressText('ar', 'unknown'), isNotEmpty);
      expect(jobProgressText('en', 'unknown'), 'Progress unknown');
    });
  });

  testWidgets('live job with unknown progress says so and never shows 0% or 100%', (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final handle = tester.ensureSemantics();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office', 'model': 'L', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': [
            {
              'id': 'j1',
              'traceId': 't',
              'documentName': 'Doc',
              'printerName': 'Office',
              'status': 'printing',
              'protocol': 'IPP',
              'createdAtText': '',
              'fileType': 'pdf',
              'pagesPrinted': 0,
              'totalPages': 5,
              'progress': 0.0,
              'progressReported': false,
              'explanation': '',
              'failureReason': '',
              'canCancel': true,
            }
          ],
          'settings': const {},
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectJob('j1');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump(const Duration(milliseconds: 600));
    expect(find.text('Progress unknown'), findsWidgets);
    expect(find.text('0%'), findsNothing);
    expect(find.text('100%'), findsNothing);
    handle.dispose();
    bridge.dispose();
  });

  group('supply component', () {
    test('a supply is recognised and is not an ink channel', () {
      final c = PviComponentVm.fromMap({'id': 'd1', 'type': 'supply', 'name': 'Drum unit'});
      expect(c.isSupply, isTrue);
      expect(c.isConsumableChannel, isFalse);
      expect(c.isTray, isFalse);
      expect(PviComponentVm.fromMap({'id': 't', 'type': 'toner'}).isSupply, isFalse);
    });
    testWidgets('supply has its own label and icon in both languages', (tester) async {
      for (final lang in ['ar', 'en']) {
        late String label;
        await tester.pumpWidget(MaterialApp(
          locale: Locale(lang),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Builder(builder: (ctx) {
            label = pviTypeLabel(ctx, 'supply');
            return const SizedBox();
          }),
        ));
        expect(label, lang == 'en' ? 'Supply part' : 'قطعة استهلاكية');
      }
      expect(pviTypeIcon('supply'), isNot(pviTypeIcon('nonsense')));
    });
  });

  group('secure print refusals', () {
    test('the trust-first set is the one real engine code', () {
      expect(kTrustCertFirstCodes, {'TLS_PIN_REQUIRED_FOR_SECURE_PRINT'});
    });
    test('each refusal has its own ar/en message that says nothing was sent', () {
      final seen = <String>{};
      for (final code in kSecurePrintRefusalCodes) {
        for (final lang in ['ar', 'en']) {
          final t = securePrintErrorText(lang, code);
          expect(t, isNot(securePrintText(lang, 'errGeneric')), reason: code);
          expect(t, isNot(contains(code)));
          expect(t, contains(lang == 'en' ? 'Nothing was sent' : 'لم تُرسَل'), reason: code);
        }
        seen.add(securePrintErrorText('en', code));
      }
      // Seven codes, seven distinct English lines.
      expect(seen.length, kSecurePrintRefusalCodes.length);
    });
    test('unknown guard codes get the generic line, never the raw code', () {
      expect(securePrintErrorText('en', 'SOME_GUARD_CODE'), securePrintText('en', 'errGeneric'));
      expect(kSecurePrintRefusalCodes.contains('SOME_GUARD_CODE'), isFalse);
    });
  });

  group('plain ipp:// credentials warning', () {
    test('only plain ipp warns', () {
      expect(credentialsSentInCleartext('IPP'), isTrue);
      expect(credentialsSentInCleartext('ipp'), isTrue);
      expect(credentialsSentInCleartext('ipp://'), isTrue);
      expect(credentialsSentInCleartext('IPPS'), isFalse);
      expect(credentialsSentInCleartext('auto'), isFalse);
      expect(credentialsSentInCleartext('RAW'), isFalse);
      expect(credentialsSentInCleartext(''), isFalse);
    });
    test('ar/en parity and the warning names the risk', () {
      for (final k in credentialsStringKeys) {
        expect(credentialsText('ar', k), isNotEmpty);
        expect(credentialsText('en', k), isNotEmpty);
        expect(credentialsText('ar', k), isNot(credentialsText('en', k)));
      }
      expect(credentialsText('en', 'plainIppWarn'), contains('withheld'));
      expect(credentialsText('en', 'plainIppWarn'), contains('self-signed TLS'));
      expect(credentialsText('en', 'plainIppWarn'), contains('pinned'));
      expect(credentialsText('en', 'plainIppWarn'), isNot(contains('password is sent')));
      expect(credentialsText('en', 'plainIppWarn'), contains('ipp://'));
      expect(credentialsText('ar', 'plainIppWarn'), contains('ipp://'));
    });
    Future<void> pump(WidgetTester tester, String protocol, String lang) async {
      tester.view.physicalSize = const Size(800, 2800);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: SingleChildScrollView(
            child: PrinterCredentialsCard(
              bridge: TolbaBridge(),
              printer: PrinterSummaryVm.fromMap({'id': 'p1', 'primaryProtocol': protocol}),
            ),
          ),
        ),
      ));
    }

    testWidgets('card shows the warning on ipp, in both languages', (tester) async {
      await pump(tester, 'IPP', 'en');
      expect(find.byKey(const ValueKey('credentials-plain-ipp-warning')), findsOneWidget);
      expect(find.text(isolateBidiRuns(credentialsText('en', 'plainIppWarn'))), findsOneWidget);
      await pump(tester, 'IPP', 'ar');
      expect(find.text(isolateBidiRuns(credentialsText('ar', 'plainIppWarn'))), findsOneWidget);
    });
    testWidgets('card has no warning on ipps or auto', (tester) async {
      await pump(tester, 'IPPS', 'en');
      expect(find.byKey(const ValueKey('credentials-plain-ipp-warning')), findsNothing);
      expect(find.byKey(const ValueKey('credentials-transport-policy')), findsOneWidget);
      expect(find.text(credentialsText('en', 'plainIppWarn')), findsOneWidget);
      await pump(tester, 'auto', 'en');
      expect(find.byKey(const ValueKey('credentials-plain-ipp-warning')), findsNothing);
    });
  });
}
