import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// 34.1: the label a job row shows for what carried it.
///
/// The local web API sends the network protocol that carried the job, empty when the job went over USB or
/// Bluetooth, with the transport beside it. A blank value must count as absent on both sides, because a blank
/// transport is not a channel and a blank protocol is not a protocol.
void main() {
  group('JobVm protocol label', () {
    test('a job with a network protocol keeps it', () {
      expect(JobVm.fromMap({'protocol': 'IPP', 'transport': 'NETWORK'}).protocol, 'IPP');
      expect(JobVm.fromMap({'protocol': 'RAW', 'transport': 'NETWORK'}).protocol, 'RAW');
    });

    test('an empty protocol falls back to the transport that carried it', () {
      expect(JobVm.fromMap({'protocol': '', 'transport': 'USB'}).protocol, 'USB');
      expect(JobVm.fromMap({'protocol': '', 'transport': 'BLUETOOTH'}).protocol, 'BLUETOOTH');
    });

    test('an empty protocol and an empty transport fall back to auto', () {
      expect(JobVm.fromMap({'protocol': '', 'transport': ''}).protocol, 'auto');
      expect(JobVm.fromMap({'protocol': '   ', 'transport': '  '}).protocol, 'auto');
    });

    test('neither key present falls back to auto', () {
      expect(JobVm.fromMap(const <dynamic, dynamic>{}).protocol, 'auto');
    });
  });
}
