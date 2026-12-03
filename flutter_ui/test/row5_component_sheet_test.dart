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
