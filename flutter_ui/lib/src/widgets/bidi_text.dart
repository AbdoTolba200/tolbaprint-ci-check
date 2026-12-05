import 'package:flutter/widgets.dart';

/// The direction of a string, read from the string itself rather than from the
/// app locale. TolbaPrint ships Arabic and English side by side and a value can
/// be either language whatever the interface is set to, so the widget tree's
/// ambient Directionality is not a safe answer for a single line of text.
///
/// A string that contains any Arabic or other right-to-left letter reads RTL,
/// even when a Latin product name comes first ("HP LaserJet 400 جاهزة"): the
/// Latin run is isolated by [isolateBidiRuns], so it keeps its own order inside
/// an RTL line. A string with no right-to-left letter reads LTR.
TextDirection bidiDirectionOf(String text) {
  for (final rune in text.runes) {
    if (_isRtlStrong(rune)) return TextDirection.rtl;
  }
  return TextDirection.ltr;
}

bool _isRtlStrong(int c) =>
    (c >= 0x0590 && c <= 0x05FF) || // Hebrew
    (c >= 0x0600 && c <= 0x06FF) || // Arabic
    (c >= 0x0700 && c <= 0x074F) || // Syriac
    (c >= 0x0750 && c <= 0x077F) || // Arabic Supplement
    (c >= 0x08A0 && c <= 0x08FF) || // Arabic Extended-A
    (c >= 0xFB1D && c <= 0xFDFF) || // Hebrew/Arabic presentation forms A
    (c >= 0xFE70 && c <= 0xFEFF); // Arabic presentation forms B

bool _isLtrStrong(int c) =>
    (c >= 0x41 && c <= 0x5A) ||
    (c >= 0x61 && c <= 0x7A) ||
    (c >= 0x00C0 && c <= 0x024F) ||
    (c >= 0x0370 && c <= 0x03FF) ||
    (c >= 0x0400 && c <= 0x04FF);

const String _firstStrongIsolate = '\u2068';
const String _popDirectionalIsolate = '\u2069';

/// Wraps each run of Latin letters, digits, ASCII punctuation and symbols in
/// FIRST STRONG ISOLATE ... POP DIRECTIONAL ISOLATE when the string reads RTL,
/// so a product name, an IP address, a version string or a JSON fragment keeps
/// its own order and stops dragging the Arabic words around it. White space
/// between two such tokens stays inside the run ("HP LaserJet 400" is one run);
/// white space at the edge of a run stays outside it. LTR strings are returned
/// untouched: there is nothing to isolate.
///
/// DISPLAY ONLY. The result carries invisible direction marks. Never use it as a
/// key, copy it to the clipboard, or send it to the host; keep the original string
/// for all of those. BidiText applies it for you at paint time.
///
/// Two refinements, each covered by a rendered-order test:
/// - Sentence punctuation at the end of a run (. , : ; ! ?) stays outside the
///   isolate, so a full stop keeps marking the end of the sentence instead of
///   hanging on the end of a product name.
/// - A balanced JSON object or array is one isolate even when it holds Arabic
///   letters, so {"name":"طابعة"} is not cut in two at the Arabic word. If the
///   brackets are not balanced by the end of the text the fragment is left to
///   the ordinary rule, which is the behaviour before this refinement.
/// - A parenthesis at either edge of a run stays outside the isolate: parentheses
/// mirror in right-to-left text, and an isolated parenthesis stops mirroring and
/// can render backwards. So "مدعوم (1)" isolates the 1 between its own
/// brackets, and "(٢)" holds nothing to isolate at all.
/// - A run is isolated only when it carries a Latin letter, an ASCII digit, or a
/// JSON-structural character ({ } [ ] "). Punctuation and symbols alone do not
/// qualify, so a lone bracket is left to the sentence; a lone brace or quote still
/// isolates, because that is what keeps a fragment's arrangement readable.
String isolateBidiRuns(String text) {
  if (bidiDirectionOf(text) != TextDirection.rtl) return text;
  final r = text.runes.toList(growable: false);
  final n = r.length;
  final out = StringBuffer();
  var copied = 0; // runes before this index are already in [out]
  var i = 0;
  while (i < n) {
    if (!_startsRun(r, i)) {
      i++;
      continue;
    }
    final start = i;
    var end = i; // last rune that belongs to the run
    var j = i;
    while (j < n) {
      // A JSON block is only recognised where a token starts, so an unbalanced outer bracket
      // leaves everything after it to the ordinary rule.
      final tokenStart = j == start || _isSpaceRune(r[j - 1]);
      final block = tokenStart && _isOpener(r[j]) ? _balancedEnd(r, j) : -1;
      if (block != -1) {
        end = block;
        j = block + 1;
      } else if (_isLtrRunRune(r[j])) {
        end = j;
        j++;
      } else if (_isSpaceRune(r[j])) {
        var k = j;
        while (k < n && _isSpaceRune(r[k])) {
          k++;
        }
        final next = k < n && (_isLtrRunRune(r[k]) || (_isOpener(r[k]) && _balancedEnd(r, k) != -1));
        if (!next) break;
        j = k;
      } else {
        break;
      }
    }
    // Sentence punctuation at the end of the run belongs to the sentence.
    while (end > start && _isTrailingPunctuation(r[end])) {
      end--;
    }
    if (end == start && _isTrailingPunctuation(r[start])) {
      i = j;
      continue; // nothing but punctuation: no isolate at all
    }
    // A parenthesis at either edge stays with the sentence: it has to keep mirroring, and an isolate
    // would stop it. Only what is inside them is the token.
    var coreStart = start;
    var coreEnd = end;
    while (coreStart <= coreEnd && _isParenthesis(r[coreStart])) {
      coreStart++;
    }
    while (coreEnd >= coreStart && (_isParenthesis(r[coreEnd]) || _isTrailingPunctuation(r[coreEnd]))) {
      coreEnd--;
    }
    // A run with nothing whose order needs protecting is copied untouched. A Latin letter, an ASCII
    // digit or a JSON-structural character earns the isolate; a lone bracket or a lone comma does not.
    if (coreStart > coreEnd || !_carriesOrder(r, coreStart, coreEnd)) {
      i = j;
      continue;
    }
    for (var k = copied; k < coreStart; k++) {
      out.writeCharCode(r[k]);
    }
    out.write(_firstStrongIsolate);
    for (var k = coreStart; k <= coreEnd; k++) {
      out.writeCharCode(r[k]);
    }
    out.write(_popDirectionalIsolate);
    copied = coreEnd + 1;
    i = j;
  }
  for (var k = copied; k < n; k++) {
    out.writeCharCode(r[k]);
  }
  return out.toString();
}

bool _startsRun(List<int> r, int i) =>
    (_isOpener(r[i]) && _balancedEnd(r, i) != -1) ||
    (_isLtrRunRune(r[i]) && !_isTrailingPunctuation(r[i]));

bool _isOpener(int c) => c == 0x7B || c == 0x5B; // { [

bool _isTrailingPunctuation(int c) =>
    c == 0x2E || c == 0x2C || c == 0x3A || c == 0x3B || c == 0x21 || c == 0x3F; // . , : ; ! ?

bool _isParenthesis(int c) => c == 0x28 || c == 0x29; // ( )

/// A character that only makes sense as part of a JSON fragment. A run made of these alone still
/// isolates, which is what keeps a lone brace, a stray quote or an unbalanced fragment in one piece.
bool _isJsonStructural(int c) =>
    c == 0x7B || c == 0x7D || c == 0x5B || c == 0x5D || c == 0x22; // { } [ ] "

/// True when the run carries something whose order needs protecting: a Latin letter, an ASCII digit,
/// or a JSON-structural character. Punctuation and symbols alone do not qualify, and neither do
/// Arabic-Indic digits, which are already right-to-left and stay in the Arabic text around them.
bool _carriesOrder(List<int> r, int from, int to) {
  for (var i = from; i <= to; i++) {
    final c = r[i];
    if (_isLtrStrong(c)) return true;
    if (c >= 0x30 && c <= 0x39) return true;
    if (_isJsonStructural(c)) return true;
  }
  return false;
}

/// The index of the bracket that closes the one at [open], or -1. A depth
/// counter: nested objects and arrays count, a bracket inside a double-quoted
/// string does not, and a backslash escapes the next character inside a string.
/// Anything unbalanced by the end of the text is -1.
int _balancedEnd(List<int> r, int open) {
  var depth = 0;
  var inString = false;
  for (var i = open; i < r.length; i++) {
    final c = r[i];
    if (inString) {
      if (c == 0x5C) {
        i++; // escaped character
      } else if (c == 0x22) {
        inString = false;
      }
      continue;
    }
    if (c == 0x22) {
      inString = true;
    } else if (c == 0x7B || c == 0x5B) {
      depth++;
    } else if (c == 0x7D || c == 0x5D) {
      depth--;
      if (depth == 0) return i;
      if (depth < 0) return -1;
    }
  }
  return -1;
}

/// A value that goes into a sentence as a placeholder (a printer name, an
/// address, a path, an exception message): wrapped in one isolate so it keeps its
/// own order and cannot reorder the words around it, whatever the sentence's
/// language is. Apply it where the value is passed to the l10n function, not in
/// the arb. Display only: never use the result as a key, copy it to the
/// clipboard, or send it to the host. The mark is invisible and would travel with
/// it. An empty value stays empty.
String isolateValue(String value) =>
    value.isEmpty ? value : '$_firstStrongIsolate$value$_popDirectionalIsolate';

bool _isSpaceRune(int c) => c == 0x20 || c == 0x0A || c == 0x09 || c == 0x0D;

bool _isLtrRunRune(int c) {
  if (_isSpaceRune(c)) return false;
  if (_isRtlStrong(c)) return false;
  if (_isLtrStrong(c)) return true;
  if (c >= 0x30 && c <= 0x39) return true; // digits
  if (c >= 0x20 && c <= 0x7E)
    return true; // ASCII punctuation: dots, braces, quotes
  if (c >= 0xA0 && c <= 0xBF) return true; // symbols
  return false;
}

/// Text that reads in its own direction and keeps embedded Latin, numbers and
/// JSON in place. Use it wherever a value can be Arabic, English, or a mix:
/// AI answers, printer names and models, status lines with an IP or a response
/// time, print setting values, document names.
class BidiText extends StatelessWidget {
  const BidiText(
    this.text, {
    super.key,
    this.style,
    this.maxLines,
    this.overflow,
    this.textAlign,
    this.softWrap,
  });

  final String text;
  final TextStyle? style;
  final int? maxLines;
  final TextOverflow? overflow;
  final TextAlign? textAlign;
  final bool? softWrap;

  @override
  Widget build(BuildContext context) {
    final direction = bidiDirectionOf(text);
    return Text(
      isolateBidiRuns(text),
      style: style,
      maxLines: maxLines,
      overflow: overflow,
      softWrap: softWrap,
      textAlign:
          textAlign ??
          (direction == TextDirection.rtl ? TextAlign.right : TextAlign.left),
      textDirection: direction,
    );
  }
}
