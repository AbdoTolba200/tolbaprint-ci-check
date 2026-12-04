import 'dart:math' as math;
import 'dart:ui' show Color;

/// Row 73: one cap for motion that responds to a tap. Looping or decorative
/// motion is separate and is dropped when the system asks for reduced motion.
const Duration kMaxInteractionMotion = Duration(milliseconds: 250);

Duration capMotion(Duration wanted, {bool reduceMotion = false}) {
  if (reduceMotion) return Duration.zero;
  return wanted > kMaxInteractionMotion ? kMaxInteractionMotion : wanted;
}

/// Row 75: WCAG relative luminance and contrast ratio.
double _lin(double c) =>
    c <= 0.03928 ? c / 12.92 : math.pow((c + 0.055) / 1.055, 2.4).toDouble();

double relativeLuminance(Color c) =>
    0.2126 * _lin(c.red / 255) + 0.7152 * _lin(c.green / 255) + 0.0722 * _lin(c.blue / 255);

double contrastRatio(Color a, Color b) {
  final la = relativeLuminance(a), lb = relativeLuminance(b);
  final hi = math.max(la, lb), lo = math.min(la, lb);
  return (hi + 0.05) / (lo + 0.05);
}

/// AA: 4.5 for normal text, 3 for large text and UI parts.
bool meetsAA(Color fg, Color bg, {bool large = false}) =>
    contrastRatio(fg, bg) >= (large ? 3.0 : 4.5);

/// Row 42: suggestions can be switched off, and the choice is kept even if the
/// save fails (the switch rolls back so the screen matches what is stored).
class SuggestionsPreference {
  SuggestionsPreference({required this.save, bool enabled = true}) : _enabled = enabled;
  final Future<void> Function(bool) save;
  bool _enabled;
  bool get enabled => _enabled;

  Future<bool> set(bool value) async {
    final old = _enabled;
    _enabled = value;
    try {
      await save(value);
      return true;
    } catch (_) {
      _enabled = old;
      return false;
    }
  }

  /// Suggestions are shown only while the switch is on.
  List<T> filter<T>(List<T> suggestions) => _enabled ? suggestions : const [];
}
