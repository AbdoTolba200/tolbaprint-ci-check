/// Rows 51.15/51.22/51.23/51.24/51.29: how the core classified a device found on the network.
/// Shapes follow B7's FingerprintBridgeShapes. A device with no band is "not classified", never "unknown".

enum DeviceAction { print, verify, ignore }

DeviceAction deviceActionFrom(Object? v) {
  switch ('$v') {
    case 'PRINT':
      return DeviceAction.print;
    case 'VERIFY':
      return DeviceAction.verify;
    default:
      // An action the app does not know is the safe one: it offers no print.
      return DeviceAction.ignore;
  }
}

class DeviceClassificationVm {
  const DeviceClassificationVm({
    required this.printerId,
    required this.name,
    required this.ip,
    required this.band,
    required this.bandLabel,
    required this.confidence,
    required this.action,
    required this.evidenceCount,
    required this.contradictionCount,
    required this.looksLikeNonPrinter,
    required this.hasExplanation,
    required this.corrected,
    required this.ignored,
  });

  final String printerId;
  final String name;
  final String ip;

  /// CONFIRMED_PRINTER, PRINTER_CANDIDATE, UNKNOWN or similar; null when nothing classified it.
  final String? band;
  final String bandLabel;
  final int confidence;
  final DeviceAction action;
  final int evidenceCount;
  final int contradictionCount;
  final bool looksLikeNonPrinter;
  final bool hasExplanation;
  final bool corrected;
  final bool ignored;

  bool get isCandidate => band == 'PRINTER_CANDIDATE';
  bool get isConfirmed => band == 'CONFIRMED_PRINTER';

  /// The user said this is not a printer (51.24). It is never offered as one, in any state.
  bool get isNotPrinter => band == 'NOT_A_PRINTER';

  factory DeviceClassificationVm.fromMap(Map<dynamic, dynamic> m) => DeviceClassificationVm(
        printerId: '${m['printerId'] ?? ''}',
        name: '${m['name'] ?? ''}',
        ip: '${m['ip'] ?? ''}',
        band: m['band'] == null ? null : '${m['band']}',
        bandLabel: '${m['bandLabel'] ?? ''}',
        confidence: (m['confidence'] as num?)?.toInt() ?? 0,
        action: deviceActionFrom(m['action']),
        evidenceCount: (m['evidenceCount'] as num?)?.toInt() ?? 0,
        contradictionCount: (m['contradictionCount'] as num?)?.toInt() ?? 0,
        looksLikeNonPrinter: m['looksLikeNonPrinter'] == true,
        hasExplanation: m['hasExplanation'] == true,
        corrected: m['corrected'] == true,
        ignored: m['ignored'] == true,
      );
}

class EvidenceRowVm {
  const EvidenceRowVm({required this.claim, required this.source, required this.weight, required this.readAtText});
  final String claim;
  final String source;
  final num weight;
  final String readAtText;
}

class ClassificationExplanationVm {
  const ClassificationExplanationVm({required this.headline, required this.bandLabel, required this.evidence, required this.contradictions});
  final String headline;
  final String bandLabel;
  final List<EvidenceRowVm> evidence;
  final List<String> contradictions;

  factory ClassificationExplanationVm.fromMap(Map<dynamic, dynamic> m) => ClassificationExplanationVm(
        headline: '${m['headline'] ?? ''}',
        bandLabel: '${m['bandLabel'] ?? ''}',
        evidence: [
          for (final e in (m['evidence'] as List? ?? const []))
            if (e is Map)
              EvidenceRowVm(
                claim: '${e['claim'] ?? ''}',
                source: '${e['source'] ?? ''}',
                weight: (e['weight'] as num?) ?? 0,
                readAtText: '${e['readAtText'] ?? ''}',
              ),
        ],
        contradictions: [for (final c in (m['contradictions'] as List? ?? const [])) '$c'],
      );
}

