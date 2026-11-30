import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

void main() {
  group('PrinterSummaryVm credentials (Phase 2c)', () {
    test('defaults to no credentials', () {
      final vm = PrinterSummaryVm.fromMap(const {'id': 'p1'});
      expect(vm.authRequired, isFalse);
      expect(vm.hasSavedCredentials, isFalse);
      expect(vm.authUser, '');
    });

    test('parses saved-credentials flags without any password field', () {
      final vm = PrinterSummaryVm.fromMap(const {
        'id': 'p1',
        'authRequired': true,
        'hasSavedCredentials': true,
        'authUser': 'admin',
      });
      expect(vm.authRequired, isTrue);
      expect(vm.hasSavedCredentials, isTrue);
      expect(vm.authUser, 'admin');
    });
  });
}
