import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';

/// The language the app speaks, in the order that was decided: a stored language wins, then the
/// phone's own language, then Arabic last. Four cases, one each, and nothing else.
void main() {
  test('a fresh install on an en-US phone draws English', () {
    expect(resolveAppLocale('', const Locale('en', 'US')).languageCode, 'en');
  });

  test('a fresh install on an ar-EG phone draws Arabic from the first frame', () {
    expect(resolveAppLocale('', const Locale('ar', 'EG')).languageCode, 'ar');
  });

  test('a fresh install on a phone speaking a language the app does not have draws Arabic', () {
    expect(resolveAppLocale('', const Locale('fr', 'FR')).languageCode, 'ar');
  });

  test("a stored 'en' beats an ar-EG phone, now and after the phone changes again", () {
    expect(resolveAppLocale('en', const Locale('ar', 'EG')).languageCode, 'en');
    expect(resolveAppLocale('en', const Locale('fr', 'FR')).languageCode, 'en');
  });
}
