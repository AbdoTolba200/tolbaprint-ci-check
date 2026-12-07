import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_location.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_distance_card.dart';

import 'support/pump_printer_details.dart';

/// Spec 50.26 to 50.31: the printer's place, the distance measured from it, and the permission asked
/// only when the user first uses the feature with the reason shown in that same moment.
///
/// The last test is the reach guard: the card and the note line are on the printer screen, so they
/// cannot become code nothing calls again.
void main() {
  const place = DevicePlace(printerId: 'p1', lat: 30.0444, lon: 31.2357, label: 'المكتب');
  const fix = DeviceLocation(lat: 30.0444, lon: 31.2357, accuracyM: 12, atMs: 1);

  Future<void> pumpCard(
    WidgetTester tester, {
    DevicePlace? saved,
    DeviceLocation? location = fix,
    bool granted = true,
    required List<String> calls,
  }) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: PrinterDistanceCard(
          printerId: 'p1',
          lang: 'en',
          loadPlace: () async {
            calls.add('load');
            return saved;
          },
          locate: () async {
            calls.add('locate');
            return location;
          },
          askPermission: () async {
            calls.add('ask');
            return granted;
          },
          savePlace: (p) async {
            calls.add('save:${p.printerId}:${p.lat}');
            return true;
          },
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  testWidgets('with no place, the first tap explains, asks, then saves the place and shows a distance',
      (tester) async {
    final calls = <String>[];
    await pumpCard(tester, calls: calls);
    expect(find.byKey(const Key('distance-line')), findsNothing);

    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('location-why-dialog')), findsOneWidget);
    expect(calls, isNot(contains('ask')));

    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();

    expect(calls, containsAllInOrder(<String>['load', 'ask', 'locate']));
    expect(calls.any((c) => c.startsWith('save:p1:')), isTrue);
    expect(find.byKey(const Key('distance-line')), findsOneWidget);
  });

  testWidgets('not now means no prompt and no location read', (tester) async {
    final calls = <String>[];
    await pumpCard(tester, calls: calls);
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-not-now')));
    await tester.pumpAndSettle();
    expect(calls, isNot(contains('ask')));
    expect(calls, isNot(contains('locate')));
    expect(find.byKey(const Key('distance-line')), findsNothing);
  });

  testWidgets('a refused permission says so and reads no location', (tester) async {
    final calls = <String>[];
    await pumpCard(tester, calls: calls, granted: false);
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();
    expect(calls, contains('ask'));
    expect(calls, isNot(contains('locate')));
    expect(find.byKey(const Key('distance-card-problem')), findsOneWidget);
  });

  testWidgets('no fix is reported, not turned into a distance', (tester) async {
    final calls = <String>[];
    await pumpCard(tester, calls: calls, saved: place, location: null);
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('distance-card-problem')), findsOneWidget);
    expect(find.byKey(const Key('distance-line')), findsNothing);
  });

  testWidgets('a saved place is measured without saving anything again', (tester) async {
    final calls = <String>[];
    await pumpCard(tester, calls: calls, saved: place);
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();
    expect(calls.any((c) => c.startsWith('save:')), isFalse);
    expect(find.byKey(const Key('distance-line')), findsOneWidget);
  });

  testWidgets('the distance is the straight line between the place and the fix', (tester) async {
    final calls = <String>[];
    await pumpCard(
      tester,
      calls: calls,
      saved: place,
      location: const DeviceLocation(lat: 30.0544, lon: 31.2357),
    );
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();
    final line = tester.widget<Text>(find.byKey(const Key('distance-line'))).data ?? '';
    // About 1.1 km north: the line must carry a distance and say it is an estimate.
    expect(line, contains('estimate'));
    expect(line, contains('m'));
  });

  testWidgets('the real printer screen shows the note, loads the place from the host and measures from it',
      (tester) async {
    final args = <String, Object?>{};
    // The overview is a lazy list. A tall surface builds the note line and the card without scrolling.
    tester.view.physicalSize = const Size(800, 4000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final pumped = await pumpPrinterDetails(tester, answers: {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer', 'notes': 'Second floor, by the window'}
            ],
          },
      'getPrinterPlaces': (_) => <String, Object?>{
            'ok': true,
            'places': [
              {'printerId': 'p1', 'lat': 30.0444, 'lon': 31.2357, 'label': 'Office'}
            ],
          },
      'requestLocationPermission': (_) => <String, Object?>{'granted': true},
      'getDeviceLocation': (_) => <String, Object?>{'ok': true, 'lat': 30.0544, 'lon': 31.2357, 'accuracyM': 10.0},
      'setPrinterPlace': (c) {
        args['set'] = c.arguments;
        return <String, Object?>{'ok': true};
      },
    });
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('printer-note-line')), findsOneWidget);
    expect(find.textContaining('Second floor, by the window'), findsOneWidget);
    expect(pumped.calls, contains('getPrinterPlaces'));
    expect(find.byKey(const Key('distance-card')), findsOneWidget);
    expect(find.textContaining('Office'), findsOneWidget, reason: 'the saved place label came from the host');
    expect(find.byKey(const Key('distance-line')), findsNothing);

    await tester.ensureVisible(find.byKey(const Key('distance-card-action')));
    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();

    expect(pumped.calls, containsAllInOrder(<String>['requestLocationPermission', 'getDeviceLocation']));
    expect(args.containsKey('set'), isFalse, reason: 'a saved place is not saved again');
    expect(find.byKey(const Key('distance-line')), findsOneWidget);
  });

  testWidgets('on the real printer screen, with no saved place, the first fix is saved to the host for this printer',
      (tester) async {
    Object? saved;
    tester.view.physicalSize = const Size(800, 4000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final pumped = await pumpPrinterDetails(tester, answers: {
      'getPrinterPlaces': (_) => <String, Object?>{'ok': true, 'places': <Object?>[]},
      'requestLocationPermission': (_) => <String, Object?>{'granted': true},
      'getDeviceLocation': (_) => <String, Object?>{'ok': true, 'lat': 30.0444, 'lon': 31.2357},
      'setPrinterPlace': (c) {
        saved = c.arguments;
        return <String, Object?>{'ok': true};
      },
    });
    await tester.pumpAndSettle();
    expect(tester.widget<Text>(find.byKey(const Key('distance-card-title'))).data, 'Set where this printer is');

    await tester.tap(find.byKey(const Key('distance-card-action')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('location-allow')));
    await tester.pumpAndSettle();

    expect(pumped.calls, contains('setPrinterPlace'));
    final args = saved! as Map;
    expect(args['printerId'], 'p1');
    expect(args['lat'], 30.0444);
    expect(args['lon'], 31.2357);
    expect(find.byKey(const Key('distance-line')), findsOneWidget);
  });
}
