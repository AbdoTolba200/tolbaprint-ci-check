import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

/// Spec 9.1: the turn the preview shows is the turn the job carries.
///
/// The control has to reach the core (`setPreviewRotation` with the degrees the plan
/// will carry), the core's answer has to come back into the preview state, and the page
/// on screen has to turn with it. A control that only turned the picture would be
/// decoration, so the assertions cover all three links, not just the tap.
///
/// Bridge mocking follows the existing idiom (test_page_screen_test.dart /
/// print_confirm_hold_test.dart): a mock MethodChannel handler plus a real TolbaBridge.
/// The PNG is a decoded constant, never a dart:ui raster call.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  final Uint8List tinyPng = base64Decode(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==',
  );

  Map<String, dynamic> previewMap({
    required int rotationDegrees,
    bool rotationSupported = true,
  }) =>
      <String, dynamic>{
        'hasSource': true,
        'previewKind': 'pdf_single',
        'fileName': 'contract.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pageSelectionSupported': true,
        'totalPages': 3,
        'selectedPages': <int>[1, 2, 3],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'rotationDegrees': rotationDegrees,
        'rotationSupported': rotationSupported,
        'userMessage': 'Real PDF preview is ready.',
        'technicalMessage': 'PdfRenderer pageCount=3',
      };

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: PreviewScreen(bridge: bridge, setSection: (AppSection _) {}),
        ),
      );

  /// The screen is one long list; the rotate control sits under the page viewer, so a
  /// default 800x600 window would leave it unbuilt.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  int pageQuarterTurns(WidgetTester tester) => tester
      .widget<RotatedBox>(find.byKey(const Key('preview_page_image_rotated')))
      .quarterTurns;

  // The label is a BidiText (it can carry a degree figure inside Arabic text), not a plain Text. The
  // isolation marks are removed so the assertion reads the words and figures a person sees.
  String rotationLabel(WidgetTester tester) => tester
      .widget<BidiText>(find.byKey(const Key('preview_rotation_label')))
      .text
      .replaceAll('\u2068', '')
      .replaceAll('\u2069', '');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('the rotate control sends the job rotation and turns the page',
      (tester) async {
    final sent = <int>[];
    var rotation = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getPreviewState':
          return previewMap(rotationDegrees: rotation);
        case 'getPreviewPageImage':
          return tinyPng;
        case 'setPreviewRotation':
          final degrees = (call.arguments as Map)['rotationDegrees'] as int;
          sent.add(degrees);
          rotation = degrees;
          return previewMap(rotationDegrees: rotation);
      }
      return null;
    });

    useTallViewport(tester);
    final bridge = TolbaBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(find.byKey(const Key('preview_rotate_button')), findsOneWidget);
    expect(pageQuarterTurns(tester), 0);
    expect(rotationLabel(tester), contains('0°'));

    // One tap is one quarter turn clockwise, sent to the core as degrees; a fourth
    // tap comes back to upright instead of running past a full circle.
    for (final expected in <int>[90, 180, 270, 0]) {
      await tester.ensureVisible(find.byKey(const Key('preview_rotate_button')));
      await tester.pump();
      await tester.tap(find.byKey(const Key('preview_rotate_button')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(sent.last, expected);
      expect(pageQuarterTurns(tester), expected ~/ 90);
      expect(rotationLabel(tester), contains('$expected°'));
    }
    expect(sent, <int>[90, 180, 270, 0]);

    bridge.dispose();
  });

  testWidgets('a source the core cannot rotate offers no rotate control',
      (tester) async {
    var calls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getPreviewState':
          return previewMap(rotationDegrees: 0, rotationSupported: false);
        case 'getPreviewPageImage':
          return tinyPng;
        case 'setPreviewRotation':
          calls++;
          return previewMap(rotationDegrees: 90);
      }
      return null;
    });

    useTallViewport(tester);
    final bridge = TolbaBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    // Nothing to press, so no control claims a rotation the job could not keep.
    expect(find.byKey(const Key('preview_rotate_button')), findsNothing);
    expect(find.byKey(const Key('preview_rotation_label')), findsNothing);
    expect(pageQuarterTurns(tester), 0);
    expect(calls, 0);

    bridge.dispose();
  });
}
