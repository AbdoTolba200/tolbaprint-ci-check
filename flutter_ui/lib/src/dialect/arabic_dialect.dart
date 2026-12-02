/// Which Egyptian Arabic the user-facing wording follows. Cairene (plain
/// Egyptian) is the default and the fallback for everything.
enum ArabicDialect { cairene, alexandrian, saidi }

/// What the user chose in Settings. `auto` follows the dialect detected from
/// what the user types.
enum ArabicDialectPref { auto, cairene, alexandrian, saidi }

String _normalize(String input) {
  final b = StringBuffer();
  for (final r in input.runes) {
    // Drop diacritics and tatweel.
    if ((r >= 0x064B && r <= 0x065F) || r == 0x0640 || r == 0x0670) continue;
    switch (r) {
      case 0x0623: // أ
      case 0x0625: // إ
      case 0x0622: // آ
        b.writeCharCode(0x0627); // ا
        break;
      case 0x0649: // ى
        b.writeCharCode(0x064A); // ي
        break;
      case 0x0629: // ة
        b.writeCharCode(0x0647); // ه
        break;
      default:
        b.writeCharCode(r);
    }
  }
  return b.toString();
}

bool _isArabicLetter(int r) => r >= 0x0621 && r <= 0x064A;

List<String> _tokens(String text) {
  final out = <String>[];
  final cur = StringBuffer();
  for (final r in _normalize(text).runes) {
    if (_isArabicLetter(r)) {
      cur.writeCharCode(r);
    } else if (cur.isNotEmpty) {
      out.add(cur.toString());
      cur.clear();
    }
  }
  if (cur.isNotEmpty) out.add(cur.toString());
  return out;
}

// Marker words, already normalized (alef forms folded, ى to ي, ة to ه).
// Only words that are rarely used outside that dialect count. Common
// Egyptian words (دا, كدا, قوي, عاوز, ياض) and words shared with MSA, Gulf
// or Levantine Arabic (ايش, اني, جبل) are left out on purpose. Weight 2 is a
// strong marker, weight 1 is a supporting one.
const Map<String, int> _alexMarkers = <String, int>{
  'دلوقت': 2,
  'ياض': 1,
};

const Map<String, int> _saidiMarkers = <String, int>{
  'دلوك': 2,
  'دلوكيت': 2,
  'اكده': 2,
  'اهنه': 2,
  'اهني': 2,
  'بجي': 1,
  'جلم': 2,
  'جال': 1,
  'تجدر': 2,
  'نجدر': 2,
  'اجدر': 2,
  'هجول': 2,
  'جدام': 2,
  'جاعد': 2,
};

const Map<String, int> _cairoMarkers = <String, int>{
  'كده': 1,
  'ده': 1,
  'دلوقتي': 2,
  'عايز': 1,
  'عايزه': 1,
  'عايزين': 1,
  'مفيش': 1,
  'ايه': 1,
};

int _score(List<String> tokens, Map<String, int> markers) {
  var s = 0;
  for (final t in tokens) {
    s += markers[t] ?? 0;
  }
  return s;
}

/// Reads the dialect from typed text, on this device only. Returns null when
/// the text is too short, not Arabic, or does not decide the question, so
/// the caller keeps what it had. Fails closed: a rarer dialect needs at
/// at least three points of evidence and must beat the other two.
ArabicDialect? detectArabicDialect(String text) {
  final tokens = _tokens(text);
  if (tokens.length < 2) return null;
  final alex = _score(tokens, _alexMarkers);
  final saidi = _score(tokens, _saidiMarkers);
  final cairo = _score(tokens, _cairoMarkers);
  // A rarer dialect needs a strong marker, at least 3 points in all, and
  // must beat the other two.
  bool strong(List<String> t, Map<String, int> m) =>
      t.any((w) => (m[w] ?? 0) >= 2);
  if (saidi >= 3 && strong(tokens, _saidiMarkers) && saidi > alex && saidi > cairo) {
    return ArabicDialect.saidi;
  }
  if (alex >= 3 && strong(tokens, _alexMarkers) && alex > saidi && alex > cairo) {
    return ArabicDialect.alexandrian;
  }
  if (cairo >= 2 && cairo >= alex && cairo >= saidi) {
    return ArabicDialect.cairene;
  }
  return null;
}

/// Session state for the dialect. Kept in memory only: nothing is stored or
/// sent anywhere. Defaults to Cairene.
class DialectState {
  DialectState._();

  static ArabicDialectPref _pref = ArabicDialectPref.auto;
  static ArabicDialect _detected = ArabicDialect.cairene;

  static final List<void Function()> _listeners = <void Function()>[];

  /// Called after the effective wording may have changed.
  static void addListener(void Function() f) => _listeners.add(f);
  static void removeListener(void Function() f) => _listeners.remove(f);

  static void _notify() {
    for (final f in List<void Function()>.of(_listeners)) {
      f();
    }
  }

  static ArabicDialectPref get pref => _pref;
  static ArabicDialect get detected => _detected;

  static ArabicDialect get effective {
    switch (_pref) {
      case ArabicDialectPref.cairene:
        return ArabicDialect.cairene;
      case ArabicDialectPref.alexandrian:
        return ArabicDialect.alexandrian;
      case ArabicDialectPref.saidi:
        return ArabicDialect.saidi;
      case ArabicDialectPref.auto:
        return _detected;
    }
  }

  static void setPref(ArabicDialectPref pref) {
    if (_pref == pref) return;
    _pref = pref;
    _notify();
  }

  /// Learns from text the user typed. Does nothing unless the preference is
  /// Auto and the text clearly points one way.
  static void observe(String typed) {
    if (_pref != ArabicDialectPref.auto) return;
    final d = detectArabicDialect(typed);
    if (d == null || d == _detected) return;
    _detected = d;
    _notify();
  }

  /// Back to the defaults (tests, sign-out).
  static void reset() {
    _pref = ArabicDialectPref.auto;
    _detected = ArabicDialect.cairene;
    _notify();
  }
}
