import 'dart:io';
import 'package:flutter_test/flutter_test.dart';

/// Row 50.75 guard: text must not be painted in the brand semantic colours.
///
/// TolbaColors.error, warning, success and primary are for icons, borders and
/// fills. As text on the app's light backgrounds they read at roughly 3.0 to
/// 3.8:1, under the 4.5:1 AA floor for normal text (app_theme.dart:51-57 says
/// this for error). Text takes colorScheme.error, onSurface, the muted token or
/// a *Strong / *OnDark token.
///
/// What this scan finds: a TextStyle( ... ) or .copyWith( ... ) call, read as
/// source text with its parentheses matched, that names one of those colours in
/// a `color:` argument, in any file under lib/.
///
/// What it does NOT cover, so do not read a pass as "all text is AA":
///  * a colour that reaches a Text through a widget's own default, an
///    ancestor DefaultTextStyle, or a variable (color: someLocal),
///  * a const TextStyle built in one place and used in another,
///  * a colour reached through another name for the same value (a Color(0xFF...)
///    literal, or a helper that returns the brand colour),
///  * the background: this checks the foreground token only, not the pair,
///  * non-text uses of the same colours, which are allowed here.
/// The measurement for a pair is in theme_rules_test.dart. This guard only
/// keeps known-bad tokens out of text styles.
final _call = RegExp(r'TextStyle\(|\.copyWith\(');

List<String> _sites(RegExp bad) {
  final hits = <String>[];
  for (final e in Directory('lib').listSync(recursive: true)) {
    if (e is! File || !e.path.endsWith('.dart')) continue;
    final s = e.readAsStringSync();
    for (final m in _call.allMatches(s)) {
      var i = m.end, depth = 1;
      while (i < s.length && depth > 0) {
        final c = s[i];
        if (c == '(') depth++;
        if (c == ')') depth--;
        i++;
      }
      if (bad.hasMatch(s.substring(m.end, i))) {
        hits.add('${e.path}:${'\n'.allMatches(s.substring(0, m.start)).length + 1}');
      }
    }
  }
  hits.sort();
  return hits;
}

void main() {
  test('row 75: no text style uses the brand red (TolbaColors.error)', () {
    final hits = _sites(RegExp(r'\bcolor:\s*(?:const\s+)?TolbaColors\.error\b'));
    expect(hits, isEmpty, reason: 'brand red as text is 3.6:1 on the app background: $hits');
  });

  test('row 75: no text style uses brand success, warning or primary', () {
    final hits = _sites(RegExp(
        r'\bcolor:\s*(?:const\s+)?TolbaColors\.(success|warning|primary|info)\b'));
    expect(hits, isEmpty,
        reason: 'these read 2.2 to 3.4:1 as text on light backgrounds: $hits');
  });
}
