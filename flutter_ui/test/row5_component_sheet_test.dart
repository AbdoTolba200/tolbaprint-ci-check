import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

PviComponentVm _c(Map<String, dynamic>? live) => PviComponentVm.fromMap({
      'id': 'k',
      'type': 'toner',
      'name': 'Black toner',
      'colorChannel': 'black',
      'colorHex': '#000000',
      'partNumber': '',
      'dataQuality': 'generic',
      if (live != null) 'live': live,
    });

Future<void> _open(WidgetTester t, PviComponentVm c) async {
  await t.pumpWidget(MaterialApp(
    home: Builder(builder: (ctx) => Scaffold(body: TextButton(onPressed: () => PviComponentSheet.show(ctx, c), child: const Text('open')))),
  ));
  await t.tap(find.text('open'));
  await t.pumpAndSettle();
}

void main() {
  partNumberGate();
  testWidgets('Row5_7SheetShowsNameSourceAndNeverAPercentWhenLevelWasNotReported', (t) async {
    await _open(t, _c({'status': 'UNKNOWN', 'level': -2, 'source': 'SNMP', 'lastUpdated': 1700000000000}));
    expect(find.text('Black toner'), findsWidgets);
    expect(find.textContaining('SNMP'), findsWidgets);
    expect(find.textContaining('%'), findsNothing);
  });

  testWidgets('Row5_10SentinelLevelIsUnknownNotAPercentage', (t) async {
    final c = _c({'status': 'NOT_REPORTED', 'level': -3, 'source': 'SNMP'});
    expect(c.live!.level, isNull);
    await _open(t, c);
    expect(find.textContaining('%'), findsNothing);
  });

  testWidgets('Row5_7ReportedLevelIsShownAsReported', (t) async {
    await _open(t, _c({'status': 'OK', 'level': 64, 'source': 'IPP', 'lastUpdated': 1700000000000}));
    expect(find.textContaining('64'), findsWidgets);
    expect(find.textContaining('IPP'), findsWidgets);
  });
}

PviComponentVm _withPart() => PviComponentVm.fromMap({
      'id': 'k',
      'type': 'toner',
      'name': 'Black toner',
      'colorChannel': 'black',
      'colorHex': '#000000',
      'partNumber': 'CF258A (58A)',
      'dataQuality': 'documented',
    });

Future<void> _openWith(WidgetTester t, PviModelProfileVm? mp) async {
  await t.pumpWidget(MaterialApp(
    home: Builder(
        builder: (ctx) => Scaffold(
            body: TextButton(
                onPressed: () => PviComponentSheet.show(ctx, _withPart(), modelProfile: mp), child: const Text('open')))),
  ));
  await t.tap(find.text('open'));
  await t.pumpAndSettle();
}

PviModelProfileVm _mp(bool matched, String method) => PviModelProfileVm.fromMap(
    {'id': 'x', 'matched': matched, 'matchMethod': method, 'layoutQuality': 'approximate', 'dataQuality': 'documented'});

void partNumberGate() {
  testWidgets('PartNumberShownOnlyForAnExactModelMatch', (t) async {
    await _openWith(t, _mp(true, 'exact'));
    expect(find.textContaining('CF258A'), findsOneWidget);
  });
  for (final c in <List<Object>>[
    [true, 'alias'], [false, 'none'], [true, 'family'], [true, '']
  ]) {
    testWidgets('PartNumberHiddenWhenMatchIs_${c[1]}_matched_${c[0]}', (t) async {
      await _openWith(t, _mp(c[0] as bool, c[1] as String));
      expect(find.textContaining('CF258A'), findsNothing);
    });
  }
  testWidgets('PartNumberHiddenWhenThereIsNoModelProfileAtAll', (t) async {
    await _openWith(t, null);
    expect(find.textContaining('CF258A'), findsNothing);
  });
}
