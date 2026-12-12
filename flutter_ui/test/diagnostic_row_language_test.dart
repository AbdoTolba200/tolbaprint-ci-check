import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart' show isolateBidiRuns;
import 'package:tolbaprint_flutter_ui/src/widgets/diagnostic_row.dart';

/// The diagnostics rows are worded where they are drawn, in the reader's language.
///
/// The rows under the diagnostics tab carried English titles built inside the bridge - "Protocol", "Visual match",
/// "Suggested steps", "User diagnostics" - and the printer's cause fell back to the word "Unknown". On an Arabic
/// screen that is machinery on a person's screen: a title in the wrong language, and a word where a fact belongs.
///
/// What this covers: a row drawn in Arabic and in English from the same view model, and the bridge handing over the
/// keys for the row it builds from a diagnostics payload.
/// What it does not cover: the whole diagnostics tab mounted - the row is the widget it draws - and the capabilities
/// rows, which are a different list with their own literals and are not changed here.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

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

  DiagnosticVm userDiagnosticsRow({String cause = ''}) => DiagnosticVm(
        title: 'User diagnostics',
        titleKey: 'diagnostics.rowUserDiagnostics',
        summary: 'Printer appears offline. Check power, network cable/Wi-Fi, and endpoint availability.',
        summaryKey: 'diagnostics.offline',
        technicalValue: cause,
        technicalValueKey: cause.isEmpty ? 'diagnostics.causeUnknown' : '',
        status: 'info',
      );

  testWidgets('the Arabic row words its title, its message and the missing cause', (tester) async {
    await pumpRow(tester, 'ar', userDiagnosticsRow());

    expect(find.text(isolateBidiRuns('تشخيص المستخدم')), findsOneWidget,
        reason: 'the row title must be Arabic on an Arabic screen');
    expect(find.textContaining('الطابعة تبدو غير متصلة'), findsOneWidget);
    expect(find.textContaining('لم تُبلّغ الطابعة عن سبب'), findsOneWidget,
        reason: 'a cause nobody reported is the app\'s sentence, not the word Unknown');

    expect(find.text('User diagnostics'), findsNothing);
    expect(find.text('Unknown'), findsNothing,
        reason: 'the token that says nothing must not stand where the cause goes');
  });

  testWidgets('the English row says the same things in English', (tester) async {
    await pumpRow(tester, 'en', userDiagnosticsRow());

    expect(find.text('User diagnostics'), findsOneWidget);
    expect(find.textContaining('Printer appears offline'), findsOneWidget);
    expect(find.textContaining('did not report a cause'), findsOneWidget);
    expect(find.text('Unknown'), findsNothing);
  });

  testWidgets('a cause the printer did give is shown as it was given, in both languages', (tester) async {
    for (final locale in ['ar', 'en']) {
      await pumpRow(tester, locale, userDiagnosticsRow(cause: 'Paper jam in Tray 1'));
      expect(find.text('Paper jam in Tray 1'), findsOneWidget,
          reason: 'the printer\'s own words are evidence and pass through unchanged ($locale)');
      expect(find.textContaining('did not report a cause'), findsNothing);
    }
  });

  test('the bridge hands the row its keys, and asks for the missing-cause sentence when the host sent none', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': <dynamic>[
              <String, dynamic>{
                'id': 'p1',
                'displayName': 'Office HP',
                'vendor': 'HP',
                'model': 'M404',
                'onlineState': 'OFFLINE',
                'readinessState': 'UNKNOWN',
                'connectionKind': 'network',
                'ipAddress': '10.0.0.5',
              },
            ],
            'jobs': <dynamic>[],
            'settings': const <String, dynamic>{},
          };
        case 'getPrinterCapabilities':
          return <String, dynamic>{};
        case 'getPrinterDiagnostics':
          return <String, dynamic>{
            'userMessage': 'Printer appears offline.',
            'userMessageKey': 'diagnostics.offline',
            'likelyCause': '',
            'suggestedSteps': <dynamic>['Check the cable'],
            'domains': <dynamic>[],
            'technical': '',
          };
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    final details = await bridge.detailsFor('p1');

    final rows = details.diagnostics;
    final userRow = rows.firstWhere((r) => r.titleKey == 'diagnostics.rowUserDiagnostics');
    expect(userRow.summaryKey, 'diagnostics.offline');
    expect(userRow.technicalValueKey, 'diagnostics.causeUnknown',
        reason: 'no cause from the printer means the app words the absence');
    expect(rows.any((r) => r.titleKey == 'diagnostics.rowSuggestedSteps'), isTrue);
    expect(rows.any((r) => r.titleKey == 'diagnostics.rowProtocol'), isTrue);
    bridge.dispose();
  });
}
