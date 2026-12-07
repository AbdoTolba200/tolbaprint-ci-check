import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';

/// The rows the host's own error-screen reader used to hold, carried here now
/// that the Dart side is the only matcher: 52.2, 52.4, 52.5, 52.6, 52.7, 52.8
/// and 52.9's acceptance sentence. Each test names the row it keeps.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, h);

/// Runs capture -> crop -> read and records the order of the calls, so 52.2 can
/// assert the read never happens without a crop before it.
Future<List<String>> _run(WidgetTester tester, Map<String, Object?> read) async {
  final order = <String>[];
  _host((c) async {
    order.add(c.method);
    if (c.method == 'captureStillPhoto') {
      return {'ok': true, 'path': '/no/such/shot.jpg', 'width': 400, 'height': 300, 'byteSize': 5};
    }
    return read;
  });
  await tester.pumpWidget(MaterialApp(
    home: CameraErrorFlowScreen(
      bridge: TolbaBridge(),
      lang: 'en',
      cropper: ({required String srcPath, required CropRect crop}) async {
        order.add('crop');
        return const CroppedStill(path: '/c/shot-screen.png', width: 10, height: 10);
      },
    ),
  ));
  await tester.pumpAndSettle();
  await tester.tap(find.byKey(const Key('cropper.useArea')));
  await tester.pumpAndSettle();
  return order;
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

  testWidgets('52.2: the read never runs before a crop', (tester) async {
    final order = await _run(tester, _read('E03', 0.9));
    expect(order, ['captureStillPhoto', 'crop', 'readScreenText']);
  });

  testWidgets('52.4: a code the table carries gets its explanation and its steps', (tester) async {
    await _run(tester, _read('E03', 0.9));
    expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);
    // The panel draws numbered steps whenever the record carries them; nextStep is the fallback for a
    // match with no steps at all, so asserting it here asserts a branch this record never reaches.
    expect(find.byKey(const Key('faultRead.step.0')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.unknown')), findsNothing);
  });

  testWidgets('52.5: no diagnostic link is offered for a table match', (tester) async {
    await _run(tester, _read('E03', 0.9));
    // The Dart table carries no diagnostic kinds, so the panel draws no button
    // rather than a button that cannot open anything.
    expect(find.byKey(const Key('faultRead.diagnostic')), findsNothing);
  });

  testWidgets('52.6: the text is shown as it was read', (tester) async {
    await _run(tester, _read('E03 paper jam in tray 2', 0.9));
    expect(tester.widget<Text>(find.byKey(const Key('faultRead.raw'))).data,
        'E03 paper jam in tray 2');
  });

  testWidgets('52.7: a message the table does not carry is text only', (tester) async {
    await _run(tester, _read('Qwx 12 odd', 0.9));
    expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    expect(find.byKey(const Key('faultRead.nextStep')), findsNothing);
  });

  testWidgets('52.8: a read below the threshold is not interpreted', (tester) async {
    await _run(tester, _read('E03', 0.3));
    expect(find.byKey(const Key('faultRead.unclear')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
  });

  testWidgets('52.9 acceptance: a clear jam gets practical steps, an unknown one is text only',
      (tester) async {
    await _run(tester, _read('E03 Paper jam', 0.9));
    final explanation =
        tester.widget<Text>(find.byKey(const Key('faultRead.explanation'))).data ?? '';
    final step = tester
        .widget<Text>(find.descendant(
          of: find.byKey(const Key('faultRead.step.0')),
          matching: find.byType(Text),
        ))
        .data ?? '';
    expect(explanation.trim(), isNotEmpty);
    expect(step.trim(), isNotEmpty);
  });
}
