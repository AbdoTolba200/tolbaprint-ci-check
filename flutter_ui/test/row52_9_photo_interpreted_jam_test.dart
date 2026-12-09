import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/still_photo.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_flow_screen.dart';

/// Row 52.9: the witness the row was missing.
///
/// A clear photo of a jam message comes back as that jam, with the steps that
/// fix it; a message the maker's table does not carry comes back as its own
/// text and nothing else. Driven from the screen that takes the photo -
/// capture, crop, the on-device read with a confidence, then the panel - so the
/// interpretation is exercised through the path that produces it rather than by
/// handing the panel a string.
///
/// It deliberately asserts nothing about how a user reaches that screen: the
/// row's route belongs to the rows that own the route.
///
/// Assertions on the steps are structural, because the text lives in a
/// generated table: four steps drawn in order, and the stop condition drawn as
/// its own instruction rather than as a fifth step. A regeneration that changes
/// the wording changes nothing here; a change that turns "stop and call
/// service" into step 5 turns this red.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) => TestDefaultBinaryMessengerBinding
    .instance.defaultBinaryMessenger
    .setMockMethodCallHandler(_channel, h);

/// Photographs, crops and reads, answering the read with [read]. The photo file
/// does not have to exist: the still header has its own failure line for a file
/// it cannot draw, and that is not what this test is about.
Future<void> _photographAndRead(WidgetTester t, Map<String, Object?> read) async {
  _host((c) async {
    if (c.method == 'captureStillPhoto') {
      return {'ok': true, 'path': '/no/such/shot.jpg', 'width': 400, 'height': 300, 'byteSize': 5};
    }
    return read;
  });
  t.view.physicalSize = const Size(900, 2400);
  t.view.devicePixelRatio = 1.0;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    home: CameraErrorFlowScreen(
      bridge: TolbaBridge(),
      lang: 'en',
      cropper: ({required String srcPath, required CropRect crop}) async =>
          const CroppedStill(path: '/c/shot-screen.png', width: 10, height: 10),
    ),
  ));
  await t.pumpAndSettle();
  await t.tap(find.byKey(const Key('cropper.useArea')));
  await t.pumpAndSettle();
}

Map<String, Object?> _read(String text, double confidence) => {
      'ok': true,
      'outcome': 'read',
      'text': text,
      'lines': [
        {'text': text, 'confidence': confidence},
      ],
    };

/// The label drawn under a key, whether the key sits on the Text itself or on
/// a wrapper around it.
String _textUnder(WidgetTester t, Finder f) {
  final inside = find.descendant(of: f, matching: find.byType(Text));
  return t.widget<Text>(inside.evaluate().isEmpty ? f : inside.first).data!;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  testWidgets('a clear photo of a jam is read as that jam, with the steps that fix it', (t) async {
    await _photographAndRead(t, _read('Paper jam in the document feeder', 0.9));

    // Interpreted, not merely displayed: the panel shows the read beside what
    // the table says it means.
    expect(find.byKey(const Key('faultRead.beside')), findsOneWidget,
        reason: 'the jam is interpreted, not shown as raw text alone');
    expect(_textUnder(t, find.byKey(const Key('faultRead.raw'))),
        'Paper jam in the document feeder');
    expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);

    // Four steps, numbered in the order they must be done.
    final steps = <String>[];
    for (var i = 0; i < 4; i++) {
      final f = find.byKey(Key('faultRead.step.$i'));
      expect(f, findsOneWidget, reason: 'step $i is drawn');
      final text = _textUnder(t, f);
      expect(text, startsWith('${i + 1}. '), reason: 'step $i is numbered in order');
      steps.add(text);
    }
    expect(steps.toSet().length, 4, reason: 'four distinct instructions, not one line four times');
    expect(find.byKey(const Key('faultRead.step.4')), findsNothing,
        reason: 'a fifth step would be the stop condition pretending to be an action');

    // The stop condition is its own instruction, drawn apart from the steps.
    final stop = find.byKey(const Key('faultRead.stopCondition'));
    expect(stop, findsOneWidget, reason: 'the stop condition reaches the user');
    final stopText = _textUnder(t, stop);
    expect(stopText, isNot(matches(RegExp(r'^\d+\.\s'))), reason: 'it is not numbered');
    expect(steps.any((s) => s.contains(stopText)), isFalse,
        reason: 'the stop condition is not also one of the steps');

    // Nothing here is a guess about text the table did not carry.
    expect(find.byKey(const Key('faultRead.unknown')), findsNothing);
  });

  testWidgets('a message the table does not carry is shown as its own text, with no steps and no explanation',
      (t) async {
    await _photographAndRead(t, _read('zzq 77 13.99', 0.9));

    expect(_textUnder(t, find.byKey(const Key('faultRead.raw'))), 'zzq 77 13.99');
    expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget,
        reason: 'the user is told the app has no entry for it');

    for (final k in [
      'faultRead.explanation',
      'faultRead.nextStep',
      'faultRead.step.0',
      'faultRead.stopCondition',
      'faultRead.diagnostic',
    ]) {
      expect(find.byKey(Key(k)), findsNothing, reason: '$k is invented from nothing');
    }
  });
}
