import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/correction_contribution.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/correction_contribution_sheet.dart';

/// Spec 51.25: «يمكن مشاركة التصحيح مع قاعدة بيانات الموديلات بعد مراجعة، مع إخفاء أي بيانات تخص شبكة المستخدم» - the
/// correction can be shared after a review, and no data about the user's network goes with it.
///
/// The test that matters is the leak test: the payload and the handed-off text must not contain the network facts, and
/// the review must name them as withheld. Add 'ip' to the allowlist and that test fails by name.
void main() {
  final Map<String, Object?> facts = <String, Object?>{
    'printerId': 'prn-1',
    'modelName': 'HP LaserJet M15',
    'kindLabel': 'طابعة مؤكدة',
    'bandLabel': 'CONFIRMED_PRINTER',
    'confidence': 92,
    'correctedAtMs': 1765000000000,
    // Everything below is the user's network or the user's device identity.
    'ip': '192.168.1.20',
    'mac': 'AA:BB:CC:DD:EE:FF',
    'hostName': 'desktop-of-abdo',
    'ssid': 'HomeNet',
    'serial': 'VNB3Q12345',
    'location': '30.0444,31.2357',
  };

  test('only the allowlisted fields leave', () {
    final CorrectionContribution c = buildCorrectionContribution(facts);
    expect(c.payload.keys.toSet(), kContributionKeptFields);
  });

  test('no network fact appears in the payload or in the text that would be handed off', () {
    final CorrectionContribution c = buildCorrectionContribution(facts);
    final String text = c.json;
    for (final String secret in <String>[
      '192.168.1.20',
      'AA:BB:CC:DD:EE:FF',
      'desktop-of-abdo',
      'HomeNet',
      'VNB3Q12345',
      '30.0444',
    ]) {
      expect(c.payload.values.map((v) => '$v').join(' '), isNot(contains(secret)));
      expect(text, isNot(contains(secret)));
    }
  });

  test('every withheld field is named, so the review can show what stayed', () {
    final CorrectionContribution c = buildCorrectionContribution(facts);
    for (final String field in <String>['ip', 'mac', 'hostName', 'ssid', 'serial', 'location', 'printerId']) {
      expect(c.withheldFields, contains(field));
    }
  });

  test('a field the app does not hold does not leave as an empty value', () {
    final CorrectionContribution c = buildCorrectionContribution(<String, Object?>{
      'modelName': '',
      'kindLabel': 'جهاز غير معروف',
    });
    expect(c.payload.containsKey('modelName'), isFalse);
    expect(c.payload['kindLabel'], 'جهاز غير معروف');
  });

  testWidgets('the review shows the payload and names what was withheld, and hands off only the payload',
      (tester) async {
    final CorrectionContribution c = buildCorrectionContribution(facts);
    String? handedOff;
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (BuildContext context) => ElevatedButton(
            onPressed: () => showCorrectionContributionSheet(
              context,
              contribution: c,
              lang: 'en',
              onHandOff: (String json) async => handedOff = json,
            ),
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));

    expect(find.textContaining('Withheld, never sent'), findsOneWidget);
    expect(find.textContaining('nothing is uploaded'), findsOneWidget);
    expect(find.text('ip'), findsOneWidget);

    await tester.tap(find.byKey(const Key('contribution-copy')));
    await tester.pump();
    expect(handedOff, isNotNull);
    expect(handedOff, isNot(contains('192.168.1.20')));
    expect(handedOff, contains('HP LaserJet M15'));
  });
}
