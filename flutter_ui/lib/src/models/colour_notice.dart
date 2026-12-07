import 'capability_summary.dart';

/// Row 50.81, the sentence the user reads before printing: this printer does not print in
/// colour, so the job will come out without it.
///
/// The rule is the same one the summary keeps, one layer down: a claim is made only from two
/// confirmed facts meeting - the job wants colour, and the printer's reported colour value names
/// mono and not colour. Anything unknown on either side says nothing:
///  * [jobWantsColour] null means the document's colour need was never read, and an unread
///    document is not a colour document.
///  * a summary with no colour part means the printer never reported one - the mono-from-silence
///    case the summary itself was fixed for.
///  * a summary that says "colour and black and white" means the printer can do it, so there is
///    nothing to warn about.
class ColourNotice {
  const ColourNotice._();

  /// The keys the capability summary uses for the colour fact.
  static const String colourKey = 'color';
  static const String monoOnlyKey = 'monoOnly';

  /// True only when the job asks for colour and the printer reported mono and not colour.
  static bool shouldWarn({
    required bool? jobWantsColour,
    required CapabilitySummary capabilities,
  }) {
    if (jobWantsColour != true) return false;
    final keys = capabilities.parts.map((p) => p.key).toList();
    if (keys.contains(colourKey)) return false;
    return keys.contains(monoOnlyKey);
  }

  /// The sentence, in the two languages the app speaks.
  static String text(String locale, {required bool jobWantsColour}) {
    final ar = locale.startsWith('ar');
    if (ar) {
      return 'هذه الطابعة تطبع بالأبيض والأسود فقط، فسيخرج هذا المستند بلا ألوان.';
    }
    return 'This printer prints in black and white only, so this job will come out without colour.';
  }
}
