/// What the engine reports about the resolution a scan actually used.
///
/// `scanOnePage` answers with a raw map, and the host decides the real
/// resolution: a scanner that cannot do the requested one may scan at another
/// and say so. Only the fields the UI can speak about are read here, and only
/// when the host actually sent them: a missing field is never turned into a
/// claim, and a field equal to what was asked for is never announced.
///
/// The engine branch's own reader for this map is `ScanOnePageResult.fromMap`
/// in `tolba_bridge.dart` (16a7). It is not on this branch, so this class reads
/// the three resolution keys on its own; when the two meet, the engine type can
/// replace it. The key names are the engine's exactly: `dpiUsed`,
/// `adjustedFrom`, `suggestedDpi`.
class ScanAdjustment {
  const ScanAdjustment({this.dpiUsed, this.adjustedFrom, this.suggestedDpi});

  /// The resolution the engine actually scanned at, when it said.
  final int? dpiUsed;

  /// The resolution the engine says the request started from, when it said.
  final int? adjustedFrom;

  /// A resolution the engine says this scanner supports, when it said.
  final int? suggestedDpi;

  /// True only when the engine named a resolution and it is not the one that was
  /// asked for. Nothing is announced when the host stayed silent.
  ///
  /// The engine sets `adjustedFrom` only when a different resolution was used,
  /// and `dpiUsed` to 0 when nothing was planned, so both a zero and a missing
  /// value mean there is nothing to say.
  bool usedDifferentDpi(int requestedDpi) {
    final used = dpiUsed;
    if (used == null) return false;
    final asked = adjustedFrom ?? requestedDpi;
    return used != asked;
  }

  /// Null when the host said nothing about the resolution: there is then nothing
  /// honest to show.
  static ScanAdjustment? fromMap(Map<String, dynamic>? map, {int? requestedDpi}) {
    if (map == null) return null;
    final used = _dpi(map, 'dpiUsed');
    final from = _dpi(map, 'adjustedFrom');
    final suggested = _dpi(map, 'suggestedDpi');
    if (used == null && from == null && suggested == null) return null;
    return ScanAdjustment(dpiUsed: used, adjustedFrom: from, suggestedDpi: suggested);
  }

  /// The engine's key, read as a positive whole number. Anything else is ignored
  /// rather than coerced: a host that sends a string, a zero or a fraction said
  /// nothing this UI can quote. No other spelling is accepted, so a rename on the
  /// engine side shows up as "nothing said" instead of a guess that reads well.
  static int? _dpi(Map<String, dynamic> map, String key) {
    final value = map[key];
    if (value is num && value > 0 && value == value.roundToDouble()) return value.toInt();
    return null;
  }
}
