import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// 50.36: the queue row for a job the person held, rendered by the real widget with the app's real
/// Cairo fonts, before and after.
///
/// "Before" is the state the old code produced: the hold reason was the translated sentence itself
/// (`qsText(lang,'holdByUser')`), stored by the host and handed back to whichever language the reader
/// had on screen. So an English reader saw an Arabic sentence after the English label, and an Arabic
/// reader saw the English one. "After" is a code, `HELD_BY_USER`, and the line words it once in the
/// reader's language.
///
/// The images are written only when ROW50_36_GOLDENS=1:
///   ROW50_36_GOLDENS=1 flutter test --update-goldens test/row50_36_queue_held_render_test.dart
const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
final bool _enabled = Platform.environment['ROW50_36_GOLDENS'] == '1';

Future<void> _loadFonts() async {
  final loader = FontLoader('Cairo');
  for (final name in const ['Cairo-Regular.ttf', 'Cairo-Medium.ttf', 'Cairo-SemiBold.ttf']) {
    final bytes = File('assets/fonts/$name').readAsBytesSync();
    loader.addFont(Future.value(ByteData.view(bytes.buffer)));
  }
  await loader.load();
}

Map<String, Object?> _heldRow(String reason) => {
      'jobId': 'j1',
      'printerId': 'p1',
      'printerName': 'Office',
      'state': 'QUEUED',
      'estimateConfidence': 'UNKNOWN',
      'heldByUser': true,
      'heldReason': reason,
    };

Future<void> _pump(WidgetTester t, String lang, String reason) async {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      _ch, (c) async => c.method == 'getQueueRows' ? {'rows': [_heldRow(reason)]} : null);
  t.view.physicalSize = const Size(430, 240);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    theme: ThemeData(fontFamily: 'Cairo'),
    home: Scaffold(body: SingleChildScrollView(child: QueuePanel(key: UniqueKey(), bridge: TolbaBridge(), lang: lang))),
  ));
  await t.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('the held row is rendered in both languages, before and after', (t) async {
    // The real Cairo faces are loaded only for the images. A plain run renders with the test font,
    // which is enough for the assertion and keeps font loading (and its relayout frame) out of CI.
    if (_enabled) await _loadFonts();

    // After: the code the panel now sends, worded by the row in the reader's language.
    await _pump(t, 'en', queueHoldReasonUser);
    expect(find.byKey(const ValueKey('queue-held-j1')), findsOneWidget);
    if (_enabled) await expectLater(find.byType(QueuePanel), matchesGoldenFile('goldens/row50_36/held_en_after.png'));

    await _pump(t, 'ar', queueHoldReasonUser);
    if (_enabled) await expectLater(find.byType(QueuePanel), matchesGoldenFile('goldens/row50_36/held_ar_after.png'));

    // Before: the sentence the old code stored, seen by a reader in the other language.
    await _pump(t, 'en', 'أوقفتها بنفسك');
    if (_enabled) await expectLater(find.byType(QueuePanel), matchesGoldenFile('goldens/row50_36/held_en_before.png'));

    await _pump(t, 'ar', 'Held by you');
    if (_enabled) await expectLater(find.byType(QueuePanel), matchesGoldenFile('goldens/row50_36/held_ar_before.png'));
  });
}
