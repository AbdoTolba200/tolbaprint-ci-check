/// A note from the print decision engine: a warning or a change, with its source.
class DecisionNote {
  const DecisionNote({required this.code, required this.text, required this.source});
  final String code;
  final String text;
  final String source;
}

/// One line of how a candidate's score was made (36.6). Advanced Mode renders it; Simple Mode ignores it.
class DecisionWeight {
  const DecisionWeight({required this.dimension, required this.weight, required this.points});
  final String dimension;
  final num weight;
  final num points;
}

class DecisionCandidate {
  const DecisionCandidate({
    required this.printerId,
    required this.name,
    this.score,
    required this.reasons,
    this.weights = const [],
  });
  final String printerId;
  final String name;
  final num? score;
  final List<String> reasons;

  /// Empty when the host sent none. Empty is "not reported", never "all zero".
  final List<DecisionWeight> weights;
}

/// Result of explainPrintDecision / revalidatePrintDecision. Read-only data:
/// it describes a plan and never sends anything. Text fields are shown as the
/// engine wrote them (the explanation is Arabic).
class PrintDecisionVm {
  const PrintDecisionVm({
    required this.chosenPrinterId,
    required this.chosenPrinterName,
    required this.trayId,
    required this.trayName,
    required this.duplexRaw,
    required this.colorRaw,
    required this.needsUserConfirmation,
    this.autoPickAllowed,
    required this.explanation,
    required this.warnings,
    required this.eligible,
    required this.rejected,
    required this.snapshotFacts,
    this.valid,
    this.mustReaskUser = false,
    this.changes = const [],
  });

  final String chosenPrinterId;
  final String chosenPrinterName;
  final String trayId;
  final String trayName;

  /// Kept as received (bool or text) so it can be sent back unchanged to revalidate.
  final Object? duplexRaw;
  final Object? colorRaw;
  final bool needsUserConfirmation;

  /// Null when the host did not report it, which is not the same as false.
  final bool? autoPickAllowed;
  final List<String> explanation;
  final List<DecisionNote> warnings;
  final List<DecisionCandidate> eligible;
  final List<DecisionCandidate> rejected;
  final List<String> snapshotFacts;

  // revalidatePrintDecision only:
  final bool? valid;
  final bool mustReaskUser;
  final List<DecisionNote> changes;

  bool get hasChoice => chosenPrinterId.isNotEmpty;

  /// Null when the host did not answer or reported failure.
  static PrintDecisionVm? fromMap(Map<dynamic, dynamic>? map) {
    if (map == null || map['ok'] == false) return null;
    List<String> strings(Object? v) =>
        v is List ? [for (final i in v) if ('$i'.trim().isNotEmpty) '$i'.trim()] : const [];
    List<DecisionNote> notes(Object? v) => v is List
        ? [
            for (final i in v)
              if (i is Map)
                DecisionNote(
                  code: '${i['code'] ?? ''}',
                  text: '${i['text'] ?? ''}'.trim(),
                  source: '${i['source'] ?? ''}'.trim(),
                ),
          ]
        : const [];
    // A weight with no name, or a weight or points value that is not a number, is dropped, not zeroed.
    List<DecisionWeight> weightsOf(Object? v) => v is List
        ? [
            for (final i in v)
              if (i is Map &&
                  '${i['dimension'] ?? ''}'.trim().isNotEmpty &&
                  i['weight'] is num &&
                  i['points'] is num)
                DecisionWeight(
                  dimension: '${i['dimension']}'.trim(),
                  weight: i['weight'] as num,
                  points: i['points'] as num,
                ),
          ]
        : const [];
    List<DecisionCandidate> cands(Object? v) => v is List
        ? [
            for (final i in v)
              if (i is Map)
                DecisionCandidate(
                  printerId: '${i['printerId'] ?? ''}',
                  name: '${i['name'] ?? ''}'.trim(),
                  score: i['score'] is num ? i['score'] as num : null,
                  reasons: strings(i['reasons']),
                  weights: weightsOf(i['weights']),
                ),
          ]
        : const [];
    return PrintDecisionVm(
      chosenPrinterId: '${map['chosenPrinterId'] ?? ''}',
      chosenPrinterName: '${map['chosenPrinterName'] ?? ''}'.trim(),
      trayId: '${map['trayId'] ?? ''}',
      trayName: '${map['trayName'] ?? ''}'.trim(),
      duplexRaw: map['duplex'],
      colorRaw: map['color'],
      needsUserConfirmation: map['needsUserConfirmation'] == true,
      autoPickAllowed: map['autoPickAllowed'] is bool ? map['autoPickAllowed'] as bool : null,
      explanation: strings(map['explanation']),
      warnings: notes(map['warnings']),
      eligible: cands(map['eligible']),
      rejected: cands(map['rejected']),
      snapshotFacts: strings(map['snapshotFacts']),
      valid: map['valid'] is bool ? map['valid'] as bool : null,
      mustReaskUser: map['mustReaskUser'] == true,
      changes: notes(map['changes']),
    );
  }
}

/// The request-only facts a revalidate call carries, built from the plan the user
/// was shown. The two fields are gated differently, on purpose:
///
/// - [shownWarnings] is sent whenever the plan has coded warnings. Each entry
///   carries the printer it was shown for and the engine keys every entry by its
///   own printer, so printer A's codes sent while B is revalidated are ignored
///   rather than misapplied.
/// - [previouslyNeedsConfirmation] is a claim about the printer the plan was shown
///   for, so it is set only for that same, non-empty printer being revalidated now.
///   Two blank ids never match. It is true only: a false would be a claim the host
///   never made.
class DecisionMemory {
  const DecisionMemory({this.shownWarnings = const [], this.previouslyNeedsConfirmation});

  final List<Map<String, String>> shownWarnings;
  final bool? previouslyNeedsConfirmation;

  bool get isEmpty => shownWarnings.isEmpty && previouslyNeedsConfirmation == null;
}

DecisionMemory decisionMemoryFor({
  required PrintDecisionVm shown,
  required String revalidatingPrinterId,
}) {
  final samePrinter = shown.chosenPrinterId.isNotEmpty &&
      revalidatingPrinterId.isNotEmpty &&
      shown.chosenPrinterId == revalidatingPrinterId;
  return DecisionMemory(
    shownWarnings: shown.chosenPrinterId.isEmpty
        ? const []
        : [
            for (final w in shown.warnings)
              if (w.code.isNotEmpty) {'printerId': shown.chosenPrinterId, 'code': w.code},
          ],
    previouslyNeedsConfirmation: samePrinter && shown.needsUserConfirmation ? true : null,
  );
}

/// Row 30.6: the engine's rejected candidate for the printer the user selected, or null.
/// Null when there is no plan, no selection, or the selected printer is not ruled out (an eligible printer is
/// never reported, even if some stale list also names it). Only what the engine said counts: no plan means no claim.
DecisionCandidate? ruledOutSelection(PrintDecisionVm? shown, String selectedPrinterId) {
  if (shown == null || selectedPrinterId.isEmpty) return null;
  if (shown.eligible.any((c) => c.printerId == selectedPrinterId)) return null;
  for (final c in shown.rejected) {
    if (c.printerId == selectedPrinterId) return c;
  }
  return null;
}
