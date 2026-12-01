import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_readiness.dart';

void main() {
  test('classifies password, uncertain and other failures', () {
    expect(
        PrintReadiness.failureKind('Printer requires a username and password (HTTP 401).'),
        JobFailureKind.auth);
    expect(PrintReadiness.failureKind('outcome uncertain after write'), JobFailureKind.uncertain);
    expect(PrintReadiness.failureKind('نتيجة إرسال LPD غير مؤكدة'), JobFailureKind.uncertain);
    expect(PrintReadiness.failureKind('Connection refused'), JobFailureKind.other);
  });

  test('hints exist only for actionable kinds', () {
    expect(PrintReadiness.failureHint(JobFailureKind.other, 'ar'), isEmpty);
    expect(PrintReadiness.failureHint(JobFailureKind.auth, 'en'), isNotEmpty);
    expect(PrintReadiness.failureHint(JobFailureKind.uncertain, 'ar'), isNotEmpty);
  });
}
