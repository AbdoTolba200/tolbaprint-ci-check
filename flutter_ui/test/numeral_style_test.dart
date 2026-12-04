import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';

void main() {
  test('row 72: digits convert both ways, other text is untouched', () {
    expect(applyNumerals('Page 3 of 10', NumeralStyle.hindi), 'Page ٣ of ١٠');
    expect(applyNumerals('صفحة ٣ من ١٠', NumeralStyle.western), 'صفحة 3 من 10');
    expect(applyNumerals('0123456789', NumeralStyle.hindi), '٠١٢٣٤٥٦٧٨٩');
    expect(applyNumerals('', NumeralStyle.hindi), '');
  });

  test('row 72: one date, time and count format in both styles', () {
    final d = DateTime(2026, 12, 4, 9, 5);
    expect(formatDate(d, NumeralStyle.western), '2026/12/04');
    expect(formatDate(d, NumeralStyle.hindi), '٢٠٢٦/١٢/٠٤');
    expect(formatTime(d, NumeralStyle.western), '09:05');
    expect(formatTime(d, NumeralStyle.hindi), '٠٩:٠٥');
    expect(formatCount(1234567, NumeralStyle.western), '1,234,567');
    expect(formatCount(-1200, NumeralStyle.hindi), '-١,٢٠٠');
    expect(formatCount(12, NumeralStyle.western), '12');
  });

  test('row 72: the choice is saved, and a failed save is rolled back',
      () async {
    final saved = <NumeralStyle>[];
    final p = NumeralPreference(save: (s) async => saved.add(s));
    expect(await p.choose(NumeralStyle.hindi), isTrue);
    expect(p.value, NumeralStyle.hindi);
    expect(saved, [NumeralStyle.hindi]);
    final bad = NumeralPreference(save: (s) async => throw StateError('disk'));
    expect(await bad.choose(NumeralStyle.hindi), isFalse);
    expect(bad.value, NumeralStyle.western);
  });
}
