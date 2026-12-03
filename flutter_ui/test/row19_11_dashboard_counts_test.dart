import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';

PrinterSummaryVm _p(String id, String state) => PrinterSummaryVm.fromMap({'id': id, 'onlineState': state});

void main() {
  test('Row19_11PrinterNeverReadIsUnknownNotUnavailable', () {
    final s = computeDashboardStats([_p('a', 'ONLINE'), _p('b', 'OFFLINE'), _p('c', 'unknown'), _p('d', 'UNREACHABLE')], const []);
    expect(s.onlineCount, 1);
    expect(s.unavailableCount, 2);
    expect(s.unknownCount, 1);
    expect(s.onlineCount + s.unavailableCount + s.unknownCount, s.totalPrinters);
  });
}
