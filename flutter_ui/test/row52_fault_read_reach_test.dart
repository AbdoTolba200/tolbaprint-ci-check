import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_match.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_error_fault_matcher.dart';

/// Rows 52.4 / 52.6 / 52.7 / 52.8: the fault panel is reachable from the camera
/// flow, the maker's table sits behind its matcher seam, and a read that carries
/// a confidence is what makes the panel appear. The tests in 'the panel after a
/// read' pump the real flow screen, so they are the reach guard: if the caller or the matcher is removed from the
/// screen, they fail.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, h);

Future<CroppedStill> _crop({required String srcPath, required CropRect crop}) async =>
    const CroppedStill(path: '/c/shot-screen.png', width: 10, height: 10);

Map<String, Object?> _photo() => {'ok': true, 'path': '/no/such/shot.jpg', 'width': 400, 'height': 300, 'byteSize': 5};

/// Runs capture -> crop -> read with the reader answering [reader], so the test
/// starts from the screen the user actually reaches.
Future<void> _run(WidgetTester tester, Object? Function(MethodCall) reader) async {
  _host((c) async {
    if (c.method == 'captureStillPhoto') return _photo();
    return reader(c);
  });
  await tester.pumpWidget(MaterialApp(
    home: CameraErrorFlowScreen(bridge: TolbaBridge(), lang: 'en', cropper: _crop),
  ));
  await tester.pumpAndSettle();
  await tester.tap(find.byKey(const Key('cropper.useArea')));
  await tester.pumpAndSettle();
}

Map<String, Object?> _read(String text, double confidence) => {
      'ok': true,
      'outcome': 'read',
      'text': text,
      'lines': [
        {'text': text, 'confidence': confidence},
      ],
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  group('the table matcher', () {
    test('a code in the table comes back with its explanation and next step', () {
      final m = const PrinterErrorTableMatcher().match('E03');
      expect(m?.code, 'E03');
      expect(m?.meaning.trim(), isNotEmpty);
      expect(m?.nextStep.trim(), isNotEmpty);
    });

    test('text with no code in the table is not explained', () {
      expect(const PrinterErrorTableMatcher().match('Qwx 12 odd'), isNull);
      expect(const PrinterErrorTableMatcher().match(''), isNull);
    });
  });

  group('the panel after a read', () {
    testWidgets('a read with confidence opens the panel, and a known code is explained', (tester) async {
      await _run(tester, (_) => _read('E03', 0.9));
      expect(find.byKey(const Key('faultRead.raw')), findsOneWidget);
      expect(tester.widget<Text>(find.byKey(const Key('faultRead.raw'))).data, 'E03');
      expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);
      // The explanation on the screen is the table's own words for that code, not any text.
      final table = matchPrinterErrorText('E03').entry!;
      expect(tester.widget<Text>(find.byKey(const Key('faultRead.explanation'))).data, table.explanationAr.trim());
      // The record carries steps, so the panel numbers them; the step's own words are the table's.
      expect(
        tester
            .widget<Text>(find.descendant(
              of: find.byKey(const Key('faultRead.step.0')),
              matching: find.byType(Text),
            ))
            .data,
        '1. ${table.stepsAr.first.trim()}',
      );
      expect(find.byKey(const Key('faultRead.unknown')), findsNothing);
      expect(find.byKey(const Key('faultRead.retake')), findsOneWidget);
      // The raw-only reader view is replaced, not stacked under the panel.
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
    });

    testWidgets('a code the table does not carry is shown as text and not interpreted', (tester) async {
      await _run(tester, (_) => _read('Qwx 12 odd', 0.9));
      expect(tester.widget<Text>(find.byKey(const Key('faultRead.raw'))).data, 'Qwx 12 odd');
      expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget);
      expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    });

    testWidgets('a read below the threshold is not interpreted at all', (tester) async {
      await _run(tester, (_) => _read('E03', 0.5));
      expect(find.byKey(const Key('faultRead.unclear')), findsOneWidget);
      expect(find.byKey(const Key('faultRead.raw')), findsNothing);
      expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    });

    testWidgets('a read with no per-line confidence keeps the raw-only view', (tester) async {
      await _run(tester, (_) => {'ok': true, 'outcome': 'read', 'text': 'Paper jam', 'lines': []});
      expect(find.byKey(const Key('cameraErr.raw')), findsOneWidget);
      expect(find.byKey(const Key('faultRead.raw')), findsNothing);
    });
  });
}
