/// TLS pin state of a printer's IPPS endpoint (`getTlsPinStatus`).
/// Pinning happens only on an explicit user confirmation, never automatically.
enum TlsPinState {
  noEndpoint,
  noCertSeen,
  notPinned,

  /// A pin is stored but no handshake has been seen since, so nothing has been
  /// checked. It is its own state and is never shown as a match.
  pinnedNotSeen,
  pinnedMatch,
  pinnedChanged,
}

class TlsPinStatusVm {
  const TlsPinStatusVm({
    required this.state,
    this.host = '',
    this.port = 0,
    this.pinnedFingerprint = '',
    this.presentedFingerprint = '',
  });

  final TlsPinState state;
  final String host;
  final int port;
  final String pinnedFingerprint;
  final String presentedFingerprint;

  bool get hasPresented => presentedFingerprint.isNotEmpty;
  bool get hasPinned => pinnedFingerprint.isNotEmpty;

  /// Null when the host did not answer or reported failure/unavailable. The
  /// UI then shows nothing rather than guessing a state.
  static TlsPinStatusVm? fromMap(Map<String, dynamic>? map) {
    if (map == null || map['ok'] == false) return null;
    if (map['available'] == false) return null;
    final TlsPinState? state = switch ('${map['state'] ?? ''}') {
      'NO_ENDPOINT' => TlsPinState.noEndpoint,
      'NO_CERT_SEEN' => TlsPinState.noCertSeen,
      'NOT_PINNED' => TlsPinState.notPinned,
      'PINNED_NOT_SEEN' => TlsPinState.pinnedNotSeen,
      'PINNED_MATCH' => TlsPinState.pinnedMatch,
      'PINNED_CHANGED' => TlsPinState.pinnedChanged,
      _ => null,
    };
    if (state == null || state == TlsPinState.noEndpoint) return null;
    final port = map['port'];
    return TlsPinStatusVm(
      state: state,
      host: '${map['host'] ?? ''}',
      port: port is num ? port.toInt() : 0,
      pinnedFingerprint: '${map['pinnedFingerprint'] ?? ''}'.trim(),
      presentedFingerprint: '${map['presentedFingerprint'] ?? ''}'.trim(),
    );
  }
}
