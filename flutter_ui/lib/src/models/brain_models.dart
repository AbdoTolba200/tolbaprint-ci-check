// View models for the on-device suggestion layer (suggestion bridge methods).
//
// Every parser is tolerant: a missing or wrongly typed field becomes an
// honest default and never throws. The UI treats `ok == false` as "no
// suggestion" and shows nothing.

/// Print options a suggestion may carry. Anything else is dropped.
const List<String> kSuggestionKeys = <String>[
  'paperSize',
  'colorMode',
  'duplexMode',
  'quality',
];

/// Extra keys a typed request may fill: the number of copies (a number
/// string) and the paper tray. Only used by the free-text field.
const List<String> kRequestExtraKeys = <String>['copies', 'paperSource'];

/// Document kinds the host may report. Anything else is dropped.
const List<String> kDocKinds = <String>[
  'photo',
  'document',
  'spreadsheet',
  'slides',
  'form',
  'receipt',
  'id_card',
  'other',
];

/// Longest free-text request the host accepts.
const int kRequestMaxLength = 280;

/// The settings the on-device model fills, and the only ones the UI reads
/// back from it. A key outside this list is dropped.
const List<String> kSettingKeys = <String>[
  'paperSize',
  'colorMode',
  'duplexMode',
  'quality',
  'paperSource',
  'copies',
];

/// Finishing the engine can be asked for but this app has no control for. A
/// refusal may name one of these; a value or a question may not.
const List<String> kFinishingKeys = <String>['staple', 'punch', 'bind'];

/// Why a setting the user asked for could not be used as asked. Any other
/// code, or none, gets the plain wording (`refuse.UNKNOWN`).
const List<String> kRefusalReasons = <String>[
  'NOT_SUPPORTED',
  'CAPABILITY_UNKNOWN',
  'GATE_REJECTED',
  'CONFLICT',
];

/// A setting the user asked for that the printer will not take that way, and
/// what the screen kept instead. The UI says this out loud: a value swapped
/// without a word is a bug.
class RefusalVm {
  const RefusalVm({
    required this.key,
    this.requested = '',
    this.applied = '',
    this.reason = '',
  });

  /// One of [kSettingKeys]. The parser drops anything else.
  final String key;

  /// The value that was asked for (a host value id, or empty).
  final String requested;

  /// The value the screen kept (empty when nothing was set).
  final String applied;

  /// One of [kRefusalReasons], or empty when the host named none.
  final String reason;

  factory RefusalVm.fromMap(Map<dynamic, dynamic> map) => RefusalVm(
        key: map['key']?.toString() ?? '',
        requested: map['requested']?.toString() ?? '',
        applied: map['applied']?.toString() ?? '',
        // The host names the reason as `code` (older builds: `reason`).
        reason: map['code']?.toString() ?? map['reason']?.toString() ?? '',
      );
}

/// A value the request left open, which the user has to pick before the
/// setting can be filled. The host names the setting and the values it
/// allows; the question itself is always the app's own text, never the
/// host's words.
class ClarificationVm {
  const ClarificationVm({required this.key, this.options = const <String>[]});

  const ClarificationVm.none()
      : key = '',
        options = const <String>[];

  /// One of [kSettingKeys], or empty when there is nothing to ask.
  final String key;

  /// Values the host allows for [key], in the order it sent them.
  final List<String> options;

  bool get asks => key.isNotEmpty;

  /// Tolerant: the host may send a map with `key` (or `setting`) and
  /// `options` (or `values`), or just the setting name as a string. Any
  /// wording it sends is ignored on purpose, so no text from the host ever
  /// reaches the screen.
  factory ClarificationVm.fromMap(Object? raw) {
    String key = '';
    Object? options;
    if (raw is Map) {
      key = raw['key']?.toString() ?? raw['setting']?.toString() ?? '';
      options = raw['options'] ?? raw['values'];
    } else if (raw is String) {
      key = raw;
    }
    if (!kSettingKeys.contains(key)) return const ClarificationVm.none();
    final out = <String>[];
    if (options is List) {
      for (final o in options) {
        final v = o is Map
            ? (o['id'] ?? o['value'])?.toString() ?? ''
            : o?.toString() ?? '';
        if (v.isNotEmpty && !out.contains(v)) out.add(v);
      }
    }
    return ClarificationVm(key: key, options: out);
  }
}

List<RefusalVm> _refusalsOf(Object? raw) {
  if (raw is! List) return const <RefusalVm>[];
  final out = <RefusalVm>[];
  for (final e in raw) {
    if (e is! Map) continue;
    final r = RefusalVm.fromMap(e);
    if (!kSettingKeys.contains(r.key) && !kFinishingKeys.contains(r.key)) continue;
    // One line per setting: a repeated key would only say it twice.
    if (out.any((x) => x.key == r.key)) continue;
    out.add(r);
  }
  return out;
}

class BrainConsentVm {
  const BrainConsentVm({
    required this.available,
    required this.ok,
    this.accepted = false,
    this.acceptedVersion = 0,
    this.currentVersion = 1,
    this.acceptedAtMs = 0,
    this.providerId = '',
    this.needsReask = false,
    this.error = '',
  });

  /// Host without the methods (old native build) or a failed channel call.
  const BrainConsentVm.unavailable()
      : available = false,
        ok = false,
        accepted = false,
        acceptedVersion = 0,
        currentVersion = 1,
        acceptedAtMs = 0,
        providerId = '',
        needsReask = false,
        error = 'UNAVAILABLE';

  final bool available;
  final bool ok;
  final bool accepted;
  final int acceptedVersion;
  final int currentVersion;
  final int acceptedAtMs;

  /// Provider the consent was granted for (empty when none).
  final String providerId;

  /// The host asks for a fresh consent (version or terms changed).
  final bool needsReask;
  final String error;

  /// True only when the user accepted the CURRENT consent version and the
  /// host does not ask again.
  bool get upToDate =>
      ok && accepted && acceptedVersion >= currentVersion && !needsReask;

  /// Up to date AND granted for [provider]. A different provider needs a new
  /// consent, so this is what the key-entry flow checks.
  bool coversProvider(String provider) =>
      upToDate && provider.isNotEmpty && providerId == provider;

  factory BrainConsentVm.fromMap(Map<dynamic, dynamic>? map) => BrainConsentVm(
        available: true,
        ok: map?['ok'] == true,
        accepted: map?['accepted'] == true,
        acceptedVersion: _int(map?['acceptedVersion']),
        currentVersion: _int(map?['currentVersion'], 1),
        acceptedAtMs: _int(map?['acceptedAtMs']),
        providerId: map?['providerId']?.toString() ?? '',
        needsReask: map?['needsReask'] == true,
        error: map?['error']?.toString() ?? '',
      );
}

/// The host asks before overwriting settings the user already chose. Nothing in a
/// [SuggestionVm] that carries this may be applied until the user answers. The
/// question's wording is always the app's: host text never reaches the screen.
class OverwriteAskVm {
  const OverwriteAskVm({required this.asks, this.keys = const <String>[]});

  const OverwriteAskVm.none()
      : asks = false,
        keys = const <String>[];

  final bool asks;

  /// Which of [kSettingKeys] the request would change, when the host knows. Empty means it does not.
  final List<String> keys;

  /// Tolerant like [ClarificationVm.fromMap]: `true`, or a map with `keys`. Anything else is no ask.
  factory OverwriteAskVm.fromMap(Object? raw) {
    if (raw == true) return const OverwriteAskVm(asks: true);
    if (raw is Map && raw['ask'] == true) {
      final k = raw['keys'];
      final out = <String>[
        if (k is List)
          for (final e in k)
            if (kSettingKeys.contains(e?.toString())) e.toString(),
      ];
      return OverwriteAskVm(asks: true, keys: out.toSet().toList(growable: false));
    }
    return const OverwriteAskVm.none();
  }
}

class SuggestionVm {
  const SuggestionVm({
    required this.ok,
    this.values = const <String, String>{},
    this.reason = '',
    this.docKind = '',
    this.clarification = const ClarificationVm.none(),
    this.refusals = const <RefusalVm>[],
    this.overwriteAsk = const OverwriteAskVm.none(),
    this.answer = '',
    this.disabled = false,
  });

  const SuggestionVm.none()
      : ok = false,
        disabled = false,
        values = const <String, String>{},
        reason = '',
        docKind = '',
        clarification = const ClarificationVm.none(),
        refusals = const <RefusalVm>[],
        overwriteAsk = const OverwriteAskVm.none(),
        answer = '';

  final bool ok;

  /// 50.42: the user switched suggestions off in Settings, so the bridge
  /// answered without asking the host. Kept apart from [SuggestionVm.none] on
  /// purpose - a caller must be able to tell "you turned this off" from "the
  /// host had nothing to suggest", or the next caller draws the wrong thing.
  final bool disabled;

  /// The answer when suggestions are switched off: no values, and a flag that
  /// says why it is empty.
  const SuggestionVm.disabled()
      : ok = false,
        disabled = true,
        values = const <String, String>{},
        reason = '',
        docKind = '',
        clarification = const ClarificationVm.none(),
        refusals = const <RefusalVm>[],
        overwriteAsk = const OverwriteAskVm.none(),
        answer = '';

  /// Only keys in [kSuggestionKeys] and [kRequestExtraKeys], only non-empty
  /// strings.
  final Map<String, String> values;

  /// Plain reason key: `history` (your last prints) or `printer`.
  final String reason;

  /// What the host thinks the document is (one of [kDocKinds]), or empty.
  final String docKind;

  /// A value the request left open, when the host asks for one.
  final ClarificationVm clarification;

  /// Settings the host narrowed or refused, with the reason it gave.
  final List<RefusalVm> refusals;

  /// Set when the host wants to ask before changing settings the user chose.
  /// [values] then holds only what the host would change, and none of it is applied.
  final OverwriteAskVm overwriteAsk;

  /// The app's own sentence about the printer, when the request was a question. Plain text, already
  /// trimmed. Empty means there is no answer: absent, null, blank or not a string.
  final String answer;

  bool get hasValues => ok && values.isNotEmpty;

  factory SuggestionVm.fromMap(Map<dynamic, dynamic>? map) {
    final raw = map?['values'];
    final out = <String, String>{};
    if (raw is Map) {
      for (final key in [...kSuggestionKeys, ...kRequestExtraKeys]) {
        final v = raw[key]?.toString() ?? '';
        if (v.isNotEmpty) out[key] = v;
      }
    }
    return SuggestionVm(
      ok: map?['ok'] == true,
      values: out,
      reason: map?['reason']?.toString() ?? '',
      docKind: kDocKinds.contains(map?['docKind']?.toString())
          ? map!['docKind'].toString()
          : '',
      clarification: ClarificationVm.fromMap(
          map?['clarify'] ?? map?['clarification'] ?? map?['ask']),
      refusals: _refusalsOf(map?['refusals'] ?? map?['narrowed']),
      overwriteAsk: OverwriteAskVm.fromMap(map?['overwriteAsk']),
      answer: map?['answer'] is String ? (map!['answer'] as String).trim() : '',
    );
  }
}

class FaultExplanationVm {
  const FaultExplanationVm({
    required this.ok,
    this.faultKey = '',
    this.actionKeys = const <String>[],
    this.dbRecordRef = '',
    this.dbMeaningEn = '',
    this.dbMeaningAr = '',
    this.dbStepsEn = '',
    this.dbStepsAr = '',
    this.dbAppAction = '',
  });

  const FaultExplanationVm.none() : this(ok: false);

  final bool ok;
  final String faultKey;
  final List<String> actionKeys;

  /// The vendor error-code table's own reference for this fault, or empty when the table had no answer.
  /// When it is set the fault line shows the maker's meaning and steps under its own marker.
  final String dbRecordRef;

  /// The maker's meaning, in both languages the app shows. Empty when there is no table answer.
  final String dbMeaningEn;
  final String dbMeaningAr;

  /// The maker's own steps, newline separated as the host sends them.
  final String dbStepsEn;
  final String dbStepsAr;

  /// The database's own action for this fault: guide_fix, order_supplies, replace_supplies, wait,
  /// service, refuse. Empty when the answer did not come from the table. The fix animation is chosen
  /// from this and from nothing else.
  final String dbAppAction;

  bool get hasDbAnswer => dbRecordRef.isNotEmpty;

  String dbMeaning(String languageCode) =>
      languageCode == 'ar' ? dbMeaningAr : dbMeaningEn;

  List<String> dbSteps(String languageCode) {
    final raw = languageCode == 'ar' ? dbStepsAr : dbStepsEn;
    return raw
        .split('\n')
        .map((e) => e.trim())
        .where((e) => e.isNotEmpty)
        .toList(growable: false);
  }

  factory FaultExplanationVm.fromMap(Map<dynamic, dynamic>? map) {
    final raw = map?['actionKeys'];
    return FaultExplanationVm(
      ok: map?['ok'] == true,
      faultKey: map?['faultKey']?.toString() ?? '',
      actionKeys: raw is List
          ? raw
              .map((e) => e?.toString() ?? '')
              .where((e) => e.isNotEmpty)
              .toList(growable: false)
          : const <String>[],
      dbRecordRef: map?['dbRecordRef']?.toString() ?? '',
      dbMeaningEn: map?['dbMeaningEn']?.toString() ?? '',
      dbMeaningAr: map?['dbMeaningAr']?.toString() ?? '',
      dbStepsEn: map?['dbStepsEn']?.toString() ?? '',
      dbStepsAr: map?['dbStepsAr']?.toString() ?? '',
      dbAppAction: map?['dbAppAction']?.toString() ?? '',
    );
  }
}

class SavedItemVm {
  const SavedItemVm({
    required this.id,
    required this.kind,
    required this.label,
    this.createdAtMs = 0,
  });

  final String id;

  /// `choice`, `term` or `habit`. Unknown kinds are shown as `choice`.
  final String kind;
  final String label;
  final int createdAtMs;

  factory SavedItemVm.fromMap(Map<dynamic, dynamic> map) => SavedItemVm(
        id: map['id']?.toString() ?? '',
        kind: map['kind']?.toString() ?? 'choice',
        label: map['label']?.toString() ?? '',
        createdAtMs: _int(map['createdAtMs']),
      );
}

class SavedItemsVm {
  const SavedItemsVm({
    required this.available,
    required this.ok,
    this.items = const <SavedItemVm>[],
    this.totalBytes = 0,
  });

  const SavedItemsVm.unavailable() : this(available: false, ok: false);

  final bool available;
  final bool ok;
  final List<SavedItemVm> items;
  final int totalBytes;

  factory SavedItemsVm.fromMap(Map<dynamic, dynamic>? map) {
    final raw = map?['items'];
    return SavedItemsVm(
      available: true,
      ok: map?['ok'] == true,
      items: raw is List
          ? raw
              .whereType<Map>()
              .map(SavedItemVm.fromMap)
              .where((e) => e.id.isNotEmpty)
              .toList(growable: false)
          : const <SavedItemVm>[],
      totalBytes: _int(map?['totalBytes']),
    );
  }
}

/// The kinds of things the device may have learned (MemoryDataApi kinds).
const List<String> kMemoryKinds = <String>[
  'example',
  'glossary',
  'phrases',
  'pref',
  'audit',
  'history',
];

/// The host sends ok as true or as the string "true".
bool memoryOk(Object? v) => v == true || v == 'true';

bool? _memoryBool(Object? v) {
  if (v is bool) return v;
  if (v == 'true') return true;
  if (v == 'false') return false;
  return null;
}

/// Host stats key for each kind (`phrases` has its own list methods) (the host names them differently).
const Map<String, String> kMemoryStatsKeys = <String, String>{
  'example': 'examples',
  'glossary': 'glossary',
  'phrases': 'phrases',
  'pref': 'prefs',
  'audit': 'audit',
  'history': 'pastPrints',
};

/// Counts per kind, plus the learning switch when the host reports one.
class MemoryStatsVm {
  const MemoryStatsVm({
    required this.ok,
    this.counts = const <String, int>{},
    this.learningEnabled,
  });

  const MemoryStatsVm.none() : this(ok: false);

  final bool ok;

  /// Keyed by [kMemoryKinds].
  final Map<String, int> counts;

  /// Null when the host does not report a learning switch.
  final bool? learningEnabled;

  int get total => counts.values.fold(0, (a, b) => a + b);

  factory MemoryStatsVm.fromMap(Map<dynamic, dynamic>? map) {
    final out = <String, int>{};
    kMemoryStatsKeys.forEach((kind, key) {
      final v = map?[key];
      final n = v is num ? v.toInt() : (v is String ? int.tryParse(v) : null);
      if (n != null && n >= 0) out[kind] = n;
    });
    return MemoryStatsVm(
      ok: memoryOk(map?['ok']),
      counts: out,
      learningEnabled: _memoryBool(map?['learningEnabled']),
    );
  }
}

class MemoryItemVm {
  const MemoryItemVm({
    required this.id,
    required this.title,
    this.detail = '',
    this.when = '',
  });

  /// Empty for audit lines, which cannot be deleted.
  final String id;

  /// Readable text, never the id: what was typed, the term, the setting...
  final String title;
  final String detail;
  final String when;

  bool get deletable => id.isNotEmpty;

  static String _s(Object? v) {
    if (v is String) return v.trim();
    if (v is num || v is bool) return v.toString();
    return '';
  }

  static String _time(Object? v) {
    if (v is! num || v <= 0) return '';
    final ms = v > 100000000000 ? v.toInt() : v.toInt() * 1000;
    final d = DateTime.fromMillisecondsSinceEpoch(ms);
    String two(int n) => n.toString().padLeft(2, '0');
    return '${d.year}-${two(d.month)}-${two(d.day)} ${two(d.hour)}:${two(d.minute)}';
  }

  static String _join(Iterable<String> parts, [String sep = ' · ']) =>
      parts.where((e) => e.isNotEmpty).join(sep);

  /// Shapes (MemoryDataApi): example {id, task, input, output, createdAt},
  /// glossary {id, term, canonical}, pref {id, key, value, count},
  /// audit {ts, event, task, code} (no id), history {id, printerId, paper,
  /// color, duplex, quality, copies, ts}.
  factory MemoryItemVm.fromMap(String kind, Map<dynamic, dynamic> m) {
    final id = _s(m['id']);
    switch (kind) {
      case 'example':
        return MemoryItemVm(
          id: id,
          title: _s(m['input']).isEmpty ? _s(m['task']) : _s(m['input']),
          detail: _s(m['output']),
          when: _time(m['createdAt']),
        );
      case 'glossary':
        return MemoryItemVm(
          id: id,
          title: _s(m['term']),
          detail: _s(m['canonical']),
        );
      case 'phrases':
        // {id, phrase, settings:{paperSize, ...}, count, createdAt}
        final st = m['settings'];
        final n = m['count'] is num ? (m['count'] as num).toInt() : 0;
        return MemoryItemVm(
          id: id,
          title: _s(m['phrase']),
          detail: _join([
            if (st is Map) ...st.values.map(_s),
            if (n > 1) '×$n',
          ]),
          when: _time(m['createdAt']),
        );
      case 'pref':
        final count = m['count'] is num ? (m['count'] as num).toInt() : 0;
        return MemoryItemVm(
          id: id,
          title: _s(m['key']),
          detail: _join([_s(m['value']), if (count > 1) '×$count']),
        );
      case 'audit':
        return MemoryItemVm(
          id: '',
          title: _s(m['event']),
          detail: _join([_s(m['task']), _s(m['code'])]),
          when: _time(m['ts']),
        );
      case 'history':
        final copies = m['copies'] is num ? (m['copies'] as num).toInt() : 0;
        return MemoryItemVm(
          id: id,
          title: _s(m['printerId']),
          detail: _join([
            _s(m['paper']),
            _s(m['color']),
            _s(m['duplex']),
            _s(m['quality']),
            if (copies > 0) '×$copies',
          ]),
          when: _time(m['ts']),
        );
    }
    return MemoryItemVm(id: id, title: id);
  }
}

/// Print option families the options guide explains, in the order it shows them.
const List<String> kOptionFamilyKeys = <String>[
  'paperSize',
  'paperSource',
  'colorMode',
  'duplexMode',
  'quality',
];

/// What the app does with one option value. Anything else is dropped.
const List<String> kOptionStates = <String>[
  'unchanged',
  'changed',
  'notListed',
  'notReported',
  'notChecked',
];

/// What each print option means on this printer, and what the app does with
/// every value. Read-only: nothing here can change a setting or submit a print.
class PrintOptionsGuideVm {
  const PrintOptionsGuideVm({
    required this.ok,
    this.families = const <OptionFamilyVm>[],
    this.finishing = const <String>[],
  });

  const PrintOptionsGuideVm.none() : this(ok: false);

  final bool ok;
  final List<OptionFamilyVm> families;

  /// Finishing the app cannot ask any printer for (staple, punch, bind).
  final List<String> finishing;

  bool get hasContent => ok && families.isNotEmpty;

  factory PrintOptionsGuideVm.fromMap(Map<dynamic, dynamic>? map) {
    final raw = map?['families'];
    final families = <OptionFamilyVm>[];
    if (raw is List) {
      for (final item in raw) {
        final family = OptionFamilyVm.fromMap(item);
        if (family.entries.isNotEmpty) families.add(family);
      }
    }
    final finish = map?['finishing'];
    return PrintOptionsGuideVm(
      ok: map?['ok'] == true,
      families: families,
      finishing: finish is List
          ? finish
              .map((e) => e?.toString() ?? '')
              .where((e) => e.isNotEmpty)
              .toList(growable: false)
          : const <String>[],
    );
  }
}

class OptionFamilyVm {
  const OptionFamilyVm({required this.key, this.entries = const <OptionValueVm>[]});

  final String key;
  final List<OptionValueVm> entries;

  factory OptionFamilyVm.fromMap(Object? raw) {
    if (raw is! Map) return const OptionFamilyVm(key: '');
    final key = raw['key']?.toString() ?? '';
    if (!kOptionFamilyKeys.contains(key)) return const OptionFamilyVm(key: '');
    final list = raw['entries'];
    final entries = <OptionValueVm>[];
    if (list is List) {
      for (final item in list) {
        final value = OptionValueVm.fromMap(item);
        if (value.value.isNotEmpty) entries.add(value);
      }
    }
    return OptionFamilyVm(key: key, entries: entries);
  }
}

class OptionValueVm {
  const OptionValueVm({required this.value, this.state = '', this.sentAs = ''});

  final String value;

  /// One of [kOptionStates], or empty when the host sent something else: an
  /// unknown state shows no line rather than a guess.
  final String state;

  /// What the app would send instead. Equal to [value] unless the state is
  /// `changed` or `notListed`.
  final String sentAs;

  factory OptionValueVm.fromMap(Object? raw) {
    if (raw is! Map) return const OptionValueVm(value: '');
    final value = raw['value']?.toString() ?? '';
    final state = raw['state']?.toString() ?? '';
    return OptionValueVm(
      value: value,
      state: kOptionStates.contains(state) ? state : '',
      sentAs: raw['sentAs']?.toString() ?? value,
    );
  }
}

/// The one thing worth saying first about a printer's own state. Keys only;
/// the wording lives in `brain_strings`.
const List<String> kStatusHeadlines = <String>[
  'offline',
  'paperJammed',
  'paperEmpty',
  'tonerEmpty',
  'error',
  'paperLow',
  'tonerLow',
  'warning',
  'degraded',
  'ready',
  'partlyReported',
  'unknown',
];

/// The four readings a status always carries, in the order the sheet shows them.
const List<String> kStatusLineKeys = <String>['online', 'paper', 'toner', 'error'];

/// Per reading, the states the host may send. A state outside its own reading
/// is dropped, so a paper state can never arrive as the answer for toner.
const Map<String, List<String>> kStatusLineStates = <String, List<String>>{
  'online': <String>[
    'ONLINE',
    'OFFLINE',
    'BUSY',
    'DEGRADED',
    'UNKNOWN',
    'NOT_REPORTED',
    'UNSUPPORTED',
  ],
  'paper': <String>[
    'READY',
    'LOW',
    'EMPTY',
    'JAMMED',
    'UNKNOWN',
    'NOT_REPORTED',
    'UNSUPPORTED',
  ],
  'toner': <String>['OK', 'LOW', 'EMPTY', 'UNKNOWN', 'NOT_REPORTED', 'UNSUPPORTED'],
  'error': <String>['NONE', 'WARNING', 'ERROR', 'UNKNOWN', 'NOT_REPORTED', 'UNSUPPORTED'],
};

/// The printer's own state in plain words. Read-only: nothing here can change a
/// setting or submit a print. A reading the printer did not give keeps its own
/// answer (`NOT_REPORTED`), never `READY`.
class PrinterStatusVm {
  const PrinterStatusVm({
    required this.ok,
    this.headline = '',
    this.lines = const <PrinterStatusLineVm>[],
  });

  const PrinterStatusVm.none() : this(ok: false);

  final bool ok;

  /// One of [kStatusHeadlines], or empty when the host sent something else.
  final String headline;

  /// Always the four readings of [kStatusLineKeys] when [hasContent] is true.
  final List<PrinterStatusLineVm> lines;

  bool get hasContent => ok && headline.isNotEmpty && lines.length == kStatusLineKeys.length;

  factory PrinterStatusVm.fromMap(Map<dynamic, dynamic>? map) {
    final rawHeadline = map?['headline']?.toString() ?? '';
    final ok = map?['ok'] == true && kStatusHeadlines.contains(rawHeadline);
    final byKey = <String, String>{};
    final raw = map?['lines'];
    if (raw is List) {
      for (final item in raw) {
        final line = PrinterStatusLineVm.fromMap(item);
        if (line.key.isEmpty) continue;
        // One line per reading: a repeat would say one thing twice.
        byKey.putIfAbsent(line.key, () => line.state);
      }
    }
    final lines = <PrinterStatusLineVm>[
      for (final key in kStatusLineKeys)
        if (byKey.containsKey(key)) PrinterStatusLineVm(key: key, state: byKey[key]!),
    ];
    return PrinterStatusVm(
      ok: ok,
      headline: ok ? rawHeadline : '',
      lines: ok ? lines : const <PrinterStatusLineVm>[],
    );
  }
}

class PrinterStatusLineVm {
  const PrinterStatusLineVm({required this.key, required this.state});

  /// One of [kStatusLineKeys], or empty when the host sent something else.
  final String key;

  /// A state name from that reading's own list in [kStatusLineStates].
  final String state;

  factory PrinterStatusLineVm.fromMap(Object? raw) {
    if (raw is! Map) return const PrinterStatusLineVm(key: '', state: '');
    final key = raw['key']?.toString() ?? '';
    final state = raw['state']?.toString() ?? '';
    final allowed = kStatusLineStates[key];
    if (allowed == null || !allowed.contains(state)) {
      return const PrinterStatusLineVm(key: '', state: '');
    }
    return PrinterStatusLineVm(key: key, state: state);
  }
}

/// The one thing worth saying about a diagnostics run. Keys only; the wording
/// lives in `brain_strings`.
const List<String> kDiagnosticsHeadlines = <String>[
  'noTests',
  'printerOffline',
  'networkUnreachable',
  'portClosed',
  'protocolUnsupported',
  'authFailure',
  'printerError',
  'statusNotReported',
  'failedUnexplained',
  'warningOnly',
  'nothingConcluded',
  'ready',
];

/// What a run means, and how much of it failed. The reading is made on the
/// device from the statuses the app already assigned; no model, no network.
class DiagnosticsReadingVm {
  const DiagnosticsReadingVm({
    required this.ok,
    this.headline = '',
    this.causes = const <DiagnosticsCauseVm>[],
    this.total = 0,
    this.failed = 0,
    this.warned = 0,
    this.unknown = 0,
    this.stale = false,
  });

  const DiagnosticsReadingVm.none() : this(ok: false);

  final bool ok;

  /// One of [kDiagnosticsHeadlines], or empty when the host sent something else.
  final String headline;
  final List<DiagnosticsCauseVm> causes;
  final int total;
  final int failed;
  final int warned;
  final int unknown;

  /// Every result came from the last discovery: it says what was true then.
  final bool stale;

  bool get hasContent => ok && headline.isNotEmpty && total > 0;

  factory DiagnosticsReadingVm.fromMap(Map<dynamic, dynamic>? map) {
    final ok = map?['ok'] == true;
    final headline = map?['headline']?.toString() ?? '';
    if (!ok || !kDiagnosticsHeadlines.contains(headline)) {
      return const DiagnosticsReadingVm.none();
    }
    final raw = map?['causes'];
    final causes = <DiagnosticsCauseVm>[];
    if (raw is List) {
      for (final item in raw) {
        final cause = DiagnosticsCauseVm.fromMap(item);
        if (cause.fault.isNotEmpty) causes.add(cause);
      }
    }
    int count(String key) {
      final v = map?[key];
      return v is num && v >= 0 ? v.toInt() : 0;
    }

    return DiagnosticsReadingVm(
      ok: true,
      headline: headline,
      causes: causes,
      total: count('total'),
      failed: count('failed'),
      warned: count('warned'),
      unknown: count('unknown'),
      stale: map?['stale'] == true,
    );
  }
}

class DiagnosticsCauseVm {
  const DiagnosticsCauseVm({required this.fault, required this.count});

  /// A cause code the app already separates, or empty when this build does not
  /// know it: an unknown cause shows no line rather than a guess.
  final String fault;
  final int count;

  factory DiagnosticsCauseVm.fromMap(Object? raw) {
    if (raw is! Map) return const DiagnosticsCauseVm(fault: '', count: 0);
    final fault = raw['fault']?.toString() ?? '';
    final n = raw['count'];
    if (!kDiagnosticsCauses.contains(fault) || n is! num || n <= 0) {
      return const DiagnosticsCauseVm(fault: '', count: 0);
    }
    return DiagnosticsCauseVm(fault: fault, count: n.toInt());
  }
}

/// The causes the app already separates (rows 12.4 and 12.5). Never mixed.
const List<String> kDiagnosticsCauses = <String>[
  'printer_offline',
  'network_unreachable',
  'port_closed',
  'protocol_unsupported',
  'auth_failure',
  'printer_error',
  'status_not_reported',
  'not_determined',
];

class MemoryListVm {
  const MemoryListVm({required this.ok, this.items = const <MemoryItemVm>[]});

  const MemoryListVm.none() : this(ok: false);

  final bool ok;
  final List<MemoryItemVm> items;

  factory MemoryListVm.fromMap(String kind, Map<dynamic, dynamic>? map) {
    final raw = map?['items'];
    return MemoryListVm(
      ok: memoryOk(map?['ok']),
      items: raw is List
          ? raw
              .whereType<Map>()
              .map((m) => MemoryItemVm.fromMap(kind, m))
              // Everything but the audit log needs an id to be deletable;
              // a line with neither text nor id is junk.
              .where((e) => e.title.isNotEmpty && (kind == 'audit' || e.id.isNotEmpty))
              .toList(growable: false)
          : const <MemoryItemVm>[],
    );
  }
}

int _int(Object? raw, [int fallback = 0]) =>
    raw is num ? raw.toInt() : fallback;
