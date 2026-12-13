import '../bridge/tolba_bridge.dart';
import 'app_models.dart';
import 'print_preflight.dart';
import 'printer_print_gate.dart';
import 'refusal_vocabulary.dart';

/// Row 50.63: the "print with this printer's own defaults" shortcut, in one place for both surfaces that offer
/// it - the discovery card and the preview bar.
///
/// The rule it implements is narrow on purpose. It opens the CONFIRM step and nothing else: it never submits,
/// and it never decides that a printer can print something. What it does is check, for the printer the person
/// actually tapped, that the document, the draft and the printer's own reported capabilities are still the ones
/// the shortcut was offered for, and then hand them to the same pre-flight the setup screen uses.
///
/// A classification band is a filter for whether to offer the shortcut at all - "this device is a printer" -
/// never evidence that it supports the proposed defaults. A user correction moves the band and therefore
/// visibility; the capability answer comes from the setup the host returns and from the pre-flight.
const Map<String, Map<String, String>> _pd = {
  'defaultsNotEligible': {
    'ar': 'لم يفتح التطبيق ملخص الطباعة: هذا الجهاز غير مؤكد كطابعة.',
    'en': 'The app did not open the print summary: this device is not confirmed as a printer.',
  },
  // The draft holds settings the person changed. Selecting another printer would clear them, so the attempt
  // never starts and the manual path is left exactly as it was.
  'defaultsKeptSettings': {
    'ar': 'احتفظ التطبيق بالإعدادات التي غيّرتها. افتح هذه الطابعة لضبطها والطباعة.',
    'en': 'The app kept the settings you changed. Open this printer to set it up and print.',
  },
  'defaultsMoved': {
    'ar': 'تغيّر شيء أثناء فحص التطبيق لهذه الطابعة، فلم يُفتح شيء. حاول مرة أخرى.',
    'en': 'Something changed while the app was checking this printer, so nothing was opened. Try again.',
  },
  'defaultsNoSetup': {
    'ar': 'لم يستطع التطبيق قراءة إعدادات هذه الطابعة، فلم يفتح ملخص الطباعة.',
    'en': "The app could not read this printer's settings, so it did not open the print summary.",
  },
  'defaultsNotChecked': {
    'ar': 'لم يستطع التطبيق التحقق من هذه الإعدادات، فلم يفتح ملخص الطباعة.',
    'en': 'The app could not check these settings, so it did not open the print summary.',
  },
};

String printerDefaultsText(String lang, String key) => _pd[key]?[lang] ?? _pd[key]?['ar'] ?? key;

/// Whether this card may offer the shortcut at all: a document is loaded with an identity the host gave it, and
/// the device is confirmed as a printer.
bool printerDefaultsEligible(PrinterSummaryVm? printer, PreviewStateVm preview) {
  if (printer == null) return false;
  if (!preview.hasSource || preview.sourceId.trim().isEmpty) return false;
  return printer.confidenceBand.trim().toLowerCase() == 'confirmed_printer';
}

enum PrinterDefaultsStatus { opened, refused }

/// What came of the attempt: either the caller may move to the confirm step, or it must stay where it is and say
/// [sentence].
class PrinterDefaultsResult {
  const PrinterDefaultsResult.opened()
      : status = PrinterDefaultsStatus.opened,
        sentence = '';
  const PrinterDefaultsResult.refused(this.sentence) : status = PrinterDefaultsStatus.refused;

  final PrinterDefaultsStatus status;
  final String sentence;

  bool get opened => status == PrinterDefaultsStatus.opened;
}

/// The attempt currently allowed to own the selection. A newer attempt makes an older one give up rather than
/// restore a selection it no longer owns.
int _attemptToken = 0;

/// Runs one attempt for [printerId]. Never submits anything; the caller navigates on [PrinterDefaultsResult.opened]
/// and shows [PrinterDefaultsResult.sentence] otherwise.
Future<PrinterDefaultsResult> openConfirmOnPrinterDefaults({
  required TolbaBridge bridge,
  required String printerId,
  required String languageCode,
}) async {
  final lang = languageCode == 'en' ? 'en' : 'ar';
  final printer = bridge.printerById(printerId);
  if (!printerDefaultsEligible(printer, bridge.preview) ||
      printerPrintGate(printer!) != PrinterPrintGate.allowed) {
    return PrinterDefaultsResult.refused(printerDefaultsText(lang, 'defaultsNotEligible'));
  }

  final previous = bridge.selectedPrinterId;
  final sourceId = bridge.preview.sourceId;
  final crossPrinter = previous != printerId;
  // Selecting a different printer clears the draft in the bridge. That is harmless for an empty draft and
  // destroys work for an edited one, so a cross-printer attempt never starts on top of one.
  if (crossPrinter && bridge.printDraft.isNotEmpty) {
    return PrinterDefaultsResult.refused(printerDefaultsText(lang, 'defaultsKeptSettings'));
  }

  final token = ++_attemptToken;
  if (crossPrinter) bridge.selectPrinter(printerId);

  bool owns() => token == _attemptToken && bridge.selectedPrinterId == printerId;

  void restore() {
    if (!crossPrinter) return;
    if (token != _attemptToken) return; // a newer attempt owns the selection now
    if (bridge.selectedPrinterId != printerId) return; // the person chose something else
    final back = previous;
    if (back != null && back.isNotEmpty) bridge.selectPrinter(back);
  }

  PrinterDefaultsResult refuse(String key) {
    restore();
    return PrinterDefaultsResult.refused(printerDefaultsText(lang, key));
  }

  if (!owns() || bridge.preview.sourceId != sourceId) return refuse('defaultsMoved');

  final PrintSetupVm setup;
  try {
    setup = await bridge.currentPrintSetup().timeout(const Duration(seconds: 20));
  } catch (_) {
    return refuse('defaultsNoSetup');
  }
  if (!owns() || bridge.preview.sourceId != sourceId) return refuse('defaultsMoved');
  if (!setup.canSubmit) return refuse('defaultsNoSetup');

  // Seed the draft the way the confirm step would, so the comparison below is against the draft the job will
  // actually use. A draft that already exists is never overwritten (initializePrintDraft no-ops), which is what
  // keeps a person's edits out of this path.
  bridge.initializePrintDraft(setup);
  final draft = Map<String, dynamic>.from(bridge.printDraft);
  if (!draftAtHostDefaults(draft, setup)) return refuse('defaultsKeptSettings');

  final copies = printCopiesForDraft(setup, draft);
  final pagesPerSheet = pagesPerSheetForDraft(setup, draft);
  final collate = collateForDraft(draft);
  final refusal = await preflightPrintSettings(
    setup: setup,
    draft: draft,
    copies: copies,
    pagesPerSheet: pagesPerSheet,
    collate: collate,
    validateHost: () => bridge.validatePrintSettings(
      printerId,
      copies: copies,
      pagesPerSheet: pagesPerSheet,
      collate: collate,
    ),
  );
  if (!owns() || bridge.preview.sourceId != sourceId) return refuse('defaultsMoved');
  if (refusal.refuses) {
    restore();
    final reasons = refusal.items.isEmpty
        ? refusal.reasons.join('; ')
        : refusalSentences(lang, refusal.items);
    return PrinterDefaultsResult.refused(
        reasons.isEmpty ? printerDefaultsText(lang, 'defaultsNotChecked') : reasons);
  }
  return const PrinterDefaultsResult.opened();
}
