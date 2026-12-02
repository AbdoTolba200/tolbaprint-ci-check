import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

void main() {
  const keys = [
    'costTitle',
    'costHint',
    'costCurrency',
    'costPaper',
    'costPage',
    'costColor',
    'costToner',
  ];

  test('cost section strings exist in Arabic and English', () {
    for (final k in keys) {
      expect(sc('ar', k), isNotEmpty, reason: 'ar $k');
      expect(sc('en', k), isNotEmpty, reason: 'en $k');
      expect(sc('en', k), isNot(sc('ar', k)), reason: 'en differs from ar: $k');
    }
  });

  test('unknown language falls back to Arabic', () {
    expect(sc('fr', 'costTitle'), sc('ar', 'costTitle'));
  });
}
