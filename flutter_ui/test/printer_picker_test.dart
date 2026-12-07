// Row 50.29: the printer choice is made in the picker sheet, so that is where
// two printers of the same model have to be told apart. Name and IP alone leave
// them identical; the photo and the note are what the user actually recognises.
// These tests pump the real picker row and check that it carries both, that a
// printer with no note shows no note line rather than an empty one, and that the
// row still reports its own tap.
//
// State: written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped).

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/share_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

PrinterSummaryVm _printer({
  required String id,
  required String photo,
  required String note,
  String ip = '192.168.1.20',
  bool isDefault = false,
}) =>
    PrinterSummaryVm(
      id: id,
      displayName: 'طابعة المكتب',
      vendor: 'HP',
      model: 'LaserJet 400',
      family: 'laser',
      imageUrl: '',
      imageAssetKey: photo,
      onlineState: 'ONLINE',
      readinessState: 'READY',
      confidenceLabel: 'مؤكد',
      confidenceScore: 1,
      connectionKind: 'network',
      primaryProtocol: 'ipp',
      ipAddress: ip,
      lastSeenText: 'الآن',
      hasConsumables: false,
      hasTrayData: false,
      hasLiveStatus: true,
      catalogMatchType: '',
      catalogMatchConfidence: 0,
      catalogDisplayLabel: '',
      visualRepresentative: false,
      notes: note,
      isDefault: isDefault,
    );

Widget _sheet(List<Widget> rows) => MaterialApp(
      theme: buildTolbaTheme(Brightness.light),
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: Column(children: rows)),
    );

void main() {
  testWidgets('two same-model printers differ inside the picker', (t) async {
    final tapped = <String>[];
    await t.pumpWidget(_sheet([
      PrinterPickTile(
        printer: _printer(
            id: 'a', photo: 'photo-pixma', note: 'غرفة 204، الدور الثاني'),
        localeName: 'ar',
        onTap: () => tapped.add('a'),
      ),
      PrinterPickTile(
        printer: _printer(id: 'b', photo: 'label-thermal', note: 'الرف الثاني، المخزن'),
        localeName: 'ar',
        onTap: () => tapped.add('b'),
      ),
    ]));
    await t.pumpAndSettle();

    // The names are identical, which is the whole problem the row has to solve.
    expect(find.text('طابعة المكتب'), findsNWidgets(2));

    expect(find.byKey(const Key('printer-image-frame')), findsNWidgets(2));
    expect(find.byIcon(Icons.photo_camera_front_rounded), findsOneWidget);
    expect(find.byIcon(Icons.receipt_long_rounded), findsOneWidget);

    expect(find.textContaining('غرفة 204'), findsOneWidget);
    expect(find.textContaining('الرف الثاني'), findsOneWidget);

    // The row is still the tap target, and each row reports itself.
    await t.tap(find.textContaining('الرف الثاني'));
    await t.pumpAndSettle();
    expect(tapped, ['b']);
  });

  testWidgets('a printer with no note draws no note line', (t) async {
    await t.pumpWidget(_sheet([
      PrinterPickTile(
        printer: _printer(id: 'c', photo: '', note: ''),
        localeName: 'ar',
        onTap: () {},
      ),
    ]));
    await t.pumpAndSettle();

    expect(find.byKey(const Key('printer-note-line')), findsNothing);
    expect(find.text('192.168.1.20'), findsOneWidget);
    expect(find.byKey(const Key('printer-image-frame')), findsOneWidget);
  });

  testWidgets('the default printer keeps its pin', (t) async {
    await t.pumpWidget(_sheet([
      PrinterPickTile(
        printer: _printer(id: 'd', photo: '', note: '', isDefault: true),
        localeName: 'ar',
        onTap: () {},
      ),
    ]));
    await t.pumpAndSettle();

    expect(find.byIcon(Icons.push_pin_rounded), findsOneWidget);
  });
}
