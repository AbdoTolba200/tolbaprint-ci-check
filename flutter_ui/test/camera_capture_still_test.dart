import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';

/// Row 52.3: capture, crop, save, then the on-device reader's answer on screen.
/// These tests also hold the screen to never showing a failed read as "no text".
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, h);

Widget _app(Widget home) => MaterialApp(home: home);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  group('capture contract', () {
    test('a saved photo carries path and size', () {
      final r = StillPhotoResult.fromHost({'ok': true, 'path': '/c/a.jpg', 'width': 800, 'height': 600, 'byteSize': 9});
      expect(r.status, StillPhotoStatus.saved);
      expect((r.path, r.width, r.height, r.byteSize), ('/c/a.jpg', 800, 600, 9));
    });

    test('a success with no path or no size is a failure, never an empty photo', () {
      for (final raw in [
        {'ok': true},
        {'ok': true, 'path': '', 'width': 1, 'height': 1},
        {'ok': true, 'path': '/a.jpg', 'width': 0, 'height': 5},
        null,
      ]) {
        final r = StillPhotoResult.fromHost(raw);
        expect(r.status, StillPhotoStatus.failed, reason: '$raw');
        expect(r.code, 'camera_failed');
      }
    });

    test('cancel and permission codes stay distinct', () {
      expect(StillPhotoResult.fromHost({'ok': false, 'errorCode': 'camera_cancelled'}).status, StillPhotoStatus.cancelled);
      final denied = StillPhotoResult.fromHost({'ok': false, 'errorCode': 'camera_permission_denied_permanently'});
      expect(denied.status, StillPhotoStatus.failed);
      expect(denied.code, 'camera_permission_denied_permanently');
    });

    test('the bridge calls the host method and maps a PlatformException to its code', () async {
      var asked = '';
      _host((c) async {
        asked = c.method;
        throw PlatformException(code: 'camera_unavailable', message: 'none');
      });
      final r = await TolbaBridge().captureStillPhoto();
      expect(asked, 'captureStillPhoto');
      expect(r.code, 'camera_unavailable');
    });

    test('a host that does not know the method is camera_unavailable', () async {
      final r = await TolbaBridge().captureStillPhoto();
      expect(r.status, StillPhotoStatus.failed);
      expect(r.code, 'camera_unavailable');
    });
  });

  group('crop', () {
    test('corners stay inside the photo and keep a minimum size', () {
      var c = const CropRect.initial();
      c = c.moveCorner(CropCorner.topLeft, -5, -5);
      expect((c.left, c.top), (0.0, 0.0));
      c = c.moveCorner(CropCorner.bottomRight, 5, 5);
      expect((c.right, c.bottom), (1.0, 1.0));
      c = c.moveCorner(CropCorner.topLeft, 5, 5);
      expect(c.width, closeTo(CropRect.minSide, 1e-9));
      expect(c.height, closeTo(CropRect.minSide, 1e-9));
    });

    test('pixel rectangle is never empty or outside the image', () {
      final px = const CropRect(0.5, 0, 1, 1).toPixels(40, 20);
      expect((px.x, px.y, px.w, px.h), (20, 0, 20, 20));
      final tiny = const CropRect(0.999, 0.999, 1, 1).toPixels(10, 10);
      expect(tiny.w, greaterThanOrEqualTo(1));
      expect(tiny.x + tiny.w, lessThanOrEqualTo(10));
    });

    testWidgets('cropStillToFile writes only the chosen area', (tester) async {
      await tester.runAsync(() async {
        final dir = await Directory.systemTemp.createTemp('still');
        final src = '${dir.path}/shot.jpg';
        final rec = ui.PictureRecorder();
        final canvas = Canvas(rec);
        canvas.drawRect(const Rect.fromLTWH(0, 0, 40, 20), Paint()..color = const Color(0xFFFF0000));
        canvas.drawRect(const Rect.fromLTWH(20, 0, 20, 20), Paint()..color = const Color(0xFF0000FF));
        final img = await rec.endRecording().toImage(40, 20);
        final png = await img.toByteData(format: ui.ImageByteFormat.png);
        await File(src).writeAsBytes(png!.buffer.asUint8List());
        final out = await cropStillToFile(srcPath: src, crop: const CropRect(0.5, 0, 1, 1));
        expect((out.width, out.height), (20, 20));
        expect(out.path, '${dir.path}/shot-screen.png');
        final decoded = await ui.instantiateImageCodec(await File(out.path).readAsBytes());
        final frame = await decoded.getNextFrame();
        expect((frame.image.width, frame.image.height), (20, 20));
        // Probe the middle of the output, not index 0. cropStillToFile draws with
        // FilterQuality.high, so the output column that sits on the source's red/blue
        // boundary is resampled and keeps a little of the red: index 0 reads blue 241
        // and red 14. The middle of the crop is what proves which half was taken.
        final px = await frame.image.toByteData();
        const mid = (10 * 20 + 10) * 4;
        expect(px!.getUint8(mid + 2), 0xFF, reason: 'blue half only');
        expect(px.getUint8(mid), 0x00, reason: 'no red in the chosen half');
        await dir.delete(recursive: true);
      });
    });

    test('an unreadable source throws instead of returning the uncropped photo', () async {
      expect(
        () => cropStillToFile(srcPath: '/no/such/photo.jpg', crop: const CropRect.initial()),
        throwsA(isA<StillCropException>()),
      );
    });
  });

  group('52.3 reach and honesty', () {
    Map<String, Object?> saved() => {'ok': true, 'path': '/no/such/shot.jpg', 'width': 400, 'height': 300, 'byteSize': 5};

    testWidgets('REMOVAL PROOF: the entry button opens the capture flow and asks the host for a photo', (tester) async {
      final asked = <String>[];
      _host((c) async {
        asked.add(c.method);
        return saved();
      });
      await tester.pumpWidget(_app(Scaffold(body: ReadPrinterScreenEntry(bridge: TolbaBridge()))));
      expect(asked, isEmpty, reason: 'nothing is captured before the tap');
      await tester.tap(find.byKey(const ValueKey('diag-read-screen')));
      await tester.pumpAndSettle();
      expect(asked, ['captureStillPhoto']);
      expect(find.byKey(const Key('cropper.useArea')), findsOneWidget);
      expect(find.byKey(const Key('cropper.corner.tl')), findsOneWidget);
    });

    testWidgets('a refused permission is said on screen, with retry', (tester) async {
      _host((c) async => throw PlatformException(code: 'camera_permission_denied'));
      await tester.pumpWidget(_app(CameraErrorFlowScreen(bridge: TolbaBridge(), lang: 'en')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('camera.failure.camera_permission_denied')), findsOneWidget);
      expect(find.byKey(const Key('camera.retry')), findsOneWidget);
    });

    testWidgets('a cancelled photo is not an error and shows no result', (tester) async {
      _host((c) async => throw PlatformException(code: 'camera_cancelled'));
      await tester.pumpWidget(_app(CameraErrorFlowScreen(bridge: TolbaBridge(), lang: 'en')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('camera.cancelled')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
    });

    testWidgets('a crop that fails saves nothing and says so', (tester) async {
      _host((c) async => saved());
      await tester.pumpWidget(_app(CameraErrorFlowScreen(
        bridge: TolbaBridge(),
        lang: 'en',
        cropper: ({required String srcPath, required CropRect crop}) async => throw StillCropException('x'),
      )));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('cropper.useArea')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('camera.failure.crop_failed')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.still')), findsNothing);
    });

    testWidgets('a host without the reader says text reading is not available and shows no fault', (tester) async {
      _host((c) async => c.method == 'captureStillPhoto' ? saved() : throw MissingPluginException());
      CropRect? got;
      await tester.pumpWidget(_app(CameraErrorFlowScreen(
        bridge: TolbaBridge(),
        lang: 'en',
        cropper: ({required String srcPath, required CropRect crop}) async {
          got = crop;
          return const CroppedStill(path: '/c/shot-screen.png', width: 10, height: 10);
        },
      )));
      await tester.pumpAndSettle();
      await tester.drag(find.byKey(const Key('cropper.corner.tl')), const Offset(30, 20));
      await tester.pump();
      await tester.tap(find.byKey(const Key('cropper.useArea')));
      await tester.pumpAndSettle();
      expect(got!.left, greaterThan(0.1), reason: 'the dragged corner reached the crop');
      expect(find.byKey(const Key('cameraErr.ocrNotYet')), findsOneWidget);
      expect(find.byKey(const Key('cameraErr.stillName')), findsOneWidget);
      for (final k in ['cameraErr.raw', 'cameraErr.explanation', 'cameraErr.nextStep', 'cameraErr.diagnostic']) {
        expect(find.byKey(Key(k)), findsNothing, reason: k);
      }
    });

    // NOTE: this is a SOURCE check, not a pumped test. It reads the text of
    // printer_details_screen.dart and does not render PrinterDetailsScreen. It
    // fails if the entry is removed from the page; it does not prove the page
    // renders or that the button is visible. The pumped version is
    // printer_details_reach_test.dart (built on test/support/pump_printer_details.dart).
    test('REMOVAL PROOF (source check, not pumped): the printer details Diagnostics tab mounts the entry with its bridge', () {
      final src = File('lib/src/screens/printer_details_screen.dart').readAsStringSync();
      expect(src, contains("import 'camera_error_flow_screen.dart';"));
      expect(RegExp(r'ReadPrinterScreenEntry\(\s*bridge:\s*widget\.bridge').hasMatch(src), isTrue);
      expect(RegExp(r'_DiagnosticsTab\(\s*bridge:\s*widget\.bridge').hasMatch(src), isTrue);
    });
  });
}
