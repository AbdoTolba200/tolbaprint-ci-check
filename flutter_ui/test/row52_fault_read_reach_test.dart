import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_error_fault_matcher.dart';

/// Rows 52.4 / 52.6 / 52.7 / 52.8: the fault panel is reachable from the camera
/// flow, the maker's table sits behind its matcher seam, and a read that carries
/// a confidence is what makes the panel appear. The last test is the reach
/// guard: if the caller or the matcher is removed from the flow screen, it fails.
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
      final m = const PrinterErrorTableMatcher().match('13.10');
      expect(m?.code, '13.10');
      expect(m?.meaning.trim(), isNotEmpty);
      expect(m?.nextStep.trim(), isNotEmpty);
    });

    test('text with no code in the table is not explained', () {
      expect(const PrinterErrorTableMatcher().match('Paper jam'), isNull);
      expect(const PrinterErrorTableMatcher().match(''), isNull);
    });
  });

  group('the panel after a read', () {
    testWidgets('a read with confidence opens the panel, and a known code is explained', (tester) async {
      await _run(tester, (_) => _read('13.10', 0.9));
      expect(find.byKey(const Key('faultRead.raw')), findsOneWidget);
      expect(tester.widget<Text>(find.byKey(const Key('faultRead.raw'))).data, '13.10');
      expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);
      expect(find.byKey(const Key('faultRead.unknown')), findsNothing);
      expect(find.byKey(const Key('faultRead.retake')), findsOneWidget);
      // The raw-only reader view is replaced, not stacked under the panel.
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
    });

    testWidgets('a code the table does not carry is shown as text and not interpreted', (tester) async {
      await _run(tester, (_) => _read('Paper jam', 0.9));
      expect(tester.widget<Text>(find.byKey(const Key('faultRead.raw'))).data, 'Paper jam');
      expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget);
      expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    });

    testWidgets('a read below the threshold is not interpreted at all', (tester) async {
      await _run(tester, (_) => _read('13.10', 0.5));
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

  test('the flow screen is the caller of the panel and of the table matcher', () {
    final src = File('lib/src/screens/camera_error_flow_screen.dart').readAsStringSync();
    expect(src.contains("import '../widgets/fault_read_panel.dart';"), isTrue);
    expect(src.contains("import '../widgets/printer_error_fault_matcher.dart';"), isTrue);
    expect(src.contains('FaultReadPanel('), isTrue);
    expect(src.contains('const PrinterErrorTableMatcher()'), isTrue);
  });
}
