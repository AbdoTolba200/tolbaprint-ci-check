/// Spec 42.4 / H9: what the last LAN sweep actually did.
///
/// "No printers found" and "we stopped looking" must never reach the user as
/// the same sentence, so the host reports the sweep's own answer instead of
/// leaving an empty device list to speak for it.
class ScanOutcomeVm {
  const ScanOutcomeVm({
    required this.refused,
    required this.refusalCode,
    required this.truncated,
    required this.hostsInRange,
    required this.notReached,
  });

  /// The engine refused the sweep; nothing was scanned.
  final bool refused;

  /// The engine's refusal code (ENGINE_UNAVAILABLE, NOTICE_NOT_ACKNOWLEDGED, ...).
  final String refusalCode;

  /// The sweep's deadline stopped it before every host in range was checked.
  final bool truncated;

  /// Hosts in the requested range.
  final int hostsInRange;

  /// Hosts the deadline stopped the sweep reaching.
  final int notReached;

  /// True when the sweep ran to the end of the range and nothing needs saying.
  bool get isQuiet => !truncated && !refused;

  /// Reads the `startDiscovery` reply. Null when the host sent no sweep report at all.
  static ScanOutcomeVm? fromMap(Object? raw) {
    if (raw is! Map) return null;
    return ScanOutcomeVm(
      refused: raw['sweepRefused'] == true,
      refusalCode: (raw['sweepRefusalCode'] as String?)?.trim() ?? '',
      truncated: raw['sweepTruncated'] == true,
      hostsInRange: (raw['sweepHostsInRange'] as num?)?.toInt() ?? 0,
      notReached: (raw['sweepNotReached'] as num?)?.toInt() ?? 0,
    );
  }
}
