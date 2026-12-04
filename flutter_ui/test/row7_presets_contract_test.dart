import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_presets.dart';

/// Rows 7.3 / 7.4: the three host answers parse with null kept as "unknown / not recorded", never as false or empty.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  void host(Object? Function(MethodCall c) onCall) {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c);
      return onCall(c);
    });
  }

  group('getPrintPresets', () {
    test('applicable null stays null, not false', () {
      final v = PrintPresetsVm.fromMap({
        'capabilitiesKnown': false,
        'customPresetAvailable': true,
        'presets': [
          {'kind': 'NORMAL', 'label': 'Normal', 'settings': {'copies': 1}, 'applicable': null, 'violations': [], 'notApplicableFields': [], 'stampCheck': null},
          {'kind': 'PHOTO', 'label': 'Photo', 'applicable': false, 'violations': [{'field': 'quality', 'reason': 'not supported'}], 'notApplicableFields': ['quality'], 'stampCheck': 'CHANGED'},
          {'kind': 'DUPLEX', 'label': 'Duplex', 'applicable': true, 'stampCheck': 'MATCHES'},
        ],
      });
      expect(v.capabilitiesKnown, isFalse);
      expect(v.presets[0].applicable, isNull);
      expect(v.presets[0].stampCheck, isNull);
      expect(v.presets[1].applicable, isFalse);
      expect(v.presets[1].violations.single.field, 'quality');
      expect(v.presets[1].violations.single.reason, 'not supported');
      expect(v.presets[1].notApplicableFields, ['quality']);
      expect(v.presets[1].stampCheck, 'CHANGED');
      expect(v.presets[2].applicable, isTrue);
      expect(v.presets[2].violations, isEmpty);
    });

    test('a stored preset with no adjustments field is "not reported", an empty list is "nothing adjusted"', () {
      final v = PrintPresetsVm.fromMap({
        'storedPresets': [
          {'name': 'mine', 'settings': {'copies': 2}, 'ok': true, 'adjusted': false, 'adjustments': [], 'stampCheck': 'MATCHES'},
          {'name': 'old', 'ok': true},
          {'name': 'moved', 'ok': true, 'adjusted': true, 'adjustments': [{'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'no duplex unit'}], 'reasons': ['capabilities changed'], 'stampCheck': 'CHANGED'},
          {'name': 'bad', 'ok': false, 'error': 'unreadable'},
        ],
      });
      final s = v.storedPresets;
      expect(s[0].nothingAdjusted, isTrue);
      expect(s[1].adjustments, isNull);
      expect(s[1].nothingAdjusted, isFalse);
      expect(s[1].adjusted, isNull);
      expect(s[1].stampCheck, isNull);
      expect(s[2].adjustments!.single.field, 'duplex');
      expect(s[2].adjustments!.single.from, 'LONG');
      expect(s[2].adjustments!.single.to, 'OFF');
      expect(s[2].adjustments!.single.reason, 'no duplex unit');
      expect(s[2].nothingAdjusted, isFalse);
      expect(s[3].ok, isFalse);
      expect(s[3].error, 'unreadable');
    });

    test('an empty or odd answer parses to no presets, not to a made-up default', () {
      final v = PrintPresetsVm.fromMap(const {});
      expect(v.presets, isEmpty);
      expect(v.storedPresets, isEmpty);
      expect(v.capabilitiesKnown, isFalse);
      expect(v.customPresetAvailable, isFalse);
      expect(v.capabilityStamp, isNull);
    });

    test('the bridge asks with the printer id and returns null when the host cannot answer', () async {
      final b = TolbaBridge();
      addTearDown(b.dispose);
      host((c) => throw MissingPluginException(c.method));
      expect(await b.getPrintPresets('p1'), isNull);
      host((c) => {'capabilitiesKnown': true, 'presets': []});
      final v = await b.getPrintPresets('p1');
      expect(calls.single.method, 'getPrintPresets');
      expect(calls.single.arguments, {'printerId': 'p1'});
      expect(v!.capabilitiesKnown, isTrue);
      expect(await b.getPrintPresets(''), isNull);
    });
  });

  group('validatePrintSettings', () {
    test('ok null is undecided and never allows a send', () {
      final v = SettingsValidationVm.fromMap({'checked': true, 'ok': null, 'printerKnown': false, 'checkedFields': ['copies'], 'notCheckedFields': ['duplex']});
      expect(v.ok, isNull);
      expect(v.allowsSend, isFalse);
      expect(v.printerKnown, isFalse);
      expect(v.notCheckedFields, ['duplex']);
    });

    test('not checked (for example a missing argument) is never ok', () {
      final v = SettingsValidationVm.fromMap({'checked': false, 'ok': true, 'violations': [{'field': 'copies', 'reason': 'MISSING_ARGUMENT'}]});
      expect(v.checked, isFalse);
      expect(v.ok, isNull);
      expect(v.allowsSend, isFalse);
      expect(v.violations.single.reason, 'MISSING_ARGUMENT');
    });

    test('checked and ok allows the send, checked and not ok lists the violations', () {
      expect(SettingsValidationVm.fromMap({'checked': true, 'ok': true, 'printerKnown': true}).allowsSend, isTrue);
      final bad = SettingsValidationVm.fromMap({'checked': true, 'ok': false, 'violations': [{'field': 'copies', 'reason': 'max 99'}]});
      expect(bad.allowsSend, isFalse);
      expect(bad.ok, isFalse);
      expect(bad.violations.single.field, 'copies');
    });

    test('the bridge sends only the arguments it has, and null when the host cannot answer', () async {
      final b = TolbaBridge();
      addTearDown(b.dispose);
      host((c) => throw MissingPluginException(c.method));
      expect(await b.validatePrintSettings('p1', copies: 2), isNull);
      host((c) => {'checked': true, 'ok': true, 'printerKnown': true});
      final v = await b.validatePrintSettings('p1', copies: 3, pagesPerSheet: 2, collate: true);
      expect(calls.single.method, 'validatePrintSettings');
      expect(calls.single.arguments, {'printerId': 'p1', 'copies': 3, 'pagesPerSheet': 2, 'collate': true});
      expect(v!.allowsSend, isTrue);
      host((c) => {'checked': false});
      await b.validatePrintSettings('p1', copies: 1);
      expect(calls.single.arguments, {'printerId': 'p1', 'copies': 1});
    });
  });

  group('getPresetAdjustmentsForJob', () {
    test('recorded false is "not recorded", never "nothing adjusted"', () {
      final v = JobAdjustmentsVm.fromMap({'jobId': 'j1', 'recorded': false, 'adjustments': []});
      expect(v.recorded, isFalse);
      expect(v.nothingAdjusted, isFalse);
    });

    test('recorded true with an empty list is "nothing adjusted"', () {
      final v = JobAdjustmentsVm.fromMap({'jobId': 'j1', 'recorded': true, 'adjustments': []});
      expect(v.recorded, isTrue);
      expect(v.nothingAdjusted, isTrue);
    });

    test('recorded true with a list shows each change', () {
      final v = JobAdjustmentsVm.fromMap({
        'jobId': 'j1',
        'recorded': true,
        'adjustments': [{'field': 'quality', 'from': 'HIGH', 'to': 'NORMAL', 'reason': 'printer has no high quality'}],
      });
      expect(v.nothingAdjusted, isFalse);
      expect(v.adjustments.single.field, 'quality');
      expect(v.adjustments.single.from, 'HIGH');
      expect(v.adjustments.single.to, 'NORMAL');
    });

    test('recorded true but no list at all is read as not recorded', () {
      final v = JobAdjustmentsVm.fromMap({'jobId': 'j1', 'recorded': true});
      expect(v.recorded, isFalse);
      expect(v.nothingAdjusted, isFalse);
    });

    test('the bridge asks with the job id and returns null when the host cannot answer', () async {
      final b = TolbaBridge();
      addTearDown(b.dispose);
      host((c) => throw MissingPluginException(c.method));
      expect(await b.getPresetAdjustmentsForJob('j1'), isNull);
      host((c) => {'jobId': 'j1', 'recorded': true, 'adjustments': []});
      final v = await b.getPresetAdjustmentsForJob('j1');
      expect(calls.single.arguments, {'jobId': 'j1'});
      expect(v!.nothingAdjusted, isTrue);
      expect(await b.getPresetAdjustmentsForJob(''), isNull);
    });
  });
}
