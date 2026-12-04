import 'dart:ui';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/a11y_rules.dart';

void main() {
  test('row 73: motion is capped at 250ms and off under reduced motion', () {
    expect(capMotion(const Duration(milliseconds: 650)), const Duration(milliseconds: 250));
    expect(capMotion(const Duration(milliseconds: 120)), const Duration(milliseconds: 120));
    expect(capMotion(const Duration(milliseconds: 120), reduceMotion: true), Duration.zero);
  });
  test('row 75: contrast ratio matches known values', () {
    expect(contrastRatio(const Color(0xFF000000), const Color(0xFFFFFFFF)), closeTo(21, 0.01));
    expect(meetsAA(const Color(0xFF767676), const Color(0xFFFFFFFF)), isTrue);
    expect(meetsAA(const Color(0xFFAAAAAA), const Color(0xFFFFFFFF)), isFalse);
    expect(meetsAA(const Color(0xFFAAAAAA), const Color(0xFFFFFFFF), large: false), isFalse);
  });
  test('row 42: suggestions switch hides them and rolls back on a failed save', () async {
    var fail = false;
    final p = SuggestionsPreference(save: (v) async { if (fail) throw 'x'; });
    expect(p.filter([1, 2]), [1, 2]);
    expect(await p.set(false), isTrue);
    expect(p.filter([1, 2]), isEmpty);
    fail = true;
    expect(await p.set(true), isFalse);
    expect(p.enabled, isFalse);
  });
}
