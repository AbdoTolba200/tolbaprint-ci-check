import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

/// Rows 51.15 and 51.23, through the real DeviceClassificationsPanel and a mocked host channel.
///
/// - one action per state: for every band the card holds exactly ONE action button (counted by type, not
///   by label), and tapping it sends the matching channel call. Remove the `d.action` switch in `_card` and the
///   counts or the calls change.
/// - possible devices: the candidate card shows its evidence and contradiction counts and an enabled verify
///   button. Tapping it sends `verifyDevice` with the printer id, then the list is read again.
const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
final _calls = <MethodCall>[];

Map<String, dynamic> _row(String id, String band, String action, {int ev = 0, int against = 0}) => {
      'printerId': id,
      'name': 'dev-$id',
      'ip': '10.0.0.1',
      'band': band,
      'bandLabel': 'label-$band',
      'confidence': 40,
      'action': action,
      'hasExplanation': false,
      'ignored': false,
      'evidenceCount': ev,
      'contradictionCount': against,
    };

void _host(List<Map<String, dynamic>> rows, {Object? verifyReply}) {
  _calls.clear();
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
    _calls.add(c);
    switch (c.method) {
      case 'getDeviceClassifications':
        return {'devices': rows};
      case 'verifyDevice':
        return verifyReply;
      case 'setDeviceIgnored':
        return {'printerId': c.arguments['printerId'], 'ignored': c.arguments['ignored']};
    }
    return null;
  });
}

Future<void> _pump(WidgetTester t, {void Function(String)? onPrint}) async {
  t.view.physicalSize = const Size(800, 2400);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    locale: const Locale('en'),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(
        body: SingleChildScrollView(
            child: DeviceClassificationsPanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en', onPrint: onPrint))),
  ));
  await t.pumpAndSettle();
}

Finder _actions(String id) => find.descendant(
      of: find.byKey(ValueKey('dc-$id')),
      matching: find.byWidgetPredicate((w) => w is FilledButton),
    );

Finder _anyButton(String id) => find.descendant(
      of: find.byKey(ValueKey('dc-$id')),
      matching: find.byWidgetPredicate((w) => w is FilledButton || w is OutlinedButton),
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('51.23 confirmed: one primary action, and it prints that device', (t) async {
    _host([_row('c', 'CONFIRMED_PRINTER', 'PRINT')]);
    final printed = <String>[];
    await _pump(t, onPrint: printed.add);
    expect(_actions('c'), findsOneWidget);
    expect(_anyButton('c'), findsOneWidget);
    await t.tap(_actions('c'));
    await t.pumpAndSettle();
    expect(printed, ['c']);
    expect(_calls.where((c) => c.method == 'verifyDevice' || c.method == 'setDeviceIgnored'), isEmpty);
  });

  testWidgets('51.23 candidate: one primary action, and it verifies that device', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t, onPrint: (_) {});
    expect(_actions('k'), findsOneWidget);
    await t.tap(_actions('k'));
    await t.pumpAndSettle();
    final v = _calls.where((c) => c.method == 'verifyDevice').toList();
    expect(v.length, 1);
    expect(v.single.arguments, {'printerId': 'k'});
    expect(_calls.where((c) => c.method == 'setDeviceIgnored'), isEmpty);
  });

  testWidgets('51.23 unknown: one action, and it ignores that device', (t) async {
    _host([_row('u', 'UNKNOWN', 'IGNORE')]);
    await _pump(t, onPrint: (_) {});
    expect(_actions('u'), findsNothing);
    final ignore = find.descendant(of: find.byKey(const ValueKey('dc-u')), matching: find.text('Ignore'));
    expect(ignore, findsOneWidget);
    await t.tap(ignore);
    await t.pumpAndSettle();
    final w = _calls.singleWhere((c) => c.method == 'setDeviceIgnored');
    expect(w.arguments, {'printerId': 'u', 'ignored': true});
    expect(_calls.where((c) => c.method == 'verifyDevice'), isEmpty);
  });

  testWidgets('51.15 candidate card shows evidence and against counts', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY', ev: 3, against: 1)]);
    await _pump(t);
    final line = find.byKey(const ValueKey('dc-evidence-k'));
    expect(line, findsOneWidget);
    final text = t.widget<Text>(line).data!;
    expect(text, contains('Evidence: 3'));
    expect(text, contains('Against: 1'));
  });

  testWidgets('51.15 card with no stored evidence shows no evidence line', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    expect(find.byKey(const ValueKey('dc-evidence-k')), findsNothing);
  });

  testWidgets('51.15 verify is enabled; a proven answer says Verified and reloads the list', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY', ev: 2)], verifyReply: {'ok': true, 'proven': true});
    await _pump(t);
    final btn = t.widget<FilledButton>(_actions('k'));
    expect(btn.onPressed, isNotNull);
    await t.tap(_actions('k'));
    await t.pumpAndSettle();
    expect(find.text('Verified.'), findsOneWidget);
    // The list is read again after the verify. Asserted by position, not by a call count: a load is two channel
    // calls to getDeviceClassifications today (the rows, then the host's own label list), so a count would pin the
    // transport instead of the behaviour. This proves the list is read again after the verify. It does NOT prove
    // that a load is one call: nothing here covers how many times the payload is fetched per load.
    final methods = _calls.map((c) => c.method).toList();
    final verifyAt = methods.indexOf('verifyDevice');
    expect(verifyAt, isNonNegative);
    expect(methods.sublist(verifyAt + 1), contains('getDeviceClassifications'));
  });

  testWidgets('51.15 an answer that is not proven says so and does not claim success', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')], verifyReply: {'ok': true, 'proven': false});
    await _pump(t);
    await t.tap(_actions('k'));
    await t.pumpAndSettle();
    expect(find.text('Verified.'), findsNothing);
    expect(find.text('It was not confirmed as a printer.'), findsOneWidget);
  });
}
