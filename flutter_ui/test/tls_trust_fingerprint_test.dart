import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/tls_pin_status.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_strings.dart';

/// A self-signed printer could not be pinned at all, and this file is the proof that it can.
///
/// The card always handed the fingerprint it showed to its `trust` callback (tls_pin_test.dart proves
/// that half). The bridge then threw it away: `_tlsPinCall` sent `{'printerId': printerId}` and nothing
/// else, the host answered FINGERPRINT_REQUIRED to every tap because it refuses a blank fingerprint, and
/// there was no other route in the app to pin a certificate. So the trust button never worked, and the
/// engine kept refusing the print with TLS_PIN_REQUIRED_FOR_PRINT.
///
/// Three tests: the fingerprint reaches the wire on the trust call, it is not invented onto the other
/// two TLS ops, and a host that refuses it is never shown to the user as a trusted certificate.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Future<Map<String, dynamic>?> _loadNothing() async => null;

Widget _host(Widget child) => MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: child)),
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  Future<List<MethodCall>> record([Map<String, dynamic>? answer]) async {
    final sent = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      sent.add(call);
      return answer ?? <String, dynamic>{'ok': true, 'state': 'PINNED_MATCH'};
    });
    return sent;
  }

  test('the trust call carries the fingerprint the user was shown', () async {
    final sent = await record();
    final b = TolbaBridge();
    final r = await b.trustPrinterTlsCertificate('p1', 'AB:CD:EF');
    expect(sent.single.method, 'trustPrinterTlsCertificate');
    expect(sent.single.arguments, {'printerId': 'p1', 'fingerprint': 'AB:CD:EF'});
    expect(r?['ok'], true);
    b.dispose();
  });

  test('an empty fingerprint is still sent, so the host is the one that refuses it', () async {
    final sent = await record({'ok': false, 'error': 'FINGERPRINT_REQUIRED'});
    final b = TolbaBridge();
    final r = await b.trustPrinterTlsCertificate('p1', '');
    // Never dropped on the way out: the refusal has to come from the host, in the host's own code,
    // rather than from a bridge that quietly decided a pin had happened.
    expect((sent.single.arguments as Map)['fingerprint'], '');
    expect(r?['ok'], false);
    expect(r?['error'], 'FINGERPRINT_REQUIRED');
    b.dispose();
  });

  test('the status and clear ops send no fingerprint at all', () async {
    final sent = await record();
    final b = TolbaBridge();
    await b.getTlsPinStatus('p1');
    await b.clearPrinterTlsPin('p1');
    expect(sent.map((c) => c.method), ['getTlsPinStatus', 'clearPrinterTlsPin']);
    for (final c in sent) {
      expect((c.arguments as Map).containsKey('fingerprint'), isFalse,
          reason: '${c.method} takes the printer id alone; a value it does not read is the defect');
    }
    b.dispose();
  });

  testWidgets('a host that refuses the fingerprint is never shown as a trusted certificate',
      (tester) async {
    final seen = <String>[];
    await tester.pumpWidget(_host(TlsPinCard(
      load: _loadNothing,
      trust: (fingerprint) async {
        seen.add(fingerprint);
        return {'ok': false, 'error': 'FINGERPRINT_REQUIRED'};
      },
      clear: _loadNothing,
      initialStatus: const TlsPinStatusVm(
        state: TlsPinState.notPinned,
        host: '10.0.0.5',
        port: 631,
        presentedFingerprint: 'AA:BB:CC:DD',
      ),
    )));
    await tester.pumpAndSettle();

    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('tls-trust-confirm')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tls-trust-confirm')));
    await tester.pumpAndSettle();

    // The fingerprint on screen is the fingerprint on the call, not a blank and not the saved pin.
    expect(seen, <String>['AA:BB:CC:DD']);
    // And a refusal is a refusal: the trusted sentence must not appear for it.
    expect(find.text(tlsPinText('en', 'trusted')), findsNothing,
        reason: 'FINGERPRINT_REQUIRED means nothing was pinned');
  });
}
