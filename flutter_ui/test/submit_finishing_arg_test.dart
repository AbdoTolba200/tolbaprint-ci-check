import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// 34.11: the app-side transport of a finishing. The engine has an integration test that asserts the
/// `finishings` attribute on the wire (native/printer_core/tests/ipp_finishings_wire.rs); that file
/// says in its own header that the app-side transport is a Kotlin row and is not claimed there, so
/// this is where the claim is made: the sheet's choice leaves the app on `submitPrintPlan`.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  test('a chosen finishing travels on submitPrintPlan and an unchosen one is absent', () async {
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return <String, dynamic>{'submitted': true};
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    final bridge = TolbaBridge();

    Future<Map<String, dynamic>> submit({String? finishing}) => bridge.submitPrintPlan(
          printerId: 'printer-1',
          copies: 1,
          protocol: 'AUTO',
          orientation: 'PORTRAIT',
          paperSource: 'AUTO',
          colorMode: 'AUTO',
          duplexMode: 'SIMPLEX',
          scalingMode: '',
          mediaType: 'Auto',
          pageRange: 'All',
          finishing: finishing,
        );

    // The bridge ticks after every submit, and the tick calls getPrinters with no arguments, so the
    // last call is not the submit. Pick the submit by name instead of by position.
    MethodCall submitCall() => calls.lastWhere((call) => call.method == 'submitPrintPlan');

    await submit(finishing: 'staple');
    final chosen = submitCall().arguments as Map;
    expect(chosen['finishing'], 'staple',
        reason: 'the finishing the person chose has to leave the app with the job');

    await submit(finishing: null);
    final unchosen = submitCall().arguments as Map;
    expect(unchosen.containsKey('finishing'), isFalse,
        reason: 'nobody chose a finishing: the key is absent, not empty');

    await submit(finishing: '   ');
    final blank = submitCall().arguments as Map;
    expect(blank.containsKey('finishing'), isFalse,
        reason: 'a blank choice is nobody choosing, not a finishing named ""');
  });
}
