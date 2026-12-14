/// Rows 50.14 to 50.19: the capability matrix as one plain sentence.
///
/// Only attributes the engine CONFIRMED become words. An unknown attribute is
/// left out and never written as a negation (an unknown "duplex" must not turn
/// into "single-sided"). Every part keeps the attribute it came from, its
/// source and the time it was verified, so the screen can show where a phrase
/// came from. Source and time are read from the payload; when the engine does
/// not send them the part says so instead of inventing them.
enum CapabilityFact { color, duplex, paper, tray }

class SummaryPart {
  const SummaryPart({
    required this.fact,
    required this.attributeId,
    required this.key,
    this.args = const {},
    this.source,
    this.verifiedAt,
  });

  final CapabilityFact fact;
  final String attributeId;

  /// Locale-table key, see capabilitySummaryText.
  final String key;
  final Map<String, String> args;
  final String? source;
  final DateTime? verifiedAt;

  bool get traceable => (source ?? '').isNotEmpty && verifiedAt != null;
}

class CapabilitySummary {
  const CapabilitySummary(this.parts, {this.verifiedAt, this.stale = false});
  final List<SummaryPart> parts;

  /// Oldest verification time among the parts that carry one.
  final DateTime? verifiedAt;

  /// True when that time is older than the allowed age, so the summary is
  /// regenerated from a fresh read before it is trusted again.
  final bool stale;

  bool get isEmpty => parts.isEmpty;
}

const Duration kCapabilityMaxAge = Duration(days: 7);

DateTime? _time(Object? v) {
  if (v is num && v > 0) {
    return DateTime.fromMillisecondsSinceEpoch(v.toInt(), isUtc: true);
  }
  if (v is String && v.isNotEmpty) {
    final n = int.tryParse(v);
    if (n != null && n > 0) return DateTime.fromMillisecondsSinceEpoch(n, isUtc: true);
    return DateTime.tryParse(v)?.toUtc();
  }
  return null;
}

String _state(Map a) =>
    (a['state'] ?? a['status'] ?? '').toString().trim().toLowerCase();

bool _confirmedYes(String s) => const {'supported', 'confirmed', 'ok', 'true'}.contains(s);

/// Row 50.15: a value the engine reported is not a value the engine confirmed.
///
/// The host sends a confidence beside every attribute, and its own rules make a SUPPORTED state that is
/// only partial or unverified common: a LIMITED capability query gives state SUPPORTED with confidence
/// REPORTED, and values saved without a recorded sync give state SUPPORTED with confidence INFERRED
/// (CapabilityConfidence, rules R3 and R4). Reading the state alone worded both as facts the printer had
/// confirmed, which is the one thing this summary must not do. So a POSITIVE claim - colour, paper, trays,
/// two-sided - needs CONFIRMED, and anything else is left out rather than hedged: an omitted attribute says
/// nothing, a hedged one still reads as a claim.
///
/// Two deliberate exceptions, both written down rather than implied:
///  - An attribute with no confidence at all falls back to its state. That is what a payload stored by an
///    older build looks like, and the state is then the only confirmation the app has. The rule can only
///    remove claims, never add one, so the fallback cannot invent support.
///  - An explicit negative (the printer said it cannot) is still worded as a negation whatever its
///    confidence: the host documents that shape as the printer's own statement, and "one-sided printing"
///    is a thing the device said, not a thing we inferred from silence.
bool _confirmedConfidence(Map a) {
  final c = (a['confidence'] ?? a['attributeConfidence'] ?? '').toString().trim().toUpperCase();
  if (c.isEmpty) return true; // older payload: the state is the confirmation it has
  return c == 'CONFIRMED';
}
bool _confirmedNo(String s) => const {'unsupported', 'notsupported', 'disabled', 'false'}.contains(s);

CapabilityFact? _factOf(Map a) {
  // The host's own keys first: FlutterUiBridgeMapper.printerCapabilities sends
  // key/label/value/state/source/lastVerifiedAt/confidence, and a reader that only knew id/name
  // dropped every attribute the app actually sent - the card showed nothing while the tests passed
  // on a map the host has never produced. id/name stay as the fallback for a payload stored by an
  // older build.
  final id =
      '${a['key'] ?? a['id'] ?? a['name'] ?? ''} ${a['label'] ?? ''}'.toLowerCase();
  if (id.contains('duplex') || id.contains('وجهين') || id.contains('sides')) return CapabilityFact.duplex;
  if (id.contains('color') || id.contains('colour') || id.contains('لون')) return CapabilityFact.color;
  // supportedPaperSources is the tray list, so "source" has to be read before "paper" - the host's
  // key for it is supportedPaperSources, which would otherwise land in the paper fact.
  if (id.contains('tray') ||
      id.contains('source') ||
      id.contains('input') ||
      id.contains('درج') ||
      id.contains('مصادر')) {
    return CapabilityFact.tray;
  }
  if (id.contains('paper') || id.contains('media') || id.contains('ورق')) return CapabilityFact.paper;
  return null;
}

List<String> _values(Object? v) => v
    .toString()
    .split(RegExp(r'[,;،/|]'))
    .map((e) => e.trim())
    .where((e) => e.isNotEmpty)
    .toList();

final _paper = RegExp(r'\b(A[0-9]|B[0-9]|Letter|Legal|Tabloid)\b', caseSensitive: false);

/// A source that names no drawer: the device's own "pick anything" entry. Counting it as a tray
/// invents a drawer the printer never mentioned.
bool _isAutoSource(String s) {
  final t = s.trim().toLowerCase();
  return t.isEmpty || t.startsWith('auto') || t == 'any' || t == 'default';
}

/// Builds the summary. [now] is injectable for the staleness check.
CapabilitySummary buildCapabilitySummary(Map<String, dynamic>? capabilities, {DateTime? now}) {
  final raw = (capabilities?['attributes'] as List?) ?? const [];
  final byFact = <CapabilityFact, Map>{};
  for (final item in raw) {
    if (item is! Map) continue;
    final f = _factOf(item);
    if (f == null) continue;
    final s = _state(item);
    if (!_confirmedYes(s) && !_confirmedNo(s)) continue; // unknown or odd: omitted
    byFact.putIfAbsent(f, () => item);
  }

  final parts = <SummaryPart>[];
  SummaryPart part(CapabilityFact f, Map a, String key, [Map<String, String> args = const {}]) =>
      SummaryPart(
        fact: f,
        attributeId: '${a['key'] ?? a['id'] ?? a['name'] ?? ''}',
        key: key,
        args: args,
        source: (a['source'] ?? a['capabilitySource'] ?? '').toString().isEmpty
            ? null
            : (a['source'] ?? a['capabilitySource']).toString(),
        verifiedAt: _time(
            a['lastVerifiedAt'] ?? a['verifiedAt'] ?? a['lastVerified'] ?? a['checkedAt']),
      );

  final color = byFact[CapabilityFact.color];
  if (color != null) {
    final vals = _values(color['value'] ?? '').map((e) => e.toLowerCase()).toList();
    if (_confirmedYes(_state(color)) && _confirmedConfidence(color)) {
      final hasColor = vals.any((v) => v.contains('color') || v.contains('colour') || v.contains('لون') || v.contains('rgb'));
      final hasMono = vals.any((v) => v.contains('mono') || v.contains('gray') || v.contains('grey') || v.contains('black') || v.contains('أبيض'));
      if (hasColor) {
        parts.add(part(CapabilityFact.color, color, 'color'));
      } else if (hasMono) {
        parts.add(part(CapabilityFact.color, color, 'monoOnly'));
      }
      // A confirmed state with no readable value says nothing about colour.
    } else if (_confirmedNo(_state(color))) {
      parts.add(part(CapabilityFact.color, color, 'monoOnly'));
    }
  }

  final paper = byFact[CapabilityFact.paper];
  if (paper != null && _confirmedYes(_state(paper)) && _confirmedConfidence(paper)) {
    final sizes = _paper
        .allMatches('${paper['value'] ?? ''}')
        .map((m) => m.group(0)!.toUpperCase())
        .toSet()
        .toList();
    if (sizes.isNotEmpty) parts.add(part(CapabilityFact.paper, paper, 'paper', {'sizes': sizes.join('|')}));
  }

  final tray = byFact[CapabilityFact.tray];
  if (tray != null && _confirmedYes(_state(tray)) && _confirmedConfidence(tray)) {
    // The host sends the sources as a list of names (AUTO,tray-1), not as a count, so the number in
    // the string is the tray's own number, not how many there are: reading the first digit said "one
    // tray" for a printer that listed two sources, and said it again for a printer whose only entry
    // was the device's own "auto" - a drawer it never named. Count the named sources instead, and
    // keep reading a bare number as a count for payloads stored by an older build.
    final raw = '${tray['value'] ?? ''}'.trim();
    final bare = int.tryParse(raw);
    final int count = bare ?? _values(raw).where((s) => !_isAutoSource(s)).length;
    if (count == 1) {
      parts.add(part(CapabilityFact.tray, tray, 'tray1'));
    } else if (count > 1) {
      parts.add(part(CapabilityFact.tray, tray, 'trays', {'n': '$count'}));
    }
  }

  final duplex = byFact[CapabilityFact.duplex];
  if (duplex != null) {
    // The host's state says the attribute has a value, not what the value means: a printer whose
    // supportedDuplexModes is "NONE" arrives as state SUPPORTED, and reading the state alone made
    // the card claim two-sided printing for a one-sided device. The value decides, and a state with
    // no readable value says nothing - the same rule colour already follows.
    final vals = _values(duplex['value']).map((e) => e.toLowerCase()).toList();
    final saysDuplex = vals.any((v) =>
        v.contains('duplex') || v.contains('two-sided') || v.contains('وجهين'));
    final saysSimplex = vals.any((v) =>
        v == 'none' ||
        v.contains('simplex') ||
        v.contains('one-sided') ||
        v.contains('single'));
    if (saysDuplex && _confirmedConfidence(duplex)) {
      parts.add(part(CapabilityFact.duplex, duplex, 'duplex'));
    } else if (saysSimplex || _confirmedNo(_state(duplex))) {
      parts.add(part(CapabilityFact.duplex, duplex, 'simplex'));
    }
  }

  DateTime? oldest;
  for (final p in parts) {
    final t = p.verifiedAt;
    if (t != null && (oldest == null || t.isBefore(oldest))) oldest = t;
  }
  final n = (now ?? DateTime.now()).toUtc();
  final stale = oldest != null && n.difference(oldest) > kCapabilityMaxAge;
  return CapabilitySummary(parts, verifiedAt: oldest, stale: stale);
}

const Map<String, Map<String, String>> _xs = {
  'ar': {
    'color': 'طباعة ملونة وأبيض وأسود',
    'monoOnly': 'أبيض وأسود فقط',
    'paper': 'ورق {sizes}',
    'tray1': 'درج واحد',
    'trays': '{n} أدراج',
    'duplex': 'طباعة على الوجهين',
    'simplex': 'طباعة على وجه واحد',
    'title': 'ملخص الطابعة',
    'details': 'التفاصيل الكاملة',
    'verified': 'آخر تحقق: {d}',
    'stale': 'البيانات قديمة، تُحدَّث عند الفتح',
    'source': 'المصدر: {s}',
    'noSource': 'المصدر أو وقت التحقق غير مسجّل بعد',
    'none': 'لا توجد بيانات مؤكدة عن هذه الطابعة بعد',
    'and': 'و',
  },
  'en': {
    'color': 'Color and black and white',
    'monoOnly': 'Black and white only',
    'paper': 'Paper {sizes}',
    'tray1': 'one tray',
    'trays': '{n} trays',
    'duplex': 'two-sided printing',
    'simplex': 'one-sided printing',
    'title': 'Printer summary',
    'details': 'Full details',
    'verified': 'Last verified: {d}',
    'stale': 'Data is old, refreshed when opened',
    'source': 'Source: {s}',
    'noSource': 'Source or verification time not recorded yet',
    'none': 'No confirmed data about this printer yet',
    'and': 'and',
  },
};

String capabilitySummaryText(String locale, String key, [Map<String, String> args = const {}]) {
  final t = _xs[locale.startsWith('ar') ? 'ar' : 'en']!;
  var s = t[key] ?? key;
  args.forEach((k, v) => s = s.replaceAll('{$k}', v));
  return s;
}

/// One phrase for a part. Paper sizes join with the locale's "and".
String partText(String locale, SummaryPart p) {
  if (p.key == 'paper') {
    final sizes = p.args['sizes']!.split('|');
    final ar = locale.startsWith('ar');
    final String joined;
    if (sizes.length == 1) {
      joined = sizes.first;
    } else if (ar) {
      // Arabic attaches "and" to the next word: A4 وA5.
      joined = [sizes.first, ...sizes.skip(1).map((e) => 'و$e')].join(' ');
    } else {
      joined = '${sizes.sublist(0, sizes.length - 1).join(', ')} and ${sizes.last}';
    }
    return capabilitySummaryText(locale, 'paper', {'sizes': joined});
  }
  return capabilitySummaryText(locale, p.key, p.args);
}

/// The whole sentence, parts joined with a comma that fits the locale.
String summarySentence(String locale, CapabilitySummary s) {
  final sep = locale.startsWith('ar') ? '، ' : ', ';
  return s.parts.map((p) => partText(locale, p)).join(sep);
}
