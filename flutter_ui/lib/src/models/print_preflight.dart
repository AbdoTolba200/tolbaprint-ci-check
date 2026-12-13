import 'app_models.dart';
import 'print_presets.dart';
import 'setup_validation.dart';

/// Row 50.63: one pre-flight for the print flow, so every way of reaching the confirm step runs the same
/// checks. Until now they lived inside PrintSetupScreen's confirm action, which meant a second way to confirm
/// either duplicated them or skipped them.
///
/// The split is the one row 7.3 made: the draft is checked against the option lists the printer reported
/// ([validateSetupDraft]), the host validator answers for copies, pages per sheet and collation, and
/// [confirmRefusal] decides. Only explicit negative evidence refuses; a host answer that checked nothing
/// because the printer reported no limits is a gap, not a refusal.
Future<ConfirmRefusal> preflightPrintSettings({
  required PrintSetupVm? setup,
  required Map<String, dynamic> draft,
  required int copies,
  required int? pagesPerSheet,
  required bool collate,
  required Future<SettingsValidationVm?> Function() validateHost,
}) async {
  final local = validateSetupDraft(setup: setup, draft: draft);
  final host = await validateHost();
  return confirmRefusal(local: local, host: host);
}

/// The copies a send would carry for this draft, clamped to what the printer reported.
int printCopiesForDraft(PrintSetupVm setup, Map<String, dynamic> draft) =>
    clampCopies((draft['copies'] as num?)?.toInt() ?? 1, setup.copiesMin, setup.copiesMax);

/// The pages-per-sheet a send would carry, or null when the printer listed a set of modes and the draft's
/// value is not in it. An empty list is the printer saying nothing, and silence is not a refusal (6.19).
int? pagesPerSheetForDraft(PrintSetupVm setup, Map<String, dynamic> draft) {
  final draftPagesPerSheet = (draft['pagesPerSheet'] as num?)?.toInt();
  final offered = setup.pagesPerSheetModes;
  final unlisted =
      draftPagesPerSheet != null && offered.isNotEmpty && !offered.contains(draftPagesPerSheet);
  return unlisted ? null : draftPagesPerSheet;
}

/// The collation a send would carry: the draft's answer, or collated when nothing set one yet.
bool collateForDraft(Map<String, dynamic> draft) => (draft['collate'] as bool?) ?? true;

/// The draft a printer's own reported defaults produce: what TolbaBridge.initializePrintDraft seeds, moved
/// here so "the draft is still at this printer's defaults" is one definition instead of two. Only what the
/// printer actually reported is seeded; an absent or blank value stays absent, so the submit omits it and the
/// printer falls back to its own default. The host's own "let the printer decide" id is kept as reported.
Map<String, dynamic> hostDefaultDraft(PrintSetupVm setup) {
  final draft = <String, dynamic>{};
  void seed(String key, dynamic reported) {
    final text = reported?.toString().trim() ?? '';
    if (text.isNotEmpty) draft[key] = text;
  }

  draft['copies'] = ((setup.defaults['copies'] as num?)?.toInt() ?? 1).clamp(1, 999);
  seed('protocol', setup.defaults['protocol']);
  seed('orientation', setup.defaults['orientation']);
  seed('paperSize', setup.defaults['paperSize']);
  seed('paperSource', setup.defaults['paperSource']);
  seed('quality', setup.defaults['quality']);
  seed('colorMode', setup.defaults['colorMode']);
  seed('duplexMode', setup.defaults['duplexMode']);
  seed('scalingMode', setup.defaults['scalingMode']);
  // 34.26.b: the output order, when the host's own defaults name one. Absent stays absent: the app then sends
  // nothing and the printer prints in the order the file has.
  seed('outputOrder', setup.defaults['outputOrder']);
  seed('mediaType', setup.defaults['mediaType']);
  draft['pageRange'] = setup.pageRange;
  return draft;
}

/// Whether [draft] is exactly what [setup]'s own defaults produce, comparing only the keys either side has.
/// A key the user added, removed or changed makes this false, which is what keeps a hand-edited draft off the
/// defaults shortcut.
bool draftAtHostDefaults(Map<String, dynamic> draft, PrintSetupVm setup) {
  final defaults = hostDefaultDraft(setup);
  final keys = <String>{...draft.keys, ...defaults.keys};
  for (final key in keys) {
    final a = draft[key];
    final b = defaults[key];
    if (a == null && b == null) continue;
    if ('$a' != '$b') return false;
  }
  return true;
}
