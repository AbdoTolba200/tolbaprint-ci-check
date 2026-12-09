import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';

/// Row 50.27: when a printer is added, the person may save a photo of the place, a text note and the
/// room or role, and they are saved inside the printer's own profile.
///
/// What this file witnesses: the room and the photo travel with the save, a refused camera stores
/// nothing and says so, a photo whose file is gone is not sent, and a form the person left empty
/// invents neither field. What it does not witness: the host writing the row. That half is
/// PrinterProfileWriterTest.kt, which checks the copy out of the cache and the row itself.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  late Directory tmp;

  setUp(() {
    tmp = Directory.systemTemp.createTempSync('row50_27');
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  Map<String, dynamic> emptyBootstrap() => {
        'printers': <Map<String, dynamic>>[],
        'jobs': const [],
        'settings': const {},
      };

  Map<String, dynamic> savedPrinter() => {
        'id': 'new-1',
        'displayName': 'Copy Room HP',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': false,
      };

  /// A real bridge over a mocked channel that records the save's payload and answers it as saved.
  Future<TolbaBridge> recordingBridge(List<Map<Object?, Object?>> saves) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') return emptyBootstrap();
      if (call.method == 'saveManualPrinter') {
        if (call.arguments is Map) {
          saves.add(Map<Object?, Object?>.from(call.arguments as Map));
        }
        return {'ok': true, 'printer': savedPrinter()};
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, Future<StillPhotoResult> Function() capture) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ManualAddPrinterScreen(
            bridge: bridge,
            setSection: (_) {},
            capturePhoto: capture,
          ),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> fillRequired(WidgetTester tester) async {
    await tester.enterText(find.widgetWithText(TextFormField, 'الاسم الودي'), 'Copy Room HP');
    await tester.enterText(find.widgetWithText(TextFormField, 'IP أو Hostname'), '192.168.1.77');
    await tester.pump();
  }

  Future<void> tapText(WidgetTester tester, String text) async {
    await tester.ensureVisible(find.text(text));
    await tester.pumpAndSettle();
    await tester.tap(find.text(text));
    await tester.pumpAndSettle();
  }

  testWidgets('the room, the note and the photo of the place go with the save', (tester) async {
    useTallViewport(tester);
    final saves = <Map<Object?, Object?>>[];
    final bridge = await recordingBridge(saves);
    // A real 1x1 PNG: the thumbnail is drawn from a file the decoder can read, so the test does not
    // depend on a broken file's error path to keep the widget in the tree.
    final photo = File('${tmp.path}/place.png')
      ..writeAsBytesSync(base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='));

    await tester.pumpWidget(harness(
      bridge,
      () async => StillPhotoResult.fromHost(<String, dynamic>{
        'ok': true,
        'path': photo.path,
        'width': 640,
        'height': 480,
        'byteSize': 4,
      }),
    ));
    await tester.pumpAndSettle();

    await fillRequired(tester);
    await tester.enterText(
        find.widgetWithText(TextFormField, 'ملاحظات (اختياري)'), 'next to the copier');
    await tester.enterText(
        find.widgetWithText(TextFormField, 'الدور أو الغرفة (اختياري)'), 'الاستقبال');
    await tester.tap(find.byKey(const Key('manual-add-place-photo')));
    await tester.pumpAndSettle();

    // The photo was taken: the button now offers to replace it, the picture is drawn, and the file is
    // named beside it. A name alone would prove a path exists, not that the person can see what they
    // attached, which is the whole point of the field.
    expect(find.text('استبدال الصورة'), findsOneWidget);
    expect(find.byKey(const Key('manual-add-place-photo-preview')), findsOneWidget);
    expect(find.byKey(const Key('manual-add-place-photo-thumb')), findsOneWidget);
    expect(find.text('place.png'), findsOneWidget);

    await tapText(tester, 'حفظ الطابعة');

    final payload = saves.single;
    expect(payload['name'], 'Copy Room HP');
    expect(payload['notes'], 'next to the copier');
    expect(payload['roomOrRole'], 'الاستقبال');
    expect(payload['placePhotoPath'], photo.path);
    expect(find.text('تم حفظ الطابعة بنجاح.'), findsOneWidget);

    bridge.dispose();
  });

  testWidgets('a refused camera stores no photo and says so', (tester) async {
    useTallViewport(tester);
    final saves = <Map<Object?, Object?>>[];
    final bridge = await recordingBridge(saves);

    await tester.pumpWidget(harness(
      bridge,
      () async => const StillPhotoResult.failed('camera_permission_denied'),
    ));
    await tester.pumpAndSettle();

    await fillRequired(tester);
    await tester.tap(find.byKey(const Key('manual-add-place-photo')));
    await tester.pumpAndSettle();

    expect(find.text('لم يُسمح باستخدام الكاميرا، فلم تُحفظ صورة.'), findsOneWidget);
    expect(find.byKey(const Key('manual-add-place-photo-preview')), findsNothing);
    expect(find.byKey(const Key('manual-add-place-photo-thumb')), findsNothing);

    await tapText(tester, 'حفظ الطابعة');

    // The printer is still saved; the photo key is simply absent, so the host stores null.
    final payload = saves.single;
    expect(payload.containsKey('placePhotoPath'), isFalse);

    bridge.dispose();
  });

  testWidgets('a photo whose file is gone is not sent', (tester) async {
    useTallViewport(tester);
    final saves = <Map<Object?, Object?>>[];
    final bridge = await recordingBridge(saves);
    final photo = File('${tmp.path}/evicted.png')
      ..writeAsBytesSync(base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='));

    await tester.pumpWidget(harness(
      bridge,
      () async => StillPhotoResult.fromHost(<String, dynamic>{
        'ok': true,
        'path': photo.path,
        'width': 640,
        'height': 480,
        'byteSize': 3,
      }),
    ));
    await tester.pumpAndSettle();

    await fillRequired(tester);
    await tester.tap(find.byKey(const Key('manual-add-place-photo')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('manual-add-place-photo-thumb')), findsOneWidget);

    // The cache evicts the file between the capture and the save.
    photo.deleteSync();

    await tapText(tester, 'حفظ الطابعة');

    final payload = saves.single;
    expect(payload.containsKey('placePhotoPath'), isFalse);
    // Said twice on purpose: the card has no file to name, and the save explains why it sent none.
    expect(find.text('ملف الصورة لم يعد موجودًا، فلن تُحفظ.'), findsWidgets);

    bridge.dispose();
  });

  testWidgets('a form the person left empty invents neither field', (tester) async {
    useTallViewport(tester);
    final saves = <Map<Object?, Object?>>[];
    final bridge = await recordingBridge(saves);

    await tester.pumpWidget(harness(
      bridge,
      () async => const StillPhotoResult.cancelled(),
    ));
    await tester.pumpAndSettle();

    await fillRequired(tester);
    await tapText(tester, 'حفظ الطابعة');

    final payload = saves.single;
    expect(payload.containsKey('roomOrRole'), isFalse);
    expect(payload.containsKey('placePhotoPath'), isFalse);

    bridge.dispose();
  });
}
