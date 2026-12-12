import 'dart:io';

import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/plan_line_strings.dart';

/// 51.96: every line code the host can emit has words here.
///
/// The card falls back to the host's own label and value for a code this build does not know, and that fallback is
/// honest only while it can fire for a host newer than the build - never for a code the host already emits. Without
/// this test, a code added on the host tomorrow would fall back to Arabic on an English screen forever and nothing
/// would go red.
///
/// This test reads the host's own file rather than a copy of its list: a copy is the thing that drifts. It is a
/// completeness guard, not a witness for behaviour - the behaviour is row51_68_plan_card_language_test.dart's two
/// rendered-text cases.
void main() {
  final host = File('../app/src/main/java/com/mtolba/printerhubpro/printing/DocumentPlanEstimator.kt');

  Set<String> hostLineCodes() {
    final text = host.readAsStringSync();
    final codes = <String>{};
    // The two shapes the builder uses: line("CODE", ...) for the rows with a plain value, and
    // code = "CODE" for the rows that carry parameters of their own.
    for (final m in RegExp(r'line\("([A-Z][A-Z_]*)"').allMatches(text)) {
      codes.add(m.group(1)!);
    }
    for (final m in RegExp(r'code = "([A-Z][A-Z_]*)"').allMatches(text)) {
      codes.add(m.group(1)!);
    }
    return codes;
  }

  test('the host file is where this test thinks it is', () {
    expect(host.existsSync(), isTrue, reason: 'the completeness test must read ${host.path}');
    expect(hostLineCodes(), isNotEmpty, reason: 'the host must declare its line codes');
  });

  test('every code the host can emit has words in this build', () {
    final missing = hostLineCodes().where((c) => !planLineCodes.contains(c)).toList();
    expect(missing, isEmpty,
        reason: 'the host emits these line codes and the screen has no words for them: $missing');
  });

  test('the screen words every code it claims, in both languages', () {
    for (final code in planLineCodes) {
      for (final locale in const [Locale('en'), Locale('ar')]) {
        // Every parameter a line can name, so each code takes its ordinary branch rather than an empty one.
        final text = planLineText(lookupAppLocalizations(locale), code, const {
          'value': 'x',
          'on': 'true',
          'count': '2',
          'all': 'true',
          'total': '5',
          'none': 'false',
          'listed': '1',
          'mm': '5',
          'mode': 'fit',
          'key': 'staple',
          'name': 'Staple',
        });
        expect(text, isNotNull, reason: '$code must be worded in ${locale.languageCode}');
        expect(text!.label.trim(), isNotEmpty, reason: '$code has no label in ${locale.languageCode}');
        expect(text.value.trim(), isNotEmpty, reason: '$code has no value in ${locale.languageCode}');
      }
    }
  });

  test('no code is listed that the host cannot emit', () {
    final hostCodes = hostLineCodes();
    final extra = planLineCodes.where((c) => !hostCodes.contains(c)).toList();
    expect(extra, isEmpty, reason: 'these codes are worded here but the host never emits them: $extra');
  });
}
