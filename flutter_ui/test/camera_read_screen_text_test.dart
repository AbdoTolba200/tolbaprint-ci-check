import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/screen_read.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';

/// Rows 52.3/52.6: the text reader's answer, and that a failed read is never
/// shown as "no text". A read with a per-line confidence goes to the fault
/// panel; a read without one is shown as text only, and this file covers that
/// raw-text state.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, h);

Future<CroppedStill> _crop({required String srcPath, required CropRect crop}) async =>
    const CroppedStill(path: '/c/shot-screen.png', width: 10, height: 10);

Map<String, Object?> _photo() => {'ok': true, 'path': '/no/such/shot.jpg', 'width': 400, 'height': 300, 'byteSize': 5};

/// Runs capture -> crop -> read with the reader answering [reader].
Future<List<String>> _run(WidgetTester tester, Object? Function(MethodCall) reader) async {
  final asked = <String>[];
  _host((c) async {
    asked.add(c.method);
    if (c.method == 'captureStillPhoto') return _photo();
    final r = reader(c);
    if (r is Exception) throw r;
    return r;
  });
  await tester.pumpWidget(MaterialApp(
    home: CameraErrorFlowScreen(bridge: TolbaBridge(), lang: 'en', cropper: _crop),
  ));
  await tester.pumpAndSettle();
  await tester.tap(find.byKey(const Key('cropper.useArea')));
  await tester.pumpAndSettle();
  return asked;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  group('ScreenReadResult.fromHost', () {
    test('read keeps the text and lines', () {
      final r = ScreenReadResult.fromHost({
        'ok': true,
        'outcome': 'read',
        'text': 'Paper jam\nTray 2',
        'lines': [
          {'text': 'Paper jam', 'confidence': 0.9},
          {'text': 'Tray 2', 'confidence': 0.8},
        ],
      });
      expect(r.kind, ScreenReadKind.read);
      expect(r.text, 'Paper jam\nTray 2');
      expect(r.lines.length, 2);
    });

    test('noText and notClear are their own answers', () {
      expect(ScreenReadResult.fromHost({'ok': true, 'outcome': 'no_text'}).kind, ScreenReadKind.noText);
      expect(ScreenReadResult.fromHost({'ok': true, 'outcome': 'not_clear'}).kind, ScreenReadKind.notClear);
    });

    test('an empty read, an unknown outcome and a null answer are failures, never noText', () {
      for (final raw in <Map<String, dynamic>?>[
        {'ok': true, 'outcome': 'read', 'text': '  '},
        {'ok': true, 'outcome': 'something_new'},
        {'ok': true},
        null,
      ]) {
        final r = ScreenReadResult.fromHost(raw);
        expect(r.kind, ScreenReadKind.failed, reason: '$raw');
        expect(r.code, 'ocr_failed');
      }
    });

    test('a host failure keeps its code', () {
      final r = ScreenReadResult.fromHost({'ok': false, 'errorCode': 'ocr_model_unavailable'});
      expect((r.kind, r.code), (ScreenReadKind.failed, 'ocr_model_unavailable'));
    });
  });

  group('bridge.readScreenText', () {
    test('sends the path and maps the answer', () async {
      Object? args;
      _host((c) async {
        expect(c.method, 'readScreenText');
        args = c.arguments;
        return {'ok': true, 'outcome': 'no_text'};
      });
      final r = await TolbaBridge().readScreenText('/c/x.png');
      expect(args, {'path': '/c/x.png'});
      expect(r.kind, ScreenReadKind.noText);
    });

    test('a host without the method is ocr_unavailable', () async {
      final r = await TolbaBridge().readScreenText('/c/x.png');
      expect((r.kind, r.code), (ScreenReadKind.failed, 'ocr_unavailable'));
    });

    test('a platform error keeps its code and is not noText', () async {
      _host((c) async => throw PlatformException(code: 'boom'));
      final r = await TolbaBridge().readScreenText('/c/x.png');
      expect((r.kind, r.code), (ScreenReadKind.failed, 'boom'));
    });
  });

  group('the screen after the crop', () {
    testWidgets('read text is shown raw with no explanation', (tester) async {
      final asked = await _run(tester, (_) => {'ok': true, 'outcome': 'read', 'text': 'Paper jam', 'lines': []});
      expect(asked, ['captureStillPhoto', 'readScreenText']);
      expect(find.byKey(const Key('cameraErr.raw')), findsOneWidget);
      expect(tester.widget<Text>(find.byKey(const Key('cameraErr.raw'))).data, 'Paper jam');
      expect(find.byKey(const Key('cameraErr.textOnly')), findsOneWidget);
      for (final k in ['cameraErr.explanation', 'cameraErr.nextStep', 'cameraErr.diagnostic']) {
        expect(find.byKey(Key(k)), findsNothing, reason: k);
      }
    });

    testWidgets('a reader that found nothing says so, as its own state', (tester) async {
      await _run(tester, (_) => {'ok': true, 'outcome': 'no_text'});
      expect(find.byKey(const Key('cameraErr.noTextFound')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.readFailed')), findsNothing);
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
    });

    testWidgets('a reader that did not run says so and never says no text', (tester) async {
      await _run(tester, (_) => {'ok': false, 'errorCode': 'ocr_model_unavailable'});
      expect(find.byKey(const Key('cameraErr.readFailed')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.noTextFound')), findsNothing);
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
      expect(tester.widget<Text>(find.byKey(const Key('cameraErr.readFailed'))).data, contains('not ready'));
    });

    testWidgets('a crash in the reader is readFailed, not noText', (tester) async {
      await _run(tester, (_) => PlatformException(code: 'ocr_failed'));
      expect(find.byKey(const Key('cameraErr.readFailed')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.noTextFound')), findsNothing);
    });

    testWidgets('low confidence shows the not-clear note and no text', (tester) async {
      await _run(tester, (_) => {'ok': true, 'outcome': 'not_clear'});
      expect(find.byKey(const Key('cameraErr.notClear')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
    });
  });
}
