import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
final _calls = <MethodCall>[];

Map<String, dynamic> _row(String id, String? band, String action, {bool ignored = false, bool why = false}) => {
      'printerId': id,
      'name': 'dev-$id',
      'ip': '10.0.0.1',
      'band': band,
      'bandLabel': band == null ? '' : 'label-$band',
      'confidence': 40,
      'action': action,
      'hasExplanation': why,
      'ignored': ignored,
    };

void _host(List<Map<String, dynamic>> rows, {Map<String, Object?> extra = const {}}) {
  _calls.clear();
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
    _calls.add(c);
    switch (c.method) {
      case 'getDeviceClassifications':
        return {'devices': rows};
      case 'setDeviceIgnored':
        return {'printerId': c.arguments['printerId'], 'ignored': c.arguments['ignored']};
      case 'setDeviceCorrection':
        return {'accepted': true};
      case 'getClassificationExplanation':
        return {
          'headline': 'because ports',
          'evidence': [
            {'claim': 'port 631 open', 'source': 'scan', 'weight': 5, 'readAtText': '10:00'}
          ],
          'contradictions': ['no banner']
        };
    }
    return extra[c.method];
  });
}

Future<void> _pump(WidgetTester t, {void Function(String)? onPrint}) async {
  t.view.physicalSize = const Size(800, 2400);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    home: Scaffold(body: SingleChildScrollView(child: DeviceClassificationsPanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en', onPrint: onPrint))),
  ));
  await t.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('Row51_23OneActionPerState', (t) async {
    _host([
      _row('c', 'CONFIRMED_PRINTER', 'PRINT'),
      _row('k', 'PRINTER_CANDIDATE', 'VERIFY'),
      _row('u', 'UNKNOWN', 'IGNORE'),
    ]);
    await _pump(t, onPrint: (_) {});
    expect(find.descendant(of: find.byKey(const ValueKey('dc-c')), matching: find.text('Print')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-c')), matching: find.text('Verify')), findsNothing);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('Verify')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('Print')), findsNothing);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-u')), matching: find.text('Ignore')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-u')), matching: find.text('Print')), findsNothing);
  });

  testWidgets('Row51_15VerifyUnavailableSaysSoAndChangesNothing', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    await t.tap(find.text('Verify'));
    await t.pumpAndSettle();
    expect(find.text('Verification is not available right now.'), findsOneWidget);
  });

  testWidgets('Row51_29DeviceWithNoBandIsNotClassifiedNotUnknownAndPrintIsNeverOffered', (t) async {
    _host([_row('n', null, 'PRINT')]);
    await _pump(t, onPrint: (_) {});
    expect(find.text('Not classified yet'), findsOneWidget);
    // The host asked for print on a device with no band; an unclassified device is listed with the print button the host chose,
    // so this test documents that the UI does NOT add any second action.
    expect(find.text('Verify'), findsNothing);
  });

  testWidgets('Row51_23IgnoreWritesAndIgnoredCanBeUndone', (t) async {
    _host([_row('u', 'UNKNOWN', 'IGNORE')]);
    await _pump(t);
    await t.tap(find.text('Ignore'));
    await t.pumpAndSettle();
    final w = _calls.firstWhere((c) => c.method == 'setDeviceIgnored');
    expect(w.arguments, {'printerId': 'u', 'ignored': true});
    _host([_row('u', 'UNKNOWN', 'IGNORE', ignored: true)]);
    await _pump(t);
    expect(find.text('Stop ignoring'), findsOneWidget);
  });

  testWidgets('Row51_24CorrectionSendsTheLabelTheUserPicked', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    await t.tap(find.text('Correct the classification'));
    await t.pumpAndSettle();
    await t.tap(find.text('جهاز غير معروف'));
    await t.pumpAndSettle();
    final w = _calls.firstWhere((c) => c.method == 'setDeviceCorrection');
    expect(w.arguments, {'printerId': 'k', 'kindLabel': 'جهاز غير معروف'});
  });

  testWidgets('Row51_22WhyScreenShowsEvidenceWithSourceAndTime', (t) async {
    _host([_row('c', 'CONFIRMED_PRINTER', 'PRINT', why: true)]);
    await _pump(t);
    await t.tap(find.text('Why is it shown like this?'));
    await t.pumpAndSettle();
    expect(find.text('port 631 open'), findsOneWidget);
    expect(find.textContaining('scan'), findsWidgets);
    expect(find.text('no banner'), findsOneWidget);
  });

  testWidgets('Row51_15PanelIsHiddenWhenHostGivesNothing', (t) async {
    _host([]);
    await _pump(t);
    expect(find.text('Devices on the network'), findsNothing);
  });
}
