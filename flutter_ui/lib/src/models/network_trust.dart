/// Row 42.3-42.4: whether scanning and printing on the current network needs the user's yes.
///
/// The decision is the host's. The UI only asks when the host says ASK_USER, explains a block when
/// it says BLOCK_PUBLIC, and never confirms a network on its own.
enum NetworkTrustDecision { allow, askUser, blockPublic, unavailable }

NetworkTrustDecision networkTrustDecisionFrom(Object? code) {
  switch ('$code') {
    case 'ALLOW':
      return NetworkTrustDecision.allow;
    case 'ASK_USER':
      return NetworkTrustDecision.askUser;
    case 'BLOCK_PUBLIC':
      return NetworkTrustDecision.blockPublic;
    default:
      return NetworkTrustDecision.unavailable;
  }
}

class NetworkTrustVm {
  const NetworkTrustVm({
    required this.decision,
    required this.networkId,
    required this.scanBlocked,
    required this.scanNoticeKey,
    required this.scanMaxHosts,
    required this.reason,
  });

  final NetworkTrustDecision decision;
  final String networkId;

  /// True while the host returns no scan results for this network.
  final bool scanBlocked;

  /// 51.57: the KEY for the notice shown before a scan (42.4), not a sentence. The host used to send an
  /// Arabic sentence here and an English screen showed it. Empty when the host sent none; nothing is invented
  /// in its place, and an empty key blocks the scan exactly as a blank notice did.
  final String scanNoticeKey;

  /// The cap the sweep is held to, substituted into the notice's sentence so the number in it cannot promise a
  /// bound the engine does not keep. Zero when the host did not send one.
  final int scanMaxHosts;
  final String reason;

  static const unavailable = NetworkTrustVm(
    decision: NetworkTrustDecision.unavailable,
    networkId: '',
    scanBlocked: false,
    scanNoticeKey: '',
    scanMaxHosts: 0,
    reason: '',
  );

  factory NetworkTrustVm.fromMap(Map<dynamic, dynamic>? m) => m == null
      ? unavailable
      : NetworkTrustVm(
          decision: networkTrustDecisionFrom(m['decision']),
          networkId: '${m['networkId'] ?? ''}',
          scanBlocked: m['scanBlocked'] == true,
          scanNoticeKey: '${m['scanNoticeKey'] ?? ''}',
          scanMaxHosts: (m['scanMaxHosts'] as num?)?.toInt() ?? 0,
          reason: '${m['reason'] ?? ''}',
        );
}

/// Row 42.1/Rust PLAINTEXT_DOCUMENT_BLOCKED: the per-printer "send unencrypted anyway" choice.
class PlaintextAllowanceVm {
  const PlaintextAllowanceVm({required this.ok, required this.allowed, required this.host, required this.port});
  final bool ok;
  final bool allowed;
  final String host;
  final int port;

  static const unavailable = PlaintextAllowanceVm(ok: false, allowed: false, host: '', port: 0);

  factory PlaintextAllowanceVm.fromMap(Map<dynamic, dynamic>? m) => m == null
      ? unavailable
      : PlaintextAllowanceVm(
          ok: m['ok'] == true,
          allowed: m['allowUnencryptedPrinting'] == true,
          host: '${m['host'] ?? ''}',
          port: (m['port'] as num?)?.toInt() ?? 0,
        );
}

const String plaintextBlockedCode = 'PLAINTEXT_DOCUMENT_BLOCKED';
