import 'app_models.dart';
import 'print_presets.dart';
import 'refusal_vocabulary.dart';

/// Row 7.3: the settings a send actually had checked, and the ones it did not.
///
/// The host validator answers for copies, pages per sheet and collation. Every
/// other setting in the row is checked here against the option lists this
/// printer reported in [PrintSetupVm]. A setting whose list the printer did not
/// report is "not checked" - never "valid", because there is no evidence for it
/// and a made-up pass is worse than an admitted gap.
class SetupValidationReport {
  const SetupValidationReport({
    this.blocked = const <String>[],
    this.blockedItems = const <RefusalItem>[],
    this.checkedFields = const <String>[],
    this.notCheckedFields = const <String>[],
  });

  /// `field: value` for each draft value the printer's own list does not offer. Kept for the tests and
  /// the callers that read the machine form; the screen reads [blockedItems].
  final List<String> blocked;

  /// The same refusals as [blocked], as a key and its values, so the screen can word them in the
  /// language on screen instead of showing `paperSize: A5`.
  final List<RefusalItem> blockedItems;

  /// Fields a reported list agreed with.
  final List<String> checkedFields;

  /// Fields with no reported list to compare against.
  final List<String> notCheckedFields;

  /// A send may continue only when nothing here was refused. "Not checked"
  /// does not refuse: it is a gap to show, not a verdict.
  bool get allowsSend => blocked.isEmpty;
}

/// The host's own words for "no choice made": the value it fills in when the user has not picked
/// anything, standing for the printer's own default. They are not choices, so there is nothing to
/// judge - and judging them refused a healthy printer's whole send.
///
/// Run 48196752872: the setup screen said "The printer cannot print these settings: paperSize:
/// UNKNOWN; quality: UNKNOWN; colorMode: AUTO; duplexMode: AUTO; mediaType: Auto" for a printer that
/// answers IPP on the network. Every one of those five is a sentinel the host itself had just filled
/// in, compared against option lists that hold real values, so each one came back refused and
/// allowsSend was false. UNKNOWN means the printer did not report it, never that it cannot print.
const Set<String> kSetupSentinelValues = <String>{'unknown', 'auto'};

/// Row 7.3's settings that nothing in the payload can decide: no printer list
/// and no host check covers them, so they are always reported as not checked.
const List<String> kSetupUncheckableFields = <String>[
  'resolution',
  'duplexEdge',
  'scalingMode',
  'margins',
  'borderless',
  // 34.11: 'finishing' left this list: the payload carries the value and the printer reports its
  // own finishings, so it is checked below like every other reported list.
  'outputBin',
];

/// Checks the draft against the printer's own option lists.
///
/// Copies, pages per sheet and collation are deliberately absent: the host
/// checks those, and a second opinion here would only disagree with the real
/// validator. Page range and presets are absent too - the preview layer and the
/// preset panel already refuse what they cannot accept.
SetupValidationReport validateSetupDraft({
  required PrintSetupVm? setup,
  required Map<String, dynamic> draft,
}) {
  final blocked = <String>[];
  final blockedItems = <RefusalItem>[];
  final checked = <String>[];
  final notChecked = <String>[];

  void check(String field, List<OptionItemVm>? options) {
    final raw = draft[field]?.toString().trim() ?? '';
    // Nothing chosen is nothing to judge.
    if (raw.isEmpty) return;
    final ids = (options ?? const <OptionItemVm>[])
        .map((o) => o.id.trim().toLowerCase())
        .where((id) => id.isNotEmpty)
        .toSet();
    if (ids.isEmpty) {
      notChecked.add(field);
      return;
    }
    if (ids.contains(raw.toLowerCase())) {
      checked.add(field);
      return;
    }
    // The printer did not offer this value. If the value is one of the host's "no choice" sentinels,
    // nobody picked it - the host wrote it because the user made no pick and the printer's default
    // applies. That is a gap to show, never a refusal: see kSetupSentinelValues.
    if (kSetupSentinelValues.contains(raw.toLowerCase())) {
      notChecked.add(field);
      return;
    }
    blocked.add('$field: $raw');
    blockedItems.add(RefusalItem(
      field: field,
      key: kSetupValueNotOfferedKey,
      // `field` travels in params too: the sentence names the setting, and the item's field is the
      // machine name the screen would otherwise have to look up a second time.
      params: {'field': field, 'value': raw},
    ));
  }

  check('paperSize', setup?.paperSizes);
  check('paperSource', setup?.inputTrays);
  check('quality', setup?.qualities);
  check('colorMode', setup?.colorModes);
  check('duplexMode', setup?.duplexModes);
  check('orientation', setup?.orientations);
  check('mediaType', setup?.mediaTypes);
  check('finishing', setup?.finishings);

  notChecked.addAll(kSetupUncheckableFields);

  return SetupValidationReport(
    blocked: blocked,
    blockedItems: blockedItems,
    checkedFields: checked,
    notCheckedFields: notChecked,
  );
}

/// What a confirm tap was refused for, split into the two things a person needs told apart: the
/// field reasons the host and the local check named, and whether anything could be checked at all.
class ConfirmRefusal {
  const ConfirmRefusal({
    this.reasons = const <String>[],
    this.items = const <RefusalItem>[],
    this.couldNotCheck = false,
  });

  /// `field: reason` in machine form, for logs and tests. Empty when nothing was named.
  final List<String> reasons;

  /// The same refusals as a key and its values, which is what the screen words. One entry per reason.
  final List<RefusalItem> items;

  /// True when the host could not check: it did not answer, it does not know this printer, or it
  /// answered "not ok" without naming a field.
  final bool couldNotCheck;

  /// Only these refuse a send.
  bool get refuses => reasons.isNotEmpty || couldNotCheck;
}

/// The whole confirm gate, in one place, so the screen and its tests cannot disagree about it.
///
/// The rule for the validate-to-send chain, stated once: only explicit negative evidence refuses.
/// A draft value the printer's own list does not offer refuses (that is [SetupValidationReport]);
/// a field reason the host named refuses; a printer the host does not know refuses; a host that
/// could not answer refuses. Everything else is a gap, and a gap never stops a print:
///
/// * a value the printer never reported is a gap - the app uses the printer's own default;
/// * a host answer that checked nothing because the printer reported no limits is a gap too.
///
/// The second one cost gate run 48209415241 a send on a healthy printer. The screen's rule was
/// `checked && ok == true`, so "not checked" read as a refusal, and a printer that answers IPP and
/// reports its settings could not be printed to at all. Absence of evidence is not evidence against
/// the print - the same sentence as the two gates fixed just before it.
ConfirmRefusal confirmRefusal({
  required SetupValidationReport local,
  required SettingsValidationVm? host,
}) {
  final reasons = <String>[...local.blocked];
  final items = <RefusalItem>[...local.blockedItems];
  if (host == null) {
    return ConfirmRefusal(reasons: reasons, items: items, couldNotCheck: true);
  }
  for (final v in host.violations) {
    reasons.add(v.reason.isEmpty ? v.field : '${v.field}: ${v.reason}');
    items.add(v.item);
  }
  final couldNotCheck =
      !host.printerKnown || (host.ok == false && host.violations.isEmpty && local.blocked.isEmpty);
  return ConfirmRefusal(reasons: reasons, items: items, couldNotCheck: couldNotCheck);
}
