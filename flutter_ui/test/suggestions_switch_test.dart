// Row 50.42: the suggestions switch has to be worth something. It was stored
// and drawn but never read, so turning it off changed nothing and the setup
// screen still applied a pre-selected plan. The switch is now enforced in one
// place - the bridge's suggestion call - and the answer it gives when the
// setting is off is distinguishable from a host that simply had nothing, so a
// caller cannot mistake the two.
//
// State: written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped).

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final calls = <MethodCall>[];
  bool suggestionsOn = true;
  Map<String, dynamic>? hostSuggestion;

  setUp(() {
    calls.clear();
    suggestionsOn = true;
    hostSuggestion = <String, dynamic>{
      'ok': true,
      'values': <String, dynamic>{'paperSize': 'a4'},
      'reason': 'history',
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': const <dynamic>[],
            'jobs': const <dynamic>[],
            'preview': const <String, dynamic>{},
            'settings': <String, dynamic>{'suggestionsEnabled': suggestionsOn},
          };
        case 'getNumeralStyle':
          return <String, dynamic>{'ok': true, 'numeralStyle': 'western'};
        case 'suggestSettings':
          return hostSuggestion;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  int hostAsks() =>
      calls.where((c) => c.method == 'suggestSettings').toList(growable: false).length;

  Future<TolbaBridge> boot(WidgetTester t) async {
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  testWidgets('switched off: the host is never asked and the answer says why',
      (t) async {
    suggestionsOn = false;
    final bridge = await boot(t);

    final s = await bridge.suggestPrintSettings('p1');

    expect(s.disabled, isTrue, reason: 'the caller must be told it is off');
    expect(s.hasValues, isFalse);
    expect(hostAsks(), 0,
        reason: 'switched off means the host is not asked at all');
    bridge.dispose();
  });

  testWidgets('switched on: the host is asked and the suggestion comes through',
      (t) async {
    final bridge = await boot(t);

    final s = await bridge.suggestPrintSettings('p1');

    expect(s.disabled, isFalse);
    expect(hostAsks(), 1);
    expect(s.hasValues, isTrue);
    expect(s.values['paperSize'], 'a4');
    bridge.dispose();
  });

  testWidgets('off is not the same answer as nothing to suggest', (t) async {
    final bridge = await boot(t);

    // On, but the host has nothing: that is "none", not "disabled".
    hostSuggestion = null;
    final none = await bridge.suggestPrintSettings('p1');
    expect(none.disabled, isFalse,
        reason: 'a quiet host is not the user switching the feature off');
    expect(none.hasValues, isFalse);
    expect(hostAsks(), 1);

    // Now the user switches it off: same emptiness, different answer.
    suggestionsOn = false;
    final bridge2 = await boot(t);
    final off = await bridge2.suggestPrintSettings('p1');
    expect(off.disabled, isTrue);
    expect(off.hasValues, isFalse);
    expect(hostAsks(), 1, reason: 'still only the one ask, from before the switch');
    bridge.dispose();
    bridge2.dispose();
  });
}
