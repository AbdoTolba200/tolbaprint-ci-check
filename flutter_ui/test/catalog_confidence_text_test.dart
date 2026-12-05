import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// A percentage is a measurement. When the host recorded no score, the screen has to say so in words instead of
/// printing "0%", and a row nothing matched must not borrow the name of a match type it never had.
void main() {
  test('a score nobody recorded is a word, not a percentage', () {
    expect(catalogConfidenceText(0), 'Not scored');
    expect(catalogConfidenceText(0.92), '92%');
    expect(catalogConfidenceText(0.955), '96%');
  });

  test('the visual match row drops the percentage when there is no score', () {
    expect(catalogVisualMatchText('unresolved', 0), 'unresolved');
    expect(catalogVisualMatchText('exact_model', 0.96), 'exact_model (96%)');
  });

  test('a host that sent no catalog confidence is unknown, not 55 percent', () {
    final vm = PrinterSummaryVm.fromMap({'id': 'p1'});
    expect(vm.catalogMatchConfidence, 0);
    expect(vm.catalogMatchType, 'unresolved');
  });
}
