import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/models/first_run.dart';

void main() {
  test('row 63: a new user with no printer goes straight to discovery', () {
    expect(sectionAfterOnboarding(hasSource: false, hasPrinter: false), AppSection.discovery);
  });
  test('row 63: a waiting document goes to its preview first', () {
    expect(sectionAfterOnboarding(hasSource: true, hasPrinter: false), AppSection.preview);
    expect(sectionAfterOnboarding(hasSource: true, hasPrinter: true), AppSection.preview);
  });
  test('row 63: a user who already has printers lands on the dashboard', () {
    expect(sectionAfterOnboarding(hasSource: false, hasPrinter: true), AppSection.dashboard);
  });
}
