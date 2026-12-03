import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/derived_identity_card.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('Row4_2ValueWithoutSourceIsNotEvidence', () {
    final v = DerivedIdentityVm.fromMap({
      'technology': {'value': 'LASER', 'source': 'model name'},
      'firmware': {'value': '1.2'},
    });
    expect(v.fields['technology']!.source, 'model name');
    expect(v.fields['firmware'], isNull);
    expect(v.isEmpty, isFalse);
  });

  testWidgets('Row4_2UnprovenFieldsSayNotReportedAndProvenShowTheirSource', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => {
          'isEmpty': false,
          'technology': {'value': 'LASER', 'source': 'model name'},
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: DerivedIdentityCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en')))));
    await t.pumpAndSettle();
    expect(find.textContaining('LASER'), findsOneWidget);
    expect(find.textContaining('model name'), findsOneWidget);
    expect(find.text('not reported by this device'), findsNWidgets(4));
  });

  testWidgets('Row4_2NoHostAnswerShowsNothing', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: DerivedIdentityCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('What the device proved about itself'), findsNothing);
  });
}
