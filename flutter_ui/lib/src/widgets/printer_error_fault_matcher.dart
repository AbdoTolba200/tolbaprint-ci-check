import '../models/printer_error_match.dart';
import 'fault_read_panel.dart';

/// The row 52.4 table, behind the row 52.6 panel's [FaultScreenMatcher] seam.
///
/// The panel decides whether a read may be interpreted at all; this class only
/// answers what the maker's table says about text that is already readable. It
/// never guesses: [matchPrinterErrorText] returns no entry for a code the table
/// does not carry, and this returns null for it, so the panel shows the text
/// with no explanation.
///
/// [FaultScreenMatch.code] is the code as it appeared on the screen
/// ([PrinterErrorMatch.seenCode]), not the table's canonical spelling, because
/// that is the string the user can compare with what the printer shows. The
/// meaning and the next step are the table's Arabic, unchanged. No diagnostic
/// is linked from the table, so the panel draws no link.
class PrinterErrorTableMatcher implements FaultScreenMatcher {
  const PrinterErrorTableMatcher();

  @override
  FaultScreenMatch? match(String rawText) {
    final found = matchPrinterErrorText(rawText);
    final entry = found.entry;
    if (entry == null) return null;
    return FaultScreenMatch(
      code: found.seenCode ?? entry.code,
      meaning: entry.explanationAr,
      nextStep: entry.nextStepAr,
      steps: entry.stepsAr,
      stopCondition: entry.stopCondition,
    );
  }
}
