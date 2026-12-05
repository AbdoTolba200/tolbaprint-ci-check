import 'dart:typed_data';

/// Row 52.11 - model from photo. Data types and the matcher seam.
///
/// There is NO device photo corpus in this project. [NotYetModelMatcher] is
/// the only matcher shipped; it identifies nothing and returns no candidates.
/// It never invents a model name or a confidence.

/// What on the label supports a candidate. Shown with the candidate, so a
/// match always says why.
enum MatchEvidenceKind { modelNumber, modelName, vendorName }

class MatchEvidence {
  const MatchEvidence(this.kind, this.value);
  final MatchEvidenceKind kind;

  /// The text as it appears on the label (or the catalog's name for it).
  final String value;
}

class ModelCandidate {
  const ModelCandidate({required this.modelName, required this.confidence, this.evidence = const []})
      : assert(confidence >= 0 && confidence <= 1);

  final String modelName;

  /// Empty for a matcher that gives no reasons (none is shipped).
  final List<MatchEvidence> evidence;

  /// 0.0 to 1.0, as reported by a real matcher.
  final double confidence;
}

enum ModelMatchStatus {
  /// A real matcher ran. [ModelMatchResult.candidates] may still be empty,
  /// which means "ran, found nothing", not "not implemented".
  matched,

  /// No matcher is backed by data yet. Nothing was identified.
  notYet,

  /// The label was read and no model in the catalog matches it. Nothing was
  /// identified; [ModelMatchResult.readText] is what was read.
  notInCatalog,

  /// The reader ran and found no text. Not the same as "not in the catalog".
  noTextRead,

  /// Text was found but the reader was not sure of it; none was used.
  readNotClear,

  /// The reader did not run. [ModelMatchResult.code] says why.
  readFailed,

  /// The text was read but the catalog list could not be loaded, so nothing
  /// could be matched. [ModelMatchResult.code] says why.
  catalogUnavailable,
}

class ModelMatchResult {
  const ModelMatchResult({
    required this.status,
    this.candidates = const [],
    this.readText = '',
    this.code = '',
    this.ignoredSerials = const [],
    this.conflicts = const [],
  });

  final ModelMatchStatus status;
  final List<ModelCandidate> candidates;

  /// The label text exactly as the reader gave it. Empty when nothing was read.
  final String readText;

  /// Host failure code for readFailed / catalogUnavailable.
  final String code;

  /// Values cut out as serial numbers before matching.
  final List<String> ignoredSerials;

  /// Catalog models whose number is on the label but whose brand contradicts
  /// the brand written there. They are not candidates.
  final List<String> conflicts;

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
