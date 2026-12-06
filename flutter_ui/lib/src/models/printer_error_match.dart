/// Reads printer-screen text and says what it means (spec 52.4).
///
/// The input is whatever OCR read off the printer's display: one line or
/// several, a model name, a status word, junk around the code. The output is
/// either a row from printer_error_code.dart with its Arabic explanation and
/// one next step, or nothing but the text that was read.
///
/// The rule this file exists to enforce: an unknown code gets no explanation.
/// There is no fallback sentence, no "probably", no nearest-match guess. A
/// confident explanation for a code the table does not contain sends the user
/// to fix the wrong thing, and that is worse than telling them the app does not
/// recognise the code. When [PrinterErrorMatch.entry] is null the caller shows
/// [PrinterErrorMatch.rawText] and nothing else.
///
/// What counts as a code here: a token with at least one digit that also has a
/// letter or a separator, so `13.10`, `E000-0001`, `SC541` and `E-77` are
/// candidates while `4000` (a model number) and `TRAY` are not.
///
/// OCR repair is deliberately narrow: the token is compared as read first, and
/// only if that fails are the letters OCR usually confuses with digits folded
/// to digits (O/Q to 0, I/L to 1, Z to 2, S to 5, G to 6, B to 8). A match that
/// needed that folding says so in [PrinterErrorMatch.repairedOcrDigits]. There
/// is no edit-distance matching: one character off is not the same code.
library;

import 'printer_error_code.dart';

/// What a piece of printer-screen text resolved to.
class PrinterErrorMatch {
  const PrinterErrorMatch({
    required this.rawText,
    this.entry,
    this.seenCode,
    this.repairedOcrDigits = false,
    this.unrecognizedCodes = const <String>[],
    this.otherMatches = const <PrinterErrorCode>[],
  });

  /// The text exactly as it was read. Always present, always unchanged, so the
  /// caller can show it when nothing is recognised.
  final String rawText;

  /// The table row for the first recognised code in [rawText], or null when no
  /// code in the text is in the table.
  final PrinterErrorCode? entry;

  /// The code as it appeared in the text, which may differ from
  /// [PrinterErrorCode.code] by separators or by an OCR-repaired digit.
  final String? seenCode;

  /// True when the code matched only after folding letters OCR confuses with
  /// digits. The explanation is the table's, not a guess, but the caller may
  /// want to show the code as it was read next to the canonical one.
  final bool repairedOcrDigits;

  /// Code-shaped tokens in [rawText] that no table row matched, in reading
  /// order, as read. Shown to the user as text, never interpreted. A token
  /// shaped like a model name (letters, digits, letters: `M404DN`) is left out,
  /// because a model number is not a code the user has to act on.
  final List<String> unrecognizedCodes;

  /// Other table rows for other codes that also appear in [rawText]. The
  /// explanation covers [entry] only; these are named so the caller can say
  /// that more than one code is on the screen instead of merging them.
  final List<PrinterErrorCode> otherMatches;

  /// Whether the app can say anything about this text.
  bool get isKnown => entry != null;

  /// Arabic heading for the recognised code, or null when nothing matched.
  String? get titleAr => entry?.titleAr;

  /// Arabic explanation for the recognised code, or null when nothing matched.
  /// Never a fallback string: null is the honest answer for an unknown code.
  String? get explanationAr => entry?.explanationAr;

  /// The single Arabic next step for the recognised code, or null.
  String? get nextStepAr => entry?.nextStepAr;

  /// Maker and product line of the recognised code, or null.
  String? get vendor => entry?.vendor;

  /// The table's spelling of the recognised code, or null.
  String? get canonicalCode => entry?.code;

  /// True when the text shows more than one code the table knows.
  bool get hasOtherMatches => otherMatches.isNotEmpty;
}

/// Matches [rawText] against [table] (by default the shipped table).
///
/// Never throws: empty or unreadable text comes back as a match with no entry
/// and the text untouched.
PrinterErrorMatch matchPrinterErrorText(
  String rawText, {
  List<PrinterErrorCode>? table,
}) {
  final rows = table ?? kPrinterErrorCodes;
  final normalized = _normalizeText(rawText);
  final tokens = _codeTokens(normalized);
  // The database includes display messages as well as codes. Light states
  // are deliberately excluded: text alone is not evidence of a light pattern.
  final databaseHits = <({int at, String seen, PrinterErrorCode row, bool repaired})>[];
  for (final row in rows) {
    if (row.kind == 'light_pattern' || row.sourceUrl.isEmpty) continue;
    final phrases = row.kind == 'display_message'
        ? <String>[row.code, ...row.displayTexts]
        : row.code.split(' / ').where((p) => p.contains(' ')).toList();
    for (final phrase in phrases) {
      final normalizedPhrase = _normalizeText(phrase);
      if (_phrasePresent(normalized, normalizedPhrase)) {
        databaseHits.add((at: normalized.indexOf(normalizedPhrase), seen: phrase, row: row, repaired: false));
      }
    }
    if (row.kind != 'printed_error_code') continue;
    for (final pattern in row.code.split(' / ').where((p) => !p.contains(' '))) {
      for (final token in tokens) {
        final exact = _databaseCodeFits(pattern, token);
        final repaired = !exact && _databaseCodeFits(pattern, _foldOcrDigits(token));
        if (exact || repaired) {
          databaseHits.add((at: normalized.indexOf(token), seen: token, row: row, repaired: repaired));
        }
      }
    }
  }
  if (databaseHits.isNotEmpty) {
    databaseHits.sort((a, b) {
      final order = a.at.compareTo(b.at);
      return order != 0 ? order : b.seen.length.compareTo(a.seen.length);
    });
    final first = databaseHits.first;
    final samePhrase = databaseHits.where((h) => h.at == first.at && h.seen.length == first.seen.length);
    final answers = samePhrase.map((h) => '${h.row.explanationAr}\n${h.row.stepsAr.join('\n')}\n${h.row.stopCondition ?? ''}').toSet();
    // Repeated model-specific phrases with conflicting advice cannot be
    // selected without the model. Do not choose the first vendor by row order.
    if (answers.length > 1) return PrinterErrorMatch(rawText: rawText);
    return PrinterErrorMatch(
      rawText: rawText, entry: first.row, seenCode: first.seen,
      repairedOcrDigits: first.repaired,
      otherMatches: databaseHits.where((h) => h.at > first.at && h.row != first.row)
          .map((h) => h.row).toSet().toList(growable: false),
    );
  }
  PrinterErrorCode? entry;
  String? seenCode;
  var repaired = false;
  final unrecognized = <String>[];
  final others = <PrinterErrorCode>[];

  for (final token in tokens) {
    final hit = _resolve(token, rows.where((r) =>
        r.kind == 'printed_error_code' && r.sourceUrl.isEmpty).toList());
    if (hit == null) {
      if (!_looksLikeModelName(token)) unrecognized.add(token);
      continue;
    }
    if (entry == null) {
      entry = hit.entry;
      seenCode = token;
      repaired = hit.repaired;
    } else if (hit.entry != entry && !others.contains(hit.entry)) {
      others.add(hit.entry);
    }
  }

  return PrinterErrorMatch(
    rawText: rawText,
    entry: entry,
    seenCode: seenCode,
    repairedOcrDigits: repaired,
    unrecognizedCodes: List<String>.unmodifiable(unrecognized),
    otherMatches: List<PrinterErrorCode>.unmodifiable(others),
  );
}

/// A family match may carry at most this many characters after the family
/// code: long enough for `13.09.13` and `E000-0001`, short enough that a date
/// such as `13.12.2026` is not read as a jam code.
const int _familyTailMaxChars = 4;

/// Letters OCR reads for digits. Only these are folded, and only after the
/// token failed to match as read.
const Map<String, String> _letterForDigit = <String, String>{
  'O': '0',
  'Q': '0',
  'I': '1',
  'L': '1',
  'Z': '2',
  'S': '5',
  'G': '6',
  'B': '8',
};

final RegExp _tokenPattern = RegExp(r'[#]?[A-Z0-9]+(?:[.\-][A-Z0-9#]+)*');
final RegExp _separatorPattern = RegExp(r'[.\-]');

/// `M404DN`, `HL2325DW`: a product name, not an error code.
final RegExp _modelNamePattern = RegExp(r'^[A-Z]+[0-9]+[A-Z]+$');

class _Hit {
  const _Hit(this.entry, this.repaired);

  final PrinterErrorCode entry;
  final bool repaired;
}

/// Exact spellings first, then families, so a table row for a specific code
/// always beats the family it sits inside regardless of row order.
_Hit? _resolve(String token, List<PrinterErrorCode> table) {
  final key = _keyOf(token);
  for (final entry in table) {
    for (final spelling in entry.spellings) {
      if (spelling.endsWith('*')) continue;
      if (_fits(spelling, _keyOf(spelling), key)) return _Hit(entry, false);
    }
  }
  for (final entry in table) {
    for (final spelling in entry.spellings) {
      if (!spelling.endsWith('*')) continue;
      final base = _keyOf(_withoutWildcard(spelling));
      if (base.isEmpty) continue;
      if (_fits(spelling, base, key)) return _Hit(entry, false);
    }
  }
  final repairedToken = _foldOcrDigits(key);
  if (repairedToken == key) return null;
  for (final entry in table) {
    for (final spelling in entry.spellings) {
      final base = _keyOf(_withoutWildcard(spelling));
      if (base.isEmpty) continue;
      if (_fits(spelling, _foldOcrDigits(base), repairedToken)) {
        return _Hit(entry, true);
      }
    }
  }
  return null;
}

/// Whether [key] is [base] plus, for a family, a short tail.
bool _fits(String spelling, String base, String key) {
  if (!key.startsWith(base)) return false;
  final tail = key.substring(base.length);
  if (spelling.endsWith('*')) return tail.length <= _familyTailMaxChars;
  return tail.isEmpty;
}

String _withoutWildcard(String spelling) =>
    spelling.endsWith('*') ? spelling.substring(0, spelling.length - 1) : spelling;

/// Comparison form: uppercase, separators dropped, so `E-000`, `E.000` and
/// `E000` are the same spelling of one code.
String _keyOf(String token) => token.replaceAll(_separatorPattern, '');

String _foldOcrDigits(String key) {
  final out = StringBuffer();
  for (final unit in key.codeUnits) {
    final ch = String.fromCharCode(unit);
    out.write(_letterForDigit[ch] ?? ch);
  }
  return out.toString();
}

/// Uppercases, folds Arabic-Indic digits to ASCII and the dash variants to '-',
/// so a code printed in an Arabic UI is compared the same way.
String _normalizeText(String raw) {
  final out = StringBuffer();
  for (final rune in raw.runes) {
    if (rune >= 0x0660 && rune <= 0x0669) {
      out.writeCharCode(0x30 + rune - 0x0660);
      continue;
    }
    if (rune >= 0x06F0 && rune <= 0x06F9) {
      out.writeCharCode(0x30 + rune - 0x06F0);
      continue;
    }
    if (rune == 0x2013 || rune == 0x2014 || rune == 0x2212 || rune == 0x2010 || rune == 0x2011) {
      out.write('-');
      continue;
    }
    out.write(String.fromCharCode(rune).toUpperCase());
  }
  return out.toString();
}

/// Code-shaped tokens, in reading order.
List<String> _codeTokens(String normalized) {
  final tokens = <String>[];
  for (final match in _tokenPattern.allMatches(normalized)) {
    final token = match.group(0);
    if (token != null && _looksLikeCode(token)) tokens.add(token);
  }
  return tokens;
}

bool _looksLikeModelName(String token) => _modelNamePattern.hasMatch(token);

bool _looksLikeCode(String token) {
  var hasDigit = false;
  var hasLetter = false;
  var hasSeparator = false;
  for (final unit in token.codeUnits) {
    if (unit >= 0x30 && unit <= 0x39) {
      hasDigit = true;
    } else if (unit >= 0x41 && unit <= 0x5A) {
      hasLetter = true;
    } else {
      hasSeparator = true;
    }
  }
  if (!hasDigit) return false;
  return hasLetter || hasSeparator;
}

// Only whole display phrases match. Arabic meanings are never searched.
bool _phrasePresent(String text, String phrase) {
  if (phrase.trim().isEmpty) return false;
  return RegExp('(?<![A-Z0-9])${RegExp.escape(phrase)}(?![A-Z0-9])').hasMatch(text);
}

// x/y/z/# in vendor code templates are one position, never an open-ended
// family. Literal leading # is part of Canon codes and must be present.
bool _databaseCodeFits(String pattern, String token) {
  final normalized = _normalizeText(pattern);
  final key = _keyOf(normalized);
  final candidate = _keyOf(token);
  final out = StringBuffer('^');
  for (var i = 0; i < key.length; i++) {
    final c = key[i];
    if ('XYZ'.contains(c) || (c == '#' && i > 0)) {
      out.write('[A-Z0-9]');
    } else {
      out.write(RegExp.escape(c));
    }
  }
  out.write(r'$');
  return RegExp(out.toString()).hasMatch(candidate);
}
