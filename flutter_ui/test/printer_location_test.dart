import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_location.dart';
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
}
