import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_location.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_distance_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_location_widgets.dart';

Widget wrap(Widget c) => MaterialApp(home: Scaffold(body: c));

void main() {
  test('row 28: haversine is close to a known short distance', () {
    // 0.001 degree of latitude is about 111 m.
    final d = haversineMeters(30.0, 31.0, 30.001, 31.0);
    expect(d, inInclusiveRange(105, 118));
    expect(haversineMeters(30, 31, 30, 31), 0);
  });

  test('row 28: walk estimate rounds up and rounds the metres', () {
    expect(const WalkEstimate(10).veryClose, isTrue);
    expect(const WalkEstimate(160).minutes, 2);
    expect(const WalkEstimate(161).minutes, 3);
    expect(const WalkEstimate(111).roundedMeters, 100);
    expect(const WalkEstimate(44).roundedMeters, 40);
  });

  test('row 26/31: only same vendor and model printers are grouped', () {
    final ids = sameModelIds([
      (id: 'a', vendor: 'HP', model: 'LaserJet 400'),
      (id: 'b', vendor: 'hp', model: 'laserjet 400'),
      (id: 'c', vendor: 'HP', model: 'LaserJet 500'),
      (id: 'd', vendor: '', model: ''),
      (id: 'e', vendor: '', model: ''),
    ]);
    expect(ids, {'a', 'b'});
  });

  test('row 30: permission is explained first, asked once, never nagged',
      () async {
    final g = LocationPermissionGate();
    var asked = 0;
    expect(await g.accept(() async { asked++; return true; }), isFalse);
    expect(asked, 0, reason: 'never ask before the reason was shown');
    expect(g.use(), 'explain');
    expect(await g.accept(() async { asked++; return false; }), isFalse);
    expect(asked, 1);
    expect(g.use(), 'skip');
    expect(g.state, LocationAskState.denied);
  });

  test('row 30: granted permission is used without asking again', () async {
    final g = LocationPermissionGate()..use();
    await g.accept(() async => true);
    expect(g.use(), 'use');
  });

  test('row 30: declining the reason also stops the prompt', () {
    final g = LocationPermissionGate()..use();
    g.decline();
    expect(g.use(), 'skip');
  });

  testWidgets('row 29: note line shows the note, or nothing', (t) async {
    await t.pumpWidget(wrap(const PrinterNoteLine(
        note: 'الدور الثاني، غرفة 204', localeName: 'ar')));
    expect(find.text('مكانها: الدور الثاني، غرفة 204'), findsOneWidget);
    await t.pumpWidget(
        wrap(const PrinterNoteLine(note: '  ', localeName: 'ar')));
    expect(find.byKey(const Key('printer-note-line')), findsNothing);
    await t.pumpWidget(
        wrap(const PrinterNoteLine(note: null, localeName: 'ar')));
    expect(find.byKey(const Key('printer-note-line')), findsNothing);
  });

  testWidgets('row 28: distance line says estimate', (t) async {
    await t.pumpWidget(wrap(const DistanceLine(
        estimate: WalkEstimate(300), localeName: 'ar')));
    expect(find.textContaining('تقديري'), findsOneWidget);
    expect(find.textContaining('4 دقيقة'), findsOneWidget);
    await t.pumpWidget(wrap(const DistanceLine(
        estimate: WalkEstimate(10), localeName: 'ar')));
    expect(find.textContaining('قريبة جدًا'), findsOneWidget);
  });

  // Row 28 asks for both numbers, not only the walking time: the line has to
  // carry the distance and the minutes and mark both as an estimate. Asserting
  // the whole line is what fails if either number is dropped from it.
  testWidgets('row 28: the line carries metres, minutes and the estimate mark',
      (t) async {
    await t.pumpWidget(wrap(
        const DistanceLine(estimate: WalkEstimate(300), localeName: 'ar')));
    expect(find.text('حوالي 4 دقيقة مشيًا، نحو 300 م (تقديري)'), findsOneWidget);
  });

  // And it reaches a user: the details screen's distance card asks for the
  // location once, explains why first, and then shows the measured line.
  testWidgets('row 28: the distance card asks once, then shows the estimate',
      (t) async {
    var asked = 0;
    await t.pumpWidget(wrap(PrinterDistanceCard(
      printerId: 'p1',
      lang: 'ar',
      loadPlace: () async => const DevicePlace(printerId: 'p1', lat: 30.0, lon: 31.0),
      locate: () async => const DeviceLocation(lat: 30.001, lon: 31.0),
      askPermission: () async {
        asked++;
        return true;
      },
      savePlace: (DevicePlace p) async => true,
    )));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('distance-card-action')));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('location-why-dialog')), findsOneWidget,
        reason: 'the reason comes before the system prompt');
    await t.tap(find.byKey(const Key('location-allow')));
    await t.pumpAndSettle();
    expect(asked, 1);
    expect(find.byKey(const Key('distance-line')), findsOneWidget);
    // 0.001 degree of latitude is about 111 m: two minutes of walking, rounded
    // to the nearest 50 m, and marked an estimate.
    expect(find.textContaining('نحو 100 م'), findsOneWidget);
    expect(find.textContaining('2 دقيقة'), findsOneWidget);
    expect(find.textContaining('(تقديري)'), findsOneWidget);
  });

  testWidgets('row 30: why dialog explains and returns the choice', (t) async {
    bool? r;
    await t.pumpWidget(MaterialApp(
        home: Builder(
            builder: (c) => TextButton(
                onPressed: () async =>
                    r = await showLocationWhyDialog(c, 'ar'),
                child: const Text('go')))));
    await t.tap(find.text('go'));
    await t.pumpAndSettle();
    expect(find.textContaining('لا نحفظه'), findsOneWidget);
    await t.tap(find.byKey(const Key('location-allow')));
    await t.pumpAndSettle();
    expect(r, isTrue);
  });

  // Row 50.31: same vendor, same model, same name. The photo and the note are
  // the only things that tell the two cards apart, so both are asserted here.
  group('row 31: two printers of the same model are told apart', () {
    PrinterSummaryVm vm(String id, String photo, String note) =>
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
          ipAddress: '192.168.1.20',
          lastSeenText: 'الآن',
          hasConsumables: false,
          hasTrayData: false,
          hasLiveStatus: true,
          catalogMatchType: '',
          catalogMatchConfidence: 0,
          catalogDisplayLabel: '',
          visualRepresentative: false,
          notes: note,
        );

    Widget cards() => MaterialApp(
          theme: buildTolbaTheme(Brightness.light),
          locale: const Locale('ar'),
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          home: Scaffold(
            body: SingleChildScrollView(
              child: Column(children: [
                PrinterCard(
                    printer: vm('a', 'photo-pixma', 'غرفة 204، الدور الثاني')),
                PrinterCard(
                    printer: vm('b', 'label-thermal', 'الرف الثاني، المخزن')),
              ]),
            ),
          ),
        );

    testWidgets('the photo and the note differ, so the cards do', (t) async {
      await t.pumpWidget(cards());
      await t.pumpAndSettle();
      expect(find.byKey(const Key('printer-image-frame')), findsNWidgets(2));
      expect(find.byIcon(Icons.photo_camera_front_rounded), findsOneWidget);
      expect(find.byIcon(Icons.receipt_long_rounded), findsOneWidget);
      expect(find.textContaining('غرفة 204'), findsOneWidget);
      expect(find.textContaining('الرف الثاني'), findsOneWidget);
    });
  });
}
