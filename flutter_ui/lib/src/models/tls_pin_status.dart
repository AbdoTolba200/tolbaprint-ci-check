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

/// The Print-Job gate's refusal: a self-signed printer with no trusted pin.
/// The engine refuses BEFORE it opens a connection, so nothing was sent and no
/// job exists. The wire name is the engine's.
const String kTlsPinRequiredForPrint = 'TLS_PIN_REQUIRED_FOR_PRINT';

/// Codes that mean "the printer's certificate is not trusted yet, so the
/// document was not sent". Kept separate from the secure-print refusal codes on
/// purpose: a plain print must not inherit the secure-print wording.
const Set<String> kPrintTrustRequiredCodes = {kTlsPinRequiredForPrint};

/// What a screen must show after a submit answer, for this one refusal.
///
/// [showFingerprint] is the common case: the engine probes as part of the
/// refusal, so a fingerprint is normally on record by the time the answer
/// arrives. [couldNotRead] is the fallthrough - the status call failed, or
/// nothing was recorded even after a refusal - and it is a reachability
/// problem, not an untrusted certificate. There is no third empty state.
enum PrintTrustStep { notRequired, showFingerprint, couldNotRead }

PrintTrustStep printTrustStepFor(
  String? errorCode, {
  required bool statusRead,
  required TlsPinStatusVm? status,
}) {
  if (errorCode == null || !kPrintTrustRequiredCodes.contains(errorCode)) {
    return PrintTrustStep.notRequired;
  }
  if (!statusRead || status == null) return PrintTrustStep.couldNotRead;
  return status.hasPresented
      ? PrintTrustStep.showFingerprint
      : PrintTrustStep.couldNotRead;
}
