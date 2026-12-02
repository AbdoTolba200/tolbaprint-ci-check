import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/scan_adjustment.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_strings.dart';

void main() {
  test('nothing is claimed when the host said nothing about the resolution', () {
    expect(ScanAdjustment.fromMap(null), isNull);
    expect(ScanAdjustment.fromMap(const {}), isNull);
    expect(ScanAdjustment.fromMap(const {'ok': true, 'outputPath': '/x.pdf'}), isNull);
    // Junk is ignored rather than coerced into a number to quote.
    expect(ScanAdjustment.fromMap(const {'dpiUsed': '300'}), isNull);
    expect(ScanAdjustment.fromMap(const {'dpiUsed': 0}), isNull);
    expect(ScanAdjustment.fromMap(const {'dpiUsed': 1.5}), isNull);
    expect(ScanAdjustment.fromMap(const {'dpiUsed': -300}), isNull);
  });

  test('a different resolution is reported, the same one is not', () {
    final a = ScanAdjustment.fromMap(const {'dpiUsed': 300, 'adjustedFrom': 600})!;
    expect(a.dpiUsed, 300);
    expect(a.adjustedFrom, 600);
    expect(a.usedDifferentDpi(600), isTrue);
    // The engine's own "from" wins over what the screen remembers asking for.
    expect(a.usedDifferentDpi(300), isTrue);

    final same = ScanAdjustment.fromMap(const {'dpiUsed': 300})!;
    expect(same.usedDifferentDpi(300), isFalse);
    expect(same.usedDifferentDpi(600), isTrue, reason: 'the screen asked for 600 and got 300');
  });

  test('a suggestion alone is kept, and announces no adjustment', () {
    final s = ScanAdjustment.fromMap(const {'suggestedDpi': 200})!;
    expect(s.suggestedDpi, 200);
    expect(s.dpiUsed, isNull);
    expect(s.usedDifferentDpi(600), isFalse);
  });

  test('only the engine key names are read', () {
    // A renamed key must show up as "nothing said", never as a guess.
    expect(ScanAdjustment.fromMap(const {'dpi_used': 150}), isNull);
    expect(ScanAdjustment.fromMap(const {'usedDpi': 150}), isNull);
    expect(ScanAdjustment.fromMap(const {'suggested_dpi': 200}), isNull);
    expect(ScanAdjustment.fromMap(const {'dpiUsed': 0}), isNull,
        reason: 'the engine sends 0 when nothing was planned');
    final a = ScanAdjustment.fromMap(const {'dpiUsed': 300, 'adjustedFrom': 600, 'suggestedDpi': 200})!;
    expect([a.dpiUsed, a.adjustedFrom, a.suggestedDpi], [300, 600, 200]);
  });

  test('the lines carry both numbers and exist in both languages', () {
    for (final k in const ['dpiAdjusted', 'dpiSuggested', 'refDpiSuggested']) {
      expect(scanKeyHasBothLanguages(k), isTrue, reason: k);
    }
    expect(scanDpiAdjustedText('en', 300, 600), contains('300'));
    expect(scanDpiAdjustedText('en', 300, 600), contains('600'));
    expect(scanDpiAdjustedText('en', 300, 600), isNot(contains('{')));
    expect(scanDpiAdjustedText('ar', 300, 600), contains('300'));
    expect(scanDpiAdjustedText('ar', 300, 600), isNot(contains('{')));
    expect(scanDpiSuggestedText('en', 200), contains('200'));
    expect(scanDpiSuggestedText('ar', 200), contains('200'));
    expect(scanDpiRefusalSuggested('en', 200), contains('Nothing was scanned'));
    expect(scanDpiRefusalSuggested('en', 200), contains('200'));
    expect(scanDpiRefusalSuggested('ar', 200), contains('لم يبدأ المسح'));
  });
}
