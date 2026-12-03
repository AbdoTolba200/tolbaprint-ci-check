import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_service_nfc.dart';

void main() {
  nfcPrefillTests();
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  void mock(Future<Object?> Function(MethodCall) h) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, h);
  }

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('Row3_1ListPrintServicesParsesAdvertisesFlag', () async {
    mock((c) async {
      expect(c.method, 'listPrintServices');
      return [
        {'id': 'a/b', 'name': 'Vendor', 'packageName': 'a', 'advertisesAddPrinters': true, 'isSelf': false},
        {'id': 'c/d', 'name': 'TolbaPrint', 'packageName': 'c', 'advertisesAddPrinters': false, 'isSelf': true},
      ];
    });
    final list = await TolbaBridge().listPrintServices();
    expect(list.length, 2);
    expect(list.first.advertisesAddPrinters, isTrue);
    expect(list.last.isSelf, isTrue);
  });

  test('Row3_1ListPrintServicesIsEmptyWhenBridgeFails', () async {
    mock((c) async => throw PlatformException(code: 'x'));
    expect(await TolbaBridge().listPrintServices(), isEmpty);
  });

  test('Row3_1OpenAddPrintersReportsNotOpenedWithReason', () async {
    mock((c) async => {'opened': false, 'reason': 'NO_ADD_PRINTERS_SCREEN'});
    final r = await TolbaBridge().openPrintServiceAddPrinters('a');
    expect(r.opened, isFalse);
    expect(r.reason, 'NO_ADD_PRINTERS_SCREEN');
  });

  test('Row3_1OpenAddPrintersNeverClaimsOpenedOnFailure', () async {
    mock((c) async => throw PlatformException(code: 'x'));
    final r = await TolbaBridge().openPrintServiceAddPrinters('a');
    expect(r.opened, isFalse);
    expect((await TolbaBridge().openPrintServiceAddPrinters(' ')).opened, isFalse);
  });

  test('Row3_1NfcStatusCodesMapAndUnknownIsUnavailable', () async {
    expect(nfcListenStatusFromCode('LISTENING'), NfcListenStatus.listening);
    expect(nfcListenStatusFromCode('NO_NFC_HARDWARE'), NfcListenStatus.noHardware);
    expect(nfcListenStatusFromCode('NFC_DISABLED'), NfcListenStatus.disabled);
    expect(nfcListenStatusFromCode('something'), NfcListenStatus.unavailable);
    mock((c) async => {'status': 'NFC_DISABLED'});
    expect(await TolbaBridge().startNfcTagListening(), NfcListenStatus.disabled);
  });

  test('Row3_1NfcTagHandsFirstUriElseTextToDiscovery', () {
    expect(
      const NfcTagVm(uri: 'http://10.0.0.5', text: 'x', mimeType: '', recordsJson: '[]').discoveryTarget,
      'http://10.0.0.5',
    );
    expect(
      const NfcTagVm(uri: '', text: ' طابعة ', mimeType: '', recordsJson: '[]').discoveryTarget,
      'طابعة',
    );
    expect(
      const NfcTagVm(uri: '', text: '', mimeType: 'a/b', recordsJson: '[]').discoveryTarget,
      '',
    );
  });
}

void nfcPrefillTests() {
  test('Row3_1NfcTargetGivesHostAndPortOnlyWhenWritten', () {
    expect(nfcHostPort('ipp://10.0.0.5:631/ipp/print')!.host, '10.0.0.5');
    expect(nfcHostPort('ipp://10.0.0.5:631/ipp/print')!.port, 631);
    expect(nfcHostPort('192.168.1.9')!.port, isNull);
    expect(nfcHostPort('   '), isNull);
  });
}
