/// Rows 7.3 / 7.4: presets, validation before send and what the host adjusted.
/// Shapes follow the host contract (getPrintPresets, validatePrintSettings, getPresetAdjustmentsForJob).
/// A field the host does not send is "not reported": it is never read as false, empty or "nothing adjusted".

import 'refusal_vocabulary.dart';

bool? _boolOrNull(Object? v) => v is bool ? v : null;

String? _strOrNull(Object? v) => v == null ? null : '$v';

List<String> _strings(Object? v) => v is List ? [for (final e in v) '$e'] : const <String>[];

Map<String, Object?> _settings(Object? v) => v is Map ? {for (final e in v.entries) '${e.key}': e.value} : const <String, Object?>{};

class PresetViolationVm {
  const PresetViolationVm({
    required this.field,
    required this.reason,
    this.params = const <String, String>{},
  });
  final String field;

  /// The host's key, never a sentence: COPIES_ABOVE_MAX, QUALITY_UNSUPPORTED. The screen words it.
  final String reason;

  /// The values that key's sentence needs, as the host sent them. Kept, not dropped: the sentence is
  /// not true without them ("at most 9" needs the 9).
  final Map<String, String> params;

  /// This refusal as the screen's vocabulary takes it.
  RefusalItem get item => RefusalItem(field: field, key: reason, params: params);

  static List<PresetViolationVm> list(Object? v) => v is List
      ? [
          for (final e in v)
            if (e is Map)
              PresetViolationVm(
                field: '${e['field'] ?? ''}',
                reason: '${e['reason'] ?? ''}',
                params: refusalParamsOf(e['params']),
              ),
        ]
      : const <PresetViolationVm>[];
}

class PresetAdjustmentVm {
  const PresetAdjustmentVm({required this.field, required this.from, required this.to, required this.reason});
  final String field;
  final String from;
  final String to;

  /// The host's key for why it adjusted this field, never a sentence.
  final String reason;

  /// This adjustment as the screen's vocabulary takes it. The host sends no params for an adjustment.
  RefusalItem get item => RefusalItem(field: field, key: reason);

  /// Null when the host did not send a list at all (not reported), as opposed to an empty list (nothing adjusted).
  static List<PresetAdjustmentVm>? listOrNull(Object? v) => v is List
      ? [
          for (final e in v)
            if (e is Map)
              PresetAdjustmentVm(field: '${e['field'] ?? ''}', from: '${e['from'] ?? ''}', to: '${e['to'] ?? ''}', reason: '${e['reason'] ?? ''}'),
        ]
      : null;
}

/// One of the fixed presets (Normal, Draft, High Quality, Photo, Duplex, Custom). Unsupported ones are refused,
/// with the reasons in [violations].
class PrintPresetVm {
  const PrintPresetVm({
    required this.kind,
    required this.label,
    required this.settings,
    required this.applicable,
    required this.violations,
    required this.notApplicableFields,
    required this.stampCheck,
  });
  final String kind;
  final String label;
  final Map<String, Object?> settings;

  /// null = the host could not tell (printer capabilities unknown). Not "no" and not "yes".
  final bool? applicable;
  final List<PresetViolationVm> violations;
  final List<String> notApplicableFields;

  /// null = not recorded; otherwise MATCHES or CHANGED.
  final String? stampCheck;

  factory PrintPresetVm.fromMap(Map<dynamic, dynamic> m) => PrintPresetVm(
        kind: '${m['kind'] ?? ''}',
        label: '${m['label'] ?? ''}',
        settings: _settings(m['settings']),
        applicable: _boolOrNull(m['applicable']),
        violations: PresetViolationVm.list(m['violations']),
        notApplicableFields: _strings(m['notApplicableFields']),
        stampCheck: _strOrNull(m['stampCheck']),
      );
}

/// A preset the user saved for this printer. The host ADJUSTS it to the printer's capabilities; it is not refused.
/// It must never be shown as applicable without [adjustments].
class StoredPresetVm {
  const StoredPresetVm({
    required this.name,
    required this.settings,
    required this.stampCheck,
    required this.ok,
    required this.adjusted,
    required this.adjustments,
    required this.reasons,
    required this.error,
  });
  final String name;
  final Map<String, Object?> settings;
  final String? stampCheck;
  final bool? ok;
  final bool? adjusted;

  /// null = the host did not report adjustments, which is different from an empty list (nothing adjusted).
  final List<PresetAdjustmentVm>? adjustments;
  /// The host's keys for why it refused this saved preset, never sentences.
  final List<String> reasons;
  final String? error;

  /// Those keys as the screen's vocabulary takes them.
  List<RefusalItem> get reasonItems => [for (final r in reasons) RefusalItem(field: '', key: r)];

  /// True only when the host reported the adjustments and they are empty.
  bool get nothingAdjusted => adjustments != null && adjustments!.isEmpty;

  factory StoredPresetVm.fromMap(Map<dynamic, dynamic> m) => StoredPresetVm(
        name: '${m['name'] ?? ''}',
        settings: _settings(m['settings']),
        stampCheck: _strOrNull(m['stampCheck']),
        ok: _boolOrNull(m['ok']),
        adjusted: _boolOrNull(m['adjusted']),
        adjustments: PresetAdjustmentVm.listOrNull(m['adjustments']),
        reasons: _strings(m['reasons']),
        error: _strOrNull(m['error']),
      );
}

class PrintPresetsVm {
  const PrintPresetsVm({
    required this.capabilitiesKnown,
    required this.capabilityStamp,
    required this.customPresetAvailable,
    required this.presets,
    required this.storedPresets,
  });
  final bool capabilitiesKnown;
  final String? capabilityStamp;
  final bool customPresetAvailable;
  final List<PrintPresetVm> presets;
  final List<StoredPresetVm> storedPresets;

  factory PrintPresetsVm.fromMap(Map<dynamic, dynamic> m) => PrintPresetsVm(
        capabilitiesKnown: m['capabilitiesKnown'] == true,
        capabilityStamp: _strOrNull(m['capabilityStamp']),
        customPresetAvailable: m['customPresetAvailable'] == true,
        presets: [for (final e in (m['presets'] as List? ?? const [])) if (e is Map) PrintPresetVm.fromMap(e)],
        storedPresets: [for (final e in (m['storedPresets'] as List? ?? const [])) if (e is Map) StoredPresetVm.fromMap(e)],
      );
}

/// The host's check of the settings before a send. Only the fields in [checkedFields] were checked.
class SettingsValidationVm {
  const SettingsValidationVm({
    required this.checked,
    required this.ok,
    required this.printerKnown,
    required this.violations,
    required this.checkedFields,
    required this.notCheckedFields,
  });
  final bool checked;

  /// null = not decided (nothing checked or the printer is unknown). Not "valid".
  final bool? ok;
  final bool printerKnown;
  final List<PresetViolationVm> violations;
  final List<String> checkedFields;
  final List<String> notCheckedFields;

  /// True only when the host checked and said ok.
  ///
  /// This is NOT the confirm rule. A host answer that checked nothing is a gap, not a refusal, and
  /// reading this as the rule is what stopped a healthy printer from being printed to (gate run
  /// 48209415241). The screen's rule is confirmRefusal in setup_validation.dart, which refuses only
  /// explicit negative evidence. This getter stays because the contract tests pin its meaning.
  bool get allowsSend => checked && ok == true;

  factory SettingsValidationVm.fromMap(Map<dynamic, dynamic> m) {
    final checked = m['checked'] == true;
    return SettingsValidationVm(
      checked: checked,
      ok: checked ? _boolOrNull(m['ok']) : null,
      printerKnown: m['printerKnown'] == true,
      violations: PresetViolationVm.list(m['violations']),
      checkedFields: _strings(m['checkedFields']),
      notCheckedFields: _strings(m['notCheckedFields']),
    );
  }
}

/// What the host adjusted for one job. [recorded] false = the job predates the record: say "not recorded".
class JobAdjustmentsVm {
  const JobAdjustmentsVm({required this.jobId, required this.recorded, required this.adjustments});
  final String jobId;
  final bool recorded;
  final List<PresetAdjustmentVm> adjustments;

  bool get nothingAdjusted => recorded && adjustments.isEmpty;

  factory JobAdjustmentsVm.fromMap(Map<dynamic, dynamic> m) {
    final list = PresetAdjustmentVm.listOrNull(m['adjustments']);
    // "recorded" with no list at all is not a record: it is read as not recorded.
    final recorded = m['recorded'] == true && list != null;
    return JobAdjustmentsVm(jobId: '${m['jobId'] ?? ''}', recorded: recorded, adjustments: recorded ? list : const []);
  }
}
