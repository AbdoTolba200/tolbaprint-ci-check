import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

/// Question versus command, through the real bridge.
///
/// An Arabic request can be a question ("كم نسخة أطبع؟") rather than an instruction. The host
/// answers it in words, the screen prints that answer, and nothing is applied: a question that
/// silently changed a setting would be the worst kind of wrong, because the user never asked for
/// it. The next request replaces the answer instead of stacking on it.
///
/// This drives the shipped widget through the real TolbaBridge and a mock channel, so the test
/// fails if the field stops reading `answer`, if it applies values that came with an answer, or if
/// a new request leaves the previous answer on screen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  const arabicQuestion = 'كم نسخة أطبع من هذا الملف؟';
  const hostAnswer = 'الطابعة لا تبلغ عن عدد النسخ المدعوم، فاختر العدد من شاشة الإعداد.';

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-10',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
          {'id': 'A3', 'label': 'A3'},
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'duplexModes': [
          {'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': [
          {'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': [
          {'id': 'Auto', 'label': 'Auto'},
        ],
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': {
          'protocol': 'AUTO',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'AUTO',
          'quality': 'NORMAL',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'scalingMode': 'Fit',
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': true,
      };

  /// Answers `interpretRequest` from the queue this test fills, so the second request can differ
  /// from the first without the handler guessing which is which.
  void setHandler({required List<Map<String, dynamic>> answers}) {
    final pending = List<Map<String, dynamic>>.of(answers);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const <Map<String, dynamic>>[],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const <String, dynamic>{},
          'preview': const <String, dynamic>{},
        };
      }
      if (call.method == 'interpretRequest') {
        return pending.isEmpty ? <String, dynamic>{'ok': false} : pending.removeAt(0);
      }
      return null;
    });
  }

  Widget harness(TolbaBridge bridge, void Function(Map<String, String>) onApply) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintRequestField(
            bridge: bridge,
            printerId: 'p1',
            setup: PrintSetupVm.fromMap(setupPayload()),
            supportsCopies: true,
            readCurrent: () => const <String, String>{'paperSize': 'A4', 'copies': '1'},
            onApply: onApply,
          ),
        ),
      ),
    );
  }

  Future<void> ask(WidgetTester tester, String text) async {
    await tester.enterText(find.byKey(const Key('request-field')), text);
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
  }

  testWidgets('an Arabic question is answered in words and changes nothing',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    setHandler(answers: [
      {'ok': true, 'answer': hostAnswer},
    ]);
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge, applied.add));

    await ask(tester, arabicQuestion);

    final answer = find.byKey(const Key('request-answer'));
    expect(answer, findsOneWidget);
    expect(tester.widget<Text>(answer).data, hostAnswer);
    // Nothing was applied: a question is not an instruction.
    expect(applied, isEmpty);
    // And no setting line was drawn as if something had happened.
    expect(find.byKey(const Key('request-result')), findsNothing);

    bridge.dispose();
  });

  testWidgets('the next request replaces the answer instead of stacking on it',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    setHandler(answers: [
      {'ok': true, 'answer': hostAnswer},
      {
        'ok': true,
        'values': {'copies': '3'},
      },
    ]);
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge, applied.add));

    await ask(tester, arabicQuestion);
    expect(find.byKey(const Key('request-answer')), findsOneWidget);

    await ask(tester, 'اطبع ثلاث نسخ');

    // The old answer is gone the moment a new request is sent, and the new one applied.
    expect(find.byKey(const Key('request-answer')), findsNothing);
    expect(applied, [
      {'copies': '3'}
    ]);

    bridge.dispose();
  });
}
