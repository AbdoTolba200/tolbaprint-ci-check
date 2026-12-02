import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_strings.dart';

const _json = '[{"source":"Tray 1","state":"READY","mediaName":"A4","mediaType":"photo"},'
    '{"kind":"output","name":"Top bin","state":"FULL","freePercent":0},'
    '{"kind":"output","name":"","state":"weird","freePercent":-1},'
    '{"kind":"output","name":"Rear","state":"ready","freePercent":50}]';

void main() {
  test('parseTrays keeps input trays only and keeps mediaType', () {
    final trays = parseTrays(_json);
    expect(trays.length, 1);
    expect(trays.first.fields['mediaType'], 'photo');
  });

  test('parseOutputBins: FULL only as received, unknown state and -1 are not reported', () {
    final bins = parseOutputBins(_json);
    expect(bins.length, 3);
    expect(bins[0].state, 'FULL');
    expect(bins[0].freePercent, 0);
    expect(bins[1].state, 'NOT_REPORTED');
    expect(bins[1].freePercent, isNull);
    expect(bins[2].state, 'READY');
    expect(bins[2].freePercent, 50);
  });

  test('parseOutputBins is safe on empty and garbage', () {
    expect(parseOutputBins(''), isEmpty);
    expect(parseOutputBins('not json'), isEmpty);
    expect(parseOutputBins('[1,"x"]'), isEmpty);
  });

  test('new strings have both languages', () {
    for (final k in ['mediaName', 'mediaType', 'outputTitle', 'outFULL', 'outNEAR_FULL', 'outREADY', 'outUNKNOWN', 'outNOT_REPORTED', 'freeSpace']) {
      expect(suppliesKeyHasBothLanguages(k), isTrue, reason: k);
    }
  });

  testWidgets('panel shows output bins in English and nothing when absent', (tester) async {
    Widget host(String trayJson) => MaterialApp(
          locale: const Locale('en'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(body: SingleChildScrollView(child: SuppliesPanel(printer: _printer(trayJson)))),
        );
    await tester.pumpWidget(host(_json));
    expect(find.text('Output trays'), findsOneWidget);
    expect(find.text('Top bin'), findsOneWidget);
    expect(find.text('Full'), findsOneWidget);
    expect(find.text('Paper type: '), findsOneWidget);
    await tester.pumpWidget(host('[{"source":"Tray 1","state":"READY"}]'));
    expect(find.text('Output trays'), findsNothing);
  });
}

PrinterSummaryVm _printer(String trayJson) => PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'Office',
      'vendor': 'HP',
      'model': 'L1',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
      'trayStatusJson': trayJson,
    });
