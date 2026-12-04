/// Arabic or Hindi numerals, one format everywhere (spec 50.72). Pure Dart.
library;

import 'package:flutter/foundation.dart';

enum NumeralStyle {
  /// 0123456789, the "Arabic numerals" most people call Western.
  western,

  /// ٠١٢٣٤٥٦٧٨٩, the Hindi (Arabic-Indic) digits.
  hindi,
}

const _hindi = '٠١٢٣٤٥٦٧٨٩';

/// Rewrites every ASCII or Hindi digit in [text] in the chosen style. Other
/// characters are untouched, so a mixed string such as "Page 3 of 10" is safe.
String applyNumerals(String text, NumeralStyle style) {
  final out = StringBuffer();
  for (final rune in text.runes) {
    final ch = String.fromCharCode(rune);
    final ascii = rune >= 0x30 && rune <= 0x39 ? rune - 0x30 : -1;
    final h = _hindi.indexOf(ch);
    final digit = ascii >= 0 ? ascii : h;
    if (digit < 0) {
      out.write(ch);
    } else {
      out.write(style == NumeralStyle.hindi ? _hindi[digit] : '$digit');
    }
  }
  return out.toString();
}

String _two(int n) => n.toString().padLeft(2, '0');

/// The one date format used on every screen: year/month/day.
String formatDate(DateTime d, NumeralStyle style) =>
    applyNumerals('${d.year}/${_two(d.month)}/${_two(d.day)}', style);

/// The one time format: 24-hour hour:minute.
String formatTime(DateTime d, NumeralStyle style) =>
    applyNumerals('${_two(d.hour)}:${_two(d.minute)}', style);

/// A whole number with thousands separators. Negative numbers keep the sign.
String formatCount(int n, NumeralStyle style) {
  final s = n.abs().toString();
  final buf = StringBuffer();
  for (var i = 0; i < s.length; i++) {
    if (i > 0 && (s.length - i) % 3 == 0) buf.write(',');
    buf.write(s[i]);
  }
  return applyNumerals('${n < 0 ? '-' : ''}$buf', style);
}

/// The saved choice. [save] is the caller's storage (the host app), so the
/// choice survives a restart; this class never touches storage itself.
class NumeralPreference extends ValueNotifier<NumeralStyle> {
  NumeralPreference({
    NumeralStyle initial = NumeralStyle.western,
    required Future<void> Function(NumeralStyle) save,
  })  : _save = save,
        super(initial);

  final Future<void> Function(NumeralStyle) _save;

  /// Changes the style and waits for it to be saved. If saving fails the
  /// style goes back, so the screen never shows a choice that was not kept.
  Future<bool> choose(NumeralStyle style) async {
    final before = value;
    if (before == style) return true;
    value = style;
    try {
      await _save(style);
      return true;
    } catch (_) {
      value = before;
      return false;
    }
  }
}
