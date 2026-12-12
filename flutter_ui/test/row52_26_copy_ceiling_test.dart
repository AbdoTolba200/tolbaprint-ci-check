import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_copy_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_scan_pages_screen.dart';

/// 52.26: a copy count is bounded by what the printer said, and the bound reaches the host.
///
/// The ceiling was plumbed through four layers and supplied by nobody: CameraScanPagesScreen disables the plus
/// button only when `maxCopies` is non-null, the host refuses a count above it with COPIES_UNSUPPORTED, and
/// camera_copy_screen.dart never set it - so a person could ask for 500 copies on a printer that reported 1-99 and
/// nothing refused it. The number already existed: core/TruthfulStateEngine.kt derives ippCopiesSupportedMax from
/// the copies string the printer reported and publishes it inside capabilitiesJson.
///
/// These tests drive the real screen over the real bridge and read the ceiling from that key. The range is NOT
/// parsed here: a second parser of "1-99" is how two rules drift, and the engine is the single writer.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late Map<String, dynamic> capabilities;
  late List<Map<dynamic, dynamic>> submits;

  setUp(() {
    capabilities = <String, dynamic>{};
    submits = <Map<dynamic, dynamic>>[];
  });

  void mockHost() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getPrinterCapabilities':
          return capabilities;
        case 'captureStillPhoto':
          // A saved photo needs a path and a size: StillPhotoResult.fromHost treats a path without dimensions as a
          // failure, because a photo the screen cannot show is not a page.
          return <String, dynamic>{
            'ok': true,
            'path': '/tmp/page-1.jpg',
            'width': 100,
            'height': 100,
            'byteSize': 1024,
          };
        case 'submitCopyPages':
          submits.add(Map<dynamic, dynamic>.from(c.arguments as Map));
          return <String, dynamic>{
            'ok': true,
            'pageCount': 1,
            'paperSizeUsed': 'A4',
          };
      }
      throw MissingPluginException('no mock for ${c.method}');
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  /// The real copy screen, with one page already captured so the copy form is on screen.
  Future<void> pumpWithPage(WidgetTester t) async {
    mockHost();
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await t.pumpWidget(MaterialApp(
      home: CameraCopyScreen(bridge: bridge, printerId: 'p1', printerName: 'Office HP', lang: 'en'),
    ));
    await t.pump();
    await t.tap(find.byKey(const Key('copy-capture')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 50));
    expect(find.byKey(const Key('cameraPages.print')), findsOneWidget);
  }

  Future<void> tapPlus(WidgetTester t, int times) async {
    for (var i = 0; i < times; i++) {
      final finder = find.byKey(const Key('cameraPages.plus'));
      final button = t.widget<IconButton>(finder);
      if (button.onPressed == null) return;
      await t.tap(finder);
      await t.pump();
    }
  }

  String copiesText(WidgetTester t) =>
      t.widget<Text>(find.byKey(const Key('cameraPages.copies'))).data ?? '';

  testWidgets('a printer reporting 1-99 stops the plus button at 99', (t) async {
    capabilities = <String, dynamic>{
      'supportedPaperSizes': <String>['A4'],
      'capabilitiesJson': '{"copiesSupported":"1-99","ippCopiesSupportedRaw":"1-99","ippCopiesSupportedMax":99}',
    };
    await pumpWithPage(t);

    await tapPlus(t, 200);
    expect(copiesText(t), '99', reason: 'the button must stop at the ceiling the printer reported');
    final plus = t.widget<IconButton>(find.byKey(const Key('cameraPages.plus')));
    expect(plus.onPressed, isNull, reason: 'at the ceiling the control is disabled, not merely ignored');
  });

  testWidgets('a printer that did not report a ceiling has none, and none is invented', (t) async {
    capabilities = <String, dynamic>{
      'supportedPaperSizes': <String>['A4'],
      'capabilitiesJson': '{"copiesSupported":"NOT_REPORTED","ippCopiesSupportedRaw":"NOT_REPORTED"}',
    };
    await pumpWithPage(t);

    await tapPlus(t, 6);
    expect(copiesText(t), '7', reason: 'no reported ceiling means no ceiling, not a ceiling of one');
    final plus = t.widget<IconButton>(find.byKey(const Key('cameraPages.plus')));
    expect(plus.onPressed, isNotNull);
  });

  testWidgets('the ceiling reaches the host with the job', (t) async {
    capabilities = <String, dynamic>{
      'supportedPaperSizes': <String>['A4'],
      'capabilitiesJson': '{"copiesSupported":"1-99","ippCopiesSupportedRaw":"1-99","ippCopiesSupportedMax":99}',
    };
    await pumpWithPage(t);
    await tapPlus(t, 3);
    await t.tap(find.byKey(const Key('cameraPages.print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 50));

    expect(submits, hasLength(1));
    expect(submits.single['copies'], 4);
    expect(
      submits.single['maxCopies'],
      99,
      reason: 'the host can only refuse a count above the ceiling when it is told the ceiling',
    );
  });

  testWidgets('a printer that reported no ceiling sends no ceiling', (t) async {
    capabilities = <String, dynamic>{
      'supportedPaperSizes': <String>['A4'],
      'capabilitiesJson': '{"copiesSupported":"NOT_REPORTED","ippCopiesSupportedRaw":"NOT_REPORTED"}',
    };
    await pumpWithPage(t);
    await t.tap(find.byKey(const Key('cameraPages.print')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 50));

    expect(submits, hasLength(1));
    expect(submits.single.containsKey('maxCopies'), isFalse,
        reason: 'no ceiling is sent as no key, never as zero');
  });
}
