import 'app_models.dart';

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
    this.checkedFields = const <String>[],
    this.notCheckedFields = const <String>[],
  });

  /// `field: value` for each draft value the printer's own list does not offer.
  final List<String> blocked;

  /// Fields a reported list agreed with.
  final List<String> checkedFields;

  /// Fields with no reported list to compare against.
  final List<String> notCheckedFields;

  /// A send may continue only when nothing here was refused. "Not checked"
  /// does not refuse: it is a gap to show, not a verdict.
  bool get allowsSend => blocked.isEmpty;
}

/// Row 7.3's settings that nothing in the payload can decide: no printer list
/// and no host check covers them, so they are always reported as not checked.
const List<String> kSetupUncheckableFields = <String>[
  'resolution',
  'duplexEdge',
  'scalingMode',
  'margins',
  'borderless',
  'finishing',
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
    } else {
      blocked.add('$field: $raw');
    }
  }

  check('paperSize', setup?.paperSizes);
  check('paperSource', setup?.inputTrays);
  check('quality', setup?.qualities);
  check('colorMode', setup?.colorModes);
  check('duplexMode', setup?.duplexModes);
  check('orientation', setup?.orientations);
  check('mediaType', setup?.mediaTypes);

  notChecked.addAll(kSetupUncheckableFields);

  return SetupValidationReport(
    blocked: blocked,
    checkedFields: checked,
    notCheckedFields: notChecked,
  );
}
