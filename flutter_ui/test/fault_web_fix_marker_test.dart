import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/fault_next_fix_vm.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_explanation_line.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_fix_animation.dart';

/// What the panel draws after he says the first fix did not work.
///
/// UNVERIFIED label removed: this file has been run - Flutter 3.47.7, Dart 3.13.5.
///
/// The rule it exists for: a fix read off a vendor page is never shown as if the maker's table had said
/// it. It carries its own marker, it carries the reason the marker is there, and the fix he already tried
/// stays on screen above it. A maker-table fix, offered the same way, carries neither marker - which is
/// what makes the marker mean something rather than being decoration on every answer.
const String _marker = "From the printer maker's error-code table";
const String _step0 = 'Pull the paper tray out completely and remove all jammed paper.';

const FaultExplanationVm _withTable = FaultExplanationVm(
  ok: true,
  faultKey: 'PAPER_JAMMED',
  actionKeys: <String>['CLEAR_JAM'],
  dbRecordRef: 'brother|brother-mfc-l2710dw|display_message|Jam Tray',
  dbMeaningEn: 'The paper is jammed in the indicated paper tray.',
  dbMeaningAr: 'الورق محشور في الدرج المحدد.',
  dbStepsEn: _step0,
  dbStepsAr: 'اسحب درج الورق بالكامل وأزل الورق المحشور.',
  dbAppAction: 'guide_fix',
);

/// The answer the host gives for "that did not work". [source] is what decides the marker.
FaultNextFixVm _next(String source) => FaultNextFixVm(
      status: 'found',
      fixKey: 'web|brother-mfc-l2710dw|tray-jam',
      source: source,
      meaningEn: 'Open the front cover and pull the sheet out slowly.',
      stepsEn: 'Open the front cover.\nPull the sheet out slowly, both hands.',
    );

void _answerChannel() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(
    const MethodChannel('com.mtolba.printerhubpro/flutter_bridge'),
    (MethodCall call) async {
      switch (call.method) {
        case 'listPrinters':
          return <dynamic>[];
        case 'savedSuggestions':
        case 'listSavedSuggestions':
          return <String, dynamic>{'items': <dynamic>[], 'totalBytes': 0};
        default:
          return null;
      }
    },
  );
}

class _FakeBridge extends TolbaBridge {
  _FakeBridge(this.reply, this.next);

  final FaultExplanationVm reply;
  final FaultNextFixVm next;

  /// What the block sent with the call, so the test can check it recorded what was tried.
  List<String>? triedSent;

  @override
  Future<FaultExplanationVm> explainFault(String printerId) async => reply;

  @override
  Future<FaultNextFixVm> faultNextFix({
    String? jobId,
    String printerId = '',
    List<String> tried = const <String>[],
  }) async {
    triedSent = List<String>.of(tried);
    return next;
  }
}

Future<_FakeBridge> _pumpAndPress(WidgetTester tester, String source) async {
  final bridge = _FakeBridge(_withTable, _next(source));
  await tester.pumpWidget(
    MaterialApp(
      locale: const Locale('en'),
      supportedLocales: const <Locale>[Locale('en'), Locale('ar')],
      home: Scaffold(
        // Scrollable, as the real screen is: the card grows when the next fix and its steps are added,
        // and a fixed-height body would overflow on the test surface rather than test anything.
        body: SingleChildScrollView(
          child: FaultExplanationLine(
            key: ObjectKey(bridge),
            bridge: bridge,
            printerId: 'p1',
          ),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  await tester.tap(find.byKey(const Key('fault-not-fixed')));
  await tester.pumpAndSettle();
  return bridge;
}

void main() {
  setUp(_answerChannel);

  testWidgets('a web fix is marked unconfirmed, and says why', (WidgetTester tester) async {
    final bridge = await _pumpAndPress(tester, 'web');

    expect(find.byKey(const Key('fault-web-unconfirmed')), findsOneWidget);
    expect(
      tester.widget<Text>(find.byKey(const Key('fault-web-unconfirmed'))).data,
      'Found online - unconfirmed',
    );
    expect(find.byKey(const Key('fault-web-unconfirmed-why')), findsOneWidget);

    // Its own words and steps are drawn under the marker, not under the maker's marker.
    expect(find.byKey(const Key('fault-web-step-0')), findsOneWidget);
    expect(find.byKey(const Key('fault-web-step-1')), findsOneWidget);

    // What was tried travels with the call: the first fix's key, so the host never re-offers it.
    expect(bridge.triedSent, isNotNull);
    expect(bridge.triedSent!.contains(_withTable.dbRecordRef), isTrue);

    // The fix he already tried is still on screen above the answer, and its animation with it.
    expect(find.byKey(const Key('fault-db-source')), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('fault-db-source'))).data, _marker);
    expect(find.byKey(const Key('fault-db-step-0')), findsOneWidget);
    // The web answer adds no second animation: the only painter in the card is the first fix's.
    expect(find.byType(FaultFixAnimation), findsOneWidget);
  });

  testWidgets('a maker-table fix carries no unconfirmed marker', (WidgetTester tester) async {
    await _pumpAndPress(tester, 'db');

    // This is the contrast that gives the marker meaning: same panel, same press, no marker.
    expect(find.byKey(const Key('fault-web-unconfirmed')), findsNothing);
    expect(find.byKey(const Key('fault-web-unconfirmed-why')), findsNothing);
    expect(find.byKey(const Key('fault-next-local')), findsOneWidget);
  });

  testWidgets('nothing on offer is drawn before he says the fix did not work', (WidgetTester tester) async {
    // No press: the card shows the fix and the offer, and no web answer of any kind.
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        supportedLocales: const <Locale>[Locale('en'), Locale('ar')],
        home: Scaffold(
          body: SingleChildScrollView(
            child: FaultExplanationLine(
              key: const ObjectKey(_withTable),
              bridge: _FakeBridge(_withTable, _next('web')),
              printerId: 'p1',
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('fault-web-unconfirmed')), findsNothing);
    expect(find.byKey(const Key('fault-web-step-0')), findsNothing);
    expect(find.byKey(const Key('fault-not-fixed')), findsOneWidget);
  });
}
