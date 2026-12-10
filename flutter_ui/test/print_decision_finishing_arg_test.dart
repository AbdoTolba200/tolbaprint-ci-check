import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// 34.11: the finishing has to reach the decision engine, not only the submit payload.
///
/// The host reads the argument into JobNeeds on both decision methods. The Dart side never sent it,
/// so on the confirm sheet the engine could not see that the job asks for a finishing at all, and its
/// refusal for a printer that listed other finishings could never fire there.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  Map<String, dynamic> reply() => <String, dynamic>{
        'ok': true,
        'chosenPrinterId': 'p1',
        'chosenPrinterName': 'P1',
        'trayId': '',
        'trayName': '',
        'explanation': <String>[],
        'warnings': <dynamic>[],
        'eligible': <dynamic>[],
        'rejected': <dynamic>[],
        'snapshotFacts': <String>[],
      };

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return reply();
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('the finishing the sheet holds travels on both decision calls', () async {
    // Dispose in the body, not in a teardown: the binding checks for pending timers before teardowns
    // run (see the note on TolbaBridge).
    final bridge = TolbaBridge();
    try {
      await bridge.explainPrintDecision(pages: 'All', copies: 1, finishing: 'staple');
      expect(calls.last.method, 'explainPrintDecision');
      expect((calls.last.arguments as Map)['finishing'], 'staple');

      await bridge.revalidatePrintDecision(printerId: 'p1', finishing: 'staple');
      expect(calls.last.method, 'revalidatePrintDecision');
      expect((calls.last.arguments as Map)['finishing'], 'staple');
    } finally {
      bridge.dispose();
    }
  });

  test('a sheet that names no finishing sends no finishing key', () async {
    final bridge = TolbaBridge();
    try {
      await bridge.explainPrintDecision(pages: 'All', copies: 1);
      expect((calls.last.arguments as Map).containsKey('finishing'), isFalse,
          reason: 'nobody chose a finishing: the key is absent, not empty');

      await bridge.explainPrintDecision(pages: 'All', copies: 1, finishing: '   ');
      expect((calls.last.arguments as Map).containsKey('finishing'), isFalse,
          reason: 'a blank choice is nobody choosing, not a finishing named ""');
    } finally {
      bridge.dispose();
    }
  });
}
