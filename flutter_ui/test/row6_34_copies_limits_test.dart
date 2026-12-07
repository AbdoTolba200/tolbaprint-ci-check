import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// 6.34: the copies minimum and maximum, when the printer reported them.
///
/// The field used to clamp to the app's own 1..999 whatever the printer said, so a printer that
/// reported 1-5 accepted 9 in the setup step and the job was refused at send - after the user had
/// chosen paper, quality and everything else. These tests pin the rule the screen applies and the
/// payload keys it reads the range from. The Kotlin half that fills those two keys is handed over
/// separately (the setup payload in FlutterFrontendActivity); until it lands both bounds are null
/// and the behaviour is exactly what it was, which is why nothing here is red in the meantime.
void main() {
  group('the reported range bounds the field', () {
    test('a value above the reported maximum is pulled to it', () {
      expect(clampCopies(9, 1, 5), 5);
      expect(clampCopies(6, 1, 5), 5);
    });

    test('a value inside the reported range is kept as typed', () {
      expect(clampCopies(3, 1, 5), 3);
      expect(clampCopies(1, 1, 5), 1);
      expect(clampCopies(5, 1, 5), 5);
    });

    test('a value below the reported minimum is pulled to it', () {
      expect(clampCopies(0, 2, 5), 2);
      expect(clampCopies(1, 2, 5), 2);
    });

    test('only one end reported leaves the other end at the app default', () {
      expect(clampCopies(9, null, 5), 5);
      expect(clampCopies(9, 2, null), 9);
      expect(clampCopies(0, 2, null), 2);
    });

    test('a printer that reported nothing keeps the app range, because silence is not a refusal', () {
      expect(clampCopies(9, null, null), 9);
      expect(clampCopies(0, null, null), 1);
      expect(clampCopies(5000, null, null), 999);
    });

    test('a contradicted range collapses to its minimum instead of inverting', () {
      expect(clampCopies(9, 5, 2), 5);
      expect(clampCopies(1, 5, 2), 5);
    });
  });

  group('the payload carries the range', () {
    test('both bounds are read when the host sends them', () {
      final vm = PrintSetupVm.fromMap(<dynamic, dynamic>{'copiesMin': 1, 'copiesMax': 5});
      expect(vm.copiesMin, 1);
      expect(vm.copiesMax, 5);
    });

    test('a bound the host did not send stays null', () {
      final vm = PrintSetupVm.fromMap(<dynamic, dynamic>{});
      expect(vm.copiesMin, isNull);
      expect(vm.copiesMax, isNull);
    });

    test('a bound that is not a positive whole number is dropped, not guessed at', () {
      final vm = PrintSetupVm.fromMap(<dynamic, dynamic>{'copiesMin': 0, 'copiesMax': -3});
      expect(vm.copiesMin, isNull);
      expect(vm.copiesMax, isNull);
      final junk = PrintSetupVm.fromMap(<dynamic, dynamic>{'copiesMin': 'five', 'copiesMax': '7'});
      expect(junk.copiesMin, isNull);
      expect(junk.copiesMax, 7);
    });
  });
}
