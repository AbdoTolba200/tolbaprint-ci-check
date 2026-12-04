import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

void main() {
  test('row 29: the engine note reaches the printer summary', () {
    final p = PrinterSummaryVm.fromMap({'id': 'p1', 'notes': 'بجوار المصعد'});
    expect(p.notes, 'بجوار المصعد');
  });

  test('row 29: no note key means an empty note, not "null"', () {
    expect(PrinterSummaryVm.fromMap({'id': 'p1'}).notes, '');
  });
}
