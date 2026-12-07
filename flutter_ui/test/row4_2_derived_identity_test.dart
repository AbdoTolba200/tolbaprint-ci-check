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
    // 13 keys, one proven. The nine unproven device fields say the device did not report them;
    // the three reach fields say the app has no address, channel or name, which is a different
    // fact and gets a different line.
    expect(find.text('not reported by this device'), findsNWidgets(9));
    expect(find.text('not known for this device'), findsNWidgets(3));
  });

  test('Row4_2TheCardShowsThirteenFields', () {
    expect(DerivedIdentityVm.keys, hasLength(13));
    expect(
      DerivedIdentityVm.keys,
      containsAll(<String>[
        'manufacturer',
        'model',
        'serial',
        'description',
        'macAddress',
        'hostName',
        'connectionType',
        'ipAddress',
      ]),
    );
    // Every key has a label in both languages, or the card renders a null.
    for (final k in DerivedIdentityVm.keys) {
      expect(diText('en', k), isNotEmpty);
      expect(diText('ar', k), isNotEmpty);
    }
    // The card draws two sections: what the device proved, and how the app reached it. The
    // address, the channel and the name belong to the second one - the first one's heading is a
    // claim about the device, and none of those three is something the device proved.
    expect(DerivedIdentityVm.deviceKeys, hasLength(10));
    expect(DerivedIdentityVm.reachKeys, <String>['hostName', 'connectionType', 'ipAddress']);
    expect(
      [...DerivedIdentityVm.deviceKeys, ...DerivedIdentityVm.reachKeys],
      DerivedIdentityVm.keys,
    );
    expect(diText('en', 'reachTitle'), 'How this app reached it');
  });

  test('Row4_2ModelAndSerialAreNeverGuessed', () {
    // A model with no source is the app's guess wearing the printer's name: not evidence.
    final v = DerivedIdentityVm.fromMap({
      'model': {'value': 'HP LaserJet Pro M404dn'},
      'serial': {'value': 'CNB1234567'},
      'manufacturer': {'value': 'HP', 'source': 'the device id the printer reported: "MFG:HP"'},
    });
    expect(v.fields['model'], isNull);
    expect(v.fields['serial'], isNull);
    expect(v.fields['manufacturer']!.value, 'HP');
    expect(v.fields['manufacturer']!.source, contains('MFG:HP'));
  });

  testWidgets('Row4_2AProvenModelShowsItsOwnEvidence', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => {
          'isEmpty': false,
          'model': {'value': 'LaserJet Pro M404dn', 'source': 'the device id the printer reported: "MDL:LaserJet Pro M404dn"'},
          'ipAddress': {'value': '192.168.1.9', 'source': 'the address this app reached this device on'},
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: DerivedIdentityCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en')))));
    await t.pumpAndSettle();
    expect(find.textContaining('LaserJet Pro M404dn'), findsOneWidget);
    expect(find.textContaining('MDL:LaserJet Pro M404dn'), findsOneWidget);
    expect(find.textContaining('192.168.1.9'), findsOneWidget);
    // The address sits under its own heading, not under the claim about the device.
    expect(find.text('What the device proved about itself'), findsOneWidget);
    expect(find.text('How this app reached it'), findsOneWidget);
    // 13 keys, two proven: model under the device heading, IP under the reach heading.
    expect(find.text('not reported by this device'), findsNWidgets(9));
    expect(find.text('not known for this device'), findsNWidgets(2));
  });

  testWidgets('Row4_2NoHostAnswerShowsNothing', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: DerivedIdentityCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('What the device proved about itself'), findsNothing);
  });
}
