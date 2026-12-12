import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

/// Row 51.24: the correction picker offered a list of labels copied into Dart, and the host refuses a
/// label it does not know. Two copies of one rule, and the copy that ships was the one that could be
/// wrong: a label the host had stopped accepting was still offered, and the correction came back
/// refused with nothing on screen to say why.
///
/// The host now sends `validLabels` with the classification rows, and the picker offers exactly that
/// list. The built-in list survives only as the fallback for a host that sends none, which is why the
/// negative cases below matter as much as the positive one: a merge, or a fallback that wins over the
/// host, would put the refused label back on screen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  void reply(Object? payload) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getDeviceClassifications') return payload;
      return null;
    });
  }

  group('the picker offers the host\'s labels', () {
    test('a host that sends its list is read, in its order, with blanks dropped', () async {
      reply(<String, dynamic>{
        'devices': const <dynamic>[],
        'count': 0,
        'validLabels': <dynamic>['طابعة مؤكدة', 'جهاز محتمل', '', '  ', 'ليست طابعة'],
      });
      expect(await TolbaBridge().getCorrectionLabels(),
          <String>['طابعة مؤكدة', 'جهاز محتمل', 'ليست طابعة']);
    });

    test('an older host that sends no list reads as empty, not as "no label is valid"', () async {
      reply(<String, dynamic>{'devices': const <dynamic>[], 'count': 0});
      expect(await TolbaBridge().getCorrectionLabels(), isEmpty);
      reply(const <dynamic>[]);
      expect(await TolbaBridge().getCorrectionLabels(), isEmpty);
    });

    test('the host list is used as sent, never merged with the built-in one', () {
      const hostOnly = <String>['طابعة مؤكدة', 'ليست طابعة'];
      expect(correctionChoicesFor(hostOnly), hostOnly);
      // The negative that keeps the refused labels off the screen: two labels means two options,
      // not two plus the three the built-in list would have added back.
      expect(correctionChoicesFor(hostOnly).length, 2);
      for (final builtInOnly in <String>['جهاز محتمل', 'جهاز غير معروف']) {
        expect(correctionChoicesFor(hostOnly), isNot(contains(builtInOnly)));
      }
    });

    test('a host that sends nothing falls back to the built-in list', () {
      expect(correctionChoicesFor(const <String>[]), correctionLabelChoices);
      expect(correctionChoicesFor(const <String>[]), isNotEmpty);
    });
  });
}
