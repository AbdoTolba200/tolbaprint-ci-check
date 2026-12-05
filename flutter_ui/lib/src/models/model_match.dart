import 'dart:typed_data';

/// Row 52.11 - model from photo. Data types and the matcher seam.
///
/// There is NO device photo corpus in this project. [NotYetModelMatcher] is
/// the only matcher shipped; it identifies nothing and returns no candidates.
/// It never invents a model name or a confidence.

class ModelCandidate {
  const ModelCandidate({required this.modelName, required this.confidence})
      : assert(confidence >= 0 && confidence <= 1);

  final String modelName;

  /// 0.0 to 1.0, as reported by a real matcher.
  final double confidence;
}

enum ModelMatchStatus {
  /// A real matcher ran. [ModelMatchResult.candidates] may still be empty,
  /// which means "ran, found nothing", not "not implemented".
  matched,

  /// No matcher is backed by data yet. Nothing was identified.
  notYet,
}

class ModelMatchResult {
  const ModelMatchResult({required this.status, this.candidates = const []});

  final ModelMatchStatus status;
  final List<ModelCandidate> candidates;

  /// Highest confidence first, at most three.
  List<ModelCandidate> get topThree {
    final sorted = [...candidates]
      ..sort((a, b) => b.confidence.compareTo(a.confidence));
    return sorted.take(3).toList(growable: false);
  }
}

abstract class ModelMatcher {
  const ModelMatcher();
  Future<ModelMatchResult> match(Uint8List photo);
}

/// Stub. Returns status notYet with zero candidates, always.
class NotYetModelMatcher extends ModelMatcher {
  const NotYetModelMatcher();

  @override
  Future<ModelMatchResult> match(Uint8List photo) async =>
      const ModelMatchResult(status: ModelMatchStatus.notYet);
}
