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
String isolateBidiRuns(String text) {
  if (bidiDirectionOf(text) != TextDirection.rtl) return text;
  final buffer = StringBuffer();
  final pending = StringBuffer(); // white space seen inside a run, not yet placed
  var insideRun = false;
  for (final rune in text.runes) {
    if (_isSpaceRune(rune)) {
      if (insideRun) {
        pending.writeCharCode(rune);
      } else {
        buffer.writeCharCode(rune);
      }
      continue;
    }
    final partOfRun = _isLtrRunRune(rune);
    if (partOfRun) {
      if (!insideRun) {
        buffer.write(_firstStrongIsolate);
        insideRun = true;
      } else {
        buffer.write(pending);
        pending.clear();
      }
    } else if (insideRun) {
      buffer.write(_popDirectionalIsolate);
      buffer.write(pending);
      pending.clear();
      insideRun = false;
    }
    buffer.writeCharCode(rune);
  }
  if (insideRun) {
    buffer.write(_popDirectionalIsolate);
    buffer.write(pending);
  }
  return buffer.toString();
}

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
