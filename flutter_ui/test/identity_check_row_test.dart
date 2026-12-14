import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/diagnostic_row.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_chip.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart' show isolateBidiRuns;

/// Row 51.45: the identity-check sentence reaches the screen, in the reader's language, unaltered.
///
/// The chain that produces it was complete and tested in Kotlin and nothing drew it. What this covers:
/// the bridge puts one row in the diagnostics list between the user's message and the suggested steps,
/// the row shows the language on screen, and no row exists when the host sent no sentence. What it does
/// not cover: the seven sentences themselves, which are the engine's and are tested there.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

const String _en = 'The printer\'s certificate does not match the one it presented before, so nothing was sent.';
const String _ar = 'شهادة الطابعة لا تطابق الشهادة التي قدّمتها من قبل، لذلك لم يُرسل شيء.';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Future<void> pumpRow(WidgetTester tester, String locale, DiagnosticVm row) async {
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: ListView(children: [DiagnosticRow(item: row)])),
    ));
    await tester.pump();
  }

  DiagnosticVm identityRow({String en = _en, String ar = _ar}) => DiagnosticVm(
        title: 'Identity check',
        titleKey: 'diagnostics.rowIdentityCheck',
        summary: en.isNotEmpty ? en : ar,
        summaryAr: ar,
        technicalValue: '',
        status: '',
      );

  Future<TolbaBridge> bridgeWith(Map<String, dynamic> diagnostics) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': <dynamic>[
              <String, dynamic>{
                'id': 'p1', 'displayName': 'Office HP', 'vendor': 'HP', 'model': 'M404',
                'onlineState': 'ONLINE', 'readinessState': 'READY',
                'connectionKind': 'network', 'ipAddress': '10.0.0.5',
              },
            ],
            'jobs': <dynamic>[],
            'settings': const <String, dynamic>{},
          };
        case 'getPrinterCapabilities':
          return <String, dynamic>{};
        case 'getPrinterDiagnostics':
          return diagnostics;
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  test('the row sits between the user message and the suggested steps, and keeps both sentences', () async {
    final bridge = await bridgeWith(<String, dynamic>{
      'userMessage': 'Printer appears offline.',
      'userMessageKey': 'diagnostics.offline',
      'likelyCause': '',
      'suggestedSteps': <dynamic>['Check the cable'],
      'domains': <dynamic>[],
      'technical': '',
      'identitySentence': _en,
      'identitySentenceAr': _ar,
    });
    final rows = (await bridge.detailsFor('p1')).diagnostics;
    final titles = rows.map((r) => r.titleKey).toList();
    expect(titles.indexOf('diagnostics.rowIdentityCheck'),
        titles.indexOf('diagnostics.rowUserDiagnostics') + 1);
    expect(titles.indexOf('diagnostics.rowSuggestedSteps'),
        greaterThan(titles.indexOf('diagnostics.rowIdentityCheck')));
    final row = rows.firstWhere((r) => r.titleKey == 'diagnostics.rowIdentityCheck');
    expect(row.summary, _en, reason: 'the engine\'s English sentence, not a Dart rendering of it');
    expect(row.summaryAr, _ar);
    expect(row.status, isEmpty, reason: 'a sentence has no value whose provenance a chip could name');
    bridge.dispose();
  });

  test('no sentence, no row', () async {
    final bridge = await bridgeWith(<String, dynamic>{
      'userMessage': 'Printer appears offline.',
      'userMessageKey': 'diagnostics.offline',
      'likelyCause': '',
      'suggestedSteps': <dynamic>['Check the cable'],
      'domains': <dynamic>[],
      'technical': '',
      'identitySentence': '',
      'identitySentenceAr': '',
    });
    final rows = (await bridge.detailsFor('p1')).diagnostics;
    expect(rows.any((r) => r.titleKey == 'diagnostics.rowIdentityCheck'), isFalse,
        reason: 'an identity row with nothing under it is the shape this row must not have');
    bridge.dispose();
  });

  testWidgets('Arabic screen, Arabic sentence, and no chip', (tester) async {
    await pumpRow(tester, 'ar', identityRow());
    expect(find.text(isolateBidiRuns(_ar)), findsOneWidget);
    expect(find.text(_en), findsNothing, reason: 'one language on screen, not both');
    expect(find.byType(StatusChip), findsNothing,
        reason: 'the chip names a value\'s provenance and this row carries no value');
  });

  testWidgets('English screen, English sentence', (tester) async {
    await pumpRow(tester, 'en', identityRow());
    expect(find.textContaining('does not match the one it presented'), findsOneWidget);
    expect(find.text(isolateBidiRuns(_ar)), findsNothing);
  });

  testWidgets('an Arabic-only sentence still shows on an English screen', (tester) async {
    await pumpRow(tester, 'en', identityRow(en: ''));
    expect(find.text(isolateBidiRuns(_ar)), findsOneWidget,
        reason: 'the printer\'s answer in the other language beats an empty row');
  });
}
