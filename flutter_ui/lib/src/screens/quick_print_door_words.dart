import 'package:flutter/foundation.dart';

/// Row 51.61: what the quick-print door says when it refuses to open the flow as if it were about to print.
///
/// The decision is the host's - `QuickPrintDoor` reads the tile's own answer, so the widget, the tile and the door
/// cannot disagree - and this file only words it. Three refusals, each in both languages, because a refusal that
/// exists in one language is the defect this file exists to avoid: the screen speaks whichever language it is
/// showing, and a sentence written in the other one is a sentence the person cannot read.
///
/// PROCEED and DEFER have no line here on purpose. A deferral changes nothing about the flow - the app does not
/// know, so it opens the flow and finds out - and a deferral that quietly altered the flow would be a refusal
/// with a nicer name.
const String kQuickPrintDoorAnswerProceed = 'PROCEED';
const String kQuickPrintDoorAnswerDefer = 'DEFER';
const String kQuickPrintDoorAnswerRefuse = 'REFUSE';

/// The refusal the door made, kept until a screen shows it.
class QuickPrintDoorRefusal {
  const QuickPrintDoorRefusal({required this.reason, this.printerName = '', this.condition = ''});

  /// The tile's own reason name: NO_PRINTERS, NO_DEFAULT_PRINTER or OFFLINE.
  final String reason;

  /// The printer the answer is about, named the way the widget names it. Empty when there is none to name.
  final String printerName;

  /// 50.53: the condition the printer reported - JAMMED, PAPER_EMPTY or ERROR. Empty when the refusal is about
  /// something else. The name, not the sentence: every surface words the same fact in its own language.
  final String condition;
}

/// The line for a refusal, in the language on screen, or null when there is nothing to say.
///
/// Nothing to say covers two cases: the door proceeded or deferred, and a reason this build has no words for -
/// an unknown reason is worded by the generic line rather than shown as a token.
String? quickPrintDoorRefusalText(String lang, QuickPrintDoorRefusal? refusal) {
  if (refusal == null) return null;
  final ar = lang != 'en';
  switch (refusal.reason) {
    case 'NO_PRINTERS':
      return ar
          ? 'لا توجد طابعة محفوظة. أضف طابعة ثم اطبع.'
          : 'No printer is saved. Add a printer, then print.';
    case 'NO_DEFAULT_PRINTER':
      return ar
          ? 'لم تُختر طابعة افتراضية. اختر الطابعة التي تُطبع عليها أولًا.'
          : 'No default printer is chosen. Choose the printer you print on first.';
    case 'NEEDS_ATTENTION':
      // The printer answered and the answer was "not now". The line names what it said and what to do, because
      // this is the case the row was written about: a printer that reported a jam used to read as "could not check".
      final name = refusal.printerName.trim();
      final String what;
      switch (refusal.condition) {
        case 'JAMMED':
          what = ar ? 'بها انحشار ورقي' : 'has a paper jam';
        case 'PAPER_EMPTY':
          what = ar ? 'نفد ورقها' : 'is out of paper';
        case 'ERROR':
          what = ar ? 'تُبلغ عن خطأ' : 'reports an error';
        default:
          what = ar ? 'تحتاج إلى انتباه' : 'needs attention';
      }
      final fix = ar ? 'أصلح ذلك ثم أعد المحاولة.' : 'Clear that, then try again.';
      if (ar) return name.isEmpty ? 'الطابعة $what. $fix' : '$name $what. $fix';
      return name.isEmpty ? 'The printer $what. $fix' : '$name $what. $fix';
    case 'OFFLINE':
      final name = refusal.printerName.trim();
      if (ar) {
        return name.isEmpty
            ? 'الطابعة غير متصلة الآن. تحقّق من اتصالها ثم أعد المحاولة.'
            : '$name غير متصلة الآن. تحقّق من اتصالها ثم أعد المحاولة.';
      }
      return name.isEmpty
          ? 'The printer is not reachable right now. Check its connection, then try again.'
          : '$name is not reachable right now. Check its connection, then try again.';
    default:
      return ar
          ? 'الطابعة غير جاهزة الآن. تحقّق منها ثم أعد المحاولة.'
          : 'The printer is not ready right now. Check it, then try again.';
  }
}

/// The door's refusal for the screen to show, set when a launch arrives and cleared once shown.
final ValueNotifier<QuickPrintDoorRefusal?> quickPrintDoorRefusal =
    ValueNotifier<QuickPrintDoorRefusal?>(null);

/// Row 51.61, the second half: whether the door's answer keeps the confirm screen's Print button off.
///
/// The source screen explains the refusal; this is the half that makes it hold. It applies only while the printer
/// the refusal named is the printer this screen would actually print on: a person who changed the printer after
/// the door refused is no longer in the case the refusal described, and a button kept off for a printer nobody
/// selected would be a refusal built on a state we no longer have.
///
/// A refusal that names no printer - nothing saved, nothing chosen as default - has no printer to compare, so it
/// applies to the screen whatever it would print on: there is nothing there to print with.
bool quickPrintDoorBlocksSubmit(
  QuickPrintDoorRefusal? refusal, {
  required String selectedPrinterName,
  required bool selectedIsDefault,
}) {
  if (refusal == null) return false;
  final named = refusal.printerName.trim();
  // Nothing saved, or nothing chosen as default: the refusal is about the absence of a printer, not about one
  // printer, so there is nothing for a later choice to lift.
  if (named.isEmpty) return true;
  // The door decided about the default printer. While the screen would still print on the default, it is the same
  // printer, whatever the two sides call it.
  if (selectedIsDefault) return true;
  // Otherwise the person moved to another printer, and the refusal lifts only if the names differ. Names, not ids:
  // the host sends the tile's name with the answer, and the id never crosses in it.
  return named == selectedPrinterName.trim();
}
