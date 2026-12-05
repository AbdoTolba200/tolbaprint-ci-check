import 'dart:typed_data';

import 'model_match.dart';
import 'screen_read.dart';

/// Rows 52.11/52.12 - the model from the printer's label, by text.
///
/// The phone reads the label with the on-device text reader. This file matches
/// that text against the model catalog the app already carries (the host's
/// bundled catalog, read through `getCatalogModels`). It never builds a model
/// name from the text: a model is a candidate only when one of the catalog's
/// own names for it appears on the label, as whole words, in order.
///
/// What it will not do:
///  * guess from a partial or fuzzy overlap (a misread character is "not in the
///    catalog", with the text it read shown);
///  * treat a serial number as a model (the value after S/N, Serial No. and the
///    like is cut out before matching, and shown as ignored);
///  * accept a model whose brand contradicts a brand written on the label.
///
/// A catalog name matches when it appears whole on the label, or when its model
/// part (the name without the brand) does and the brand is written elsewhere on
/// the label; a model part that is only a bare number needs that brand.

/// One model as the catalog names it. [name] is the catalog's canonical name,
/// the one a user-confirmed bind stores.
class CatalogModel {
  const CatalogModel({required this.vendor, required this.name, this.aliases = const []});
  final String vendor;
  final String name;
  final List<String> aliases;
}

class LabelCatalog {
  const LabelCatalog(this.models);
  final List<CatalogModel> models;
}

/// The catalog list, or why there is none. A missing list is never turned into
/// "not in the catalog": the screen says the catalog could not be loaded.
class CatalogLoad {
  const CatalogLoad.ok(LabelCatalog this.catalog) : code = '';
  const CatalogLoad.failed(this.code) : catalog = null;

  final LabelCatalog? catalog;
  final String code;

  /// Host answer: {ok, models:[{vendor, model, aliases:[...]}]} or
  /// {ok:false, errorCode}. Malformed rows are skipped; a list with no usable
  /// row is a failure (catalog_empty), not an empty catalog.
  factory CatalogLoad.fromHost(Map<String, dynamic>? raw) {
    if (raw == null) return const CatalogLoad.failed('catalog_unavailable');
    if (raw['ok'] != true) {
      final code = raw['errorCode']?.toString() ?? '';
      return CatalogLoad.failed(code.isEmpty ? 'catalog_unavailable' : code);
    }
    final rows = raw['models'];
    final models = <CatalogModel>[];
    if (rows is List) {
      for (final r in rows) {
        if (r is! Map) continue;
        final vendor = '${r['vendor'] ?? ''}'.trim();
        final name = '${r['model'] ?? ''}'.trim();
        if (vendor.isEmpty || name.isEmpty) continue;
        final aliases = <String>[
          for (final a in (r['aliases'] as List?) ?? const [])
            if ('$a'.trim().isNotEmpty) '$a'.trim(),
        ];
        models.add(CatalogModel(vendor: vendor, name: name, aliases: aliases));
      }
    }
    if (models.isEmpty) return const CatalogLoad.failed('catalog_empty');
    return CatalogLoad.ok(LabelCatalog(models));
  }
}

class LabelModelMatcher extends ModelMatcher {
  const LabelModelMatcher({required this.readLabel, required this.loadCatalog});

  /// Reads the photo's text. The shared on-device reader in production.
  final Future<ScreenReadResult> Function(Uint8List photo) readLabel;
  final Future<CatalogLoad> Function() loadCatalog;

  @override
  Future<ModelMatchResult> match(Uint8List photo) async {
    final read = await readLabel(photo);
    switch (read.kind) {
      case ScreenReadKind.failed:
        return ModelMatchResult(status: ModelMatchStatus.readFailed, code: read.code);
      case ScreenReadKind.noText:
        return const ModelMatchResult(status: ModelMatchStatus.noTextRead);
      case ScreenReadKind.notClear:
        return const ModelMatchResult(status: ModelMatchStatus.readNotClear);
      case ScreenReadKind.read:
        break;
    }
    final load = await loadCatalog();
    final catalog = load.catalog;
    if (catalog == null) {
      return ModelMatchResult(
          status: ModelMatchStatus.catalogUnavailable, code: load.code, readText: read.text);
    }
    return matchLabelText(read.text, catalog);
  }
}

// "S/N: X", "SN X", "Serial No. X", "Ser. No: X", "Serial number X". Group 1 is the value.
final RegExp _serialWithValue = RegExp(
  r'(?:\bs\s*/\s*n\b|\bsn\b|\bser(?:ial)?\.?(?:\s*(?:no|nr|num|number|#))?\b)\.?\s*[:#.\-]?\s*(?!(?:no|nr|num|number)\b)([A-Za-z0-9][A-Za-z0-9\-]{3,})',
  caseSensitive: false,
);
// The same marker with nothing after it: the value is on the next line.
final RegExp _serialBare = RegExp(
  r'(?:\bs\s*/\s*n\b|\bsn\b|\bser(?:ial)?\.?(?:\s*(?:no|nr|num|number|#))?)\.?\s*[:#.\-]?\s*$',
  caseSensitive: false,
);

List<String> _tokens(String s) =>
    RegExp(r'[a-z0-9]+').allMatches(s.toLowerCase()).map((m) => m[0]!).toList(growable: false);

bool _containsRun(List<String> hay, List<String> needle) {
  if (needle.isEmpty || needle.length > hay.length) return false;
  for (var i = 0; i + needle.length <= hay.length; i++) {
    var ok = true;
    for (var j = 0; j < needle.length; j++) {
      if (hay[i + j] != needle[j]) {
        ok = false;
        break;
      }
    }
    if (ok) return true;
  }
  return false;
}

bool _mixed(String t) => RegExp(r'[a-z]').hasMatch(t) && RegExp(r'[0-9]').hasMatch(t);
bool _digits(String t) => RegExp(r'^[0-9]+$').hasMatch(t);

/// The model-number tokens of an alias with its brand words removed ([core]).
/// A letters-and-digits token (m404dn, l2710dw) counts. A digits-only token (9020)
/// counts only when the alias has a second word or began with the brand ("hp 9020").
/// A brand or product line alone ("hp", "laserjet") never counts.
List<String> _numberTokens(List<String> core, {required bool hadVendor}) {
  final mixed = core.where(_mixed).toList();
  if (mixed.isNotEmpty) return mixed;
  if (core.length >= 2 || hadVendor) return core.where((t) => _digits(t) && t.length >= 3).toList();
  return const [];
}

/// Pure matching of label text against [catalog]. Exposed for tests.
ModelMatchResult matchLabelText(String text, LabelCatalog catalog) {
  final ignored = <String>[];
  final kept = <String>[];
  var skipNext = false;
  for (final raw in text.split(RegExp(r'\r?\n'))) {
    if (skipNext) {
      skipNext = false;
      final v = raw.trim();
      if (v.isNotEmpty) {
        ignored.add(v);
        continue;
      }
    }
    final withValue = _serialWithValue.firstMatch(raw);
    if (withValue != null) {
      ignored.add(withValue.group(1)!);
      kept.add(raw.substring(0, withValue.start));
      continue;
    }
    final bare = _serialBare.firstMatch(raw);
    if (bare != null) {
      skipNext = true;
      kept.add(raw.substring(0, bare.start));
      continue;
    }
    kept.add(raw);
  }
  final label = _tokens(kept.join('\n'));

  final vendorSeen = <String, bool>{
    for (final v in catalog.models.map((m) => m.vendor).toSet()) v: _containsRun(label, _tokens(v)),
  };

  final candidates = <ModelCandidate>[];
  final conflicts = <String>[];
  for (final m in catalog.models) {
    final vt = _tokens(m.vendor);
    final ownVendor = vendorSeen[m.vendor] == true;
    List<String>? bestCore;
    var bestNumbers = const <String>[];
    for (final a in [m.name, ...m.aliases]) {
      final at = _tokens(a);
      final hadVendor = vt.isNotEmpty && at.length > vt.length && at.take(vt.length).join(' ') == vt.join(' ');
      final core = hadVendor ? at.sublist(vt.length) : at;
      final numbers = _numberTokens(core, hadVendor: hadVendor);
      if (numbers.isEmpty) continue;
      final coreMixed = core.any(_mixed);
      final hit = _containsRun(label, at) || (_containsRun(label, core) && (ownVendor || coreMixed));
      if (!hit) continue;
      if (bestCore == null || core.length > bestCore.length) {
        bestCore = core;
        bestNumbers = numbers;
      }
    }
    if (bestCore == null) continue;

    final otherVendors = [
      for (final e in vendorSeen.entries)
        if (e.key != m.vendor && e.value) e.key,
    ];
    if (!ownVendor && otherVendors.isNotEmpty) {
      conflicts.add('${m.name} (${otherVendors.join(', ')})');
      continue;
    }

    final numbers = bestNumbers.map((t) => t.toUpperCase()).toList();
    final evidence = <MatchEvidence>[MatchEvidence(MatchEvidenceKind.modelNumber, numbers.join(' '))];
    final modelText = bestCore.map((t) => t.toUpperCase()).join(' ');
    if (modelText != numbers.join(' ')) evidence.add(MatchEvidence(MatchEvidenceKind.modelName, modelText));
    // Ranking aid, built only from the evidence above: 0.50 for a catalog name
    // with a model number on the label, +0.30 when the brand is written on the
    // label too, +0.15 when the whole canonical name is. Never 1.0.
    var score = 0.5;
    if (ownVendor) {
      score += 0.3;
      evidence.add(MatchEvidence(MatchEvidenceKind.vendorName, m.vendor));
    }
    if (_containsRun(label, _tokens(m.name))) score += 0.15;
    candidates.add(ModelCandidate(modelName: m.name, confidence: score, evidence: evidence));
  }
  candidates.sort((a, b) {
    final c = b.confidence.compareTo(a.confidence);
    return c != 0 ? c : a.modelName.compareTo(b.modelName);
  });
  return ModelMatchResult(
    status: candidates.isEmpty ? ModelMatchStatus.notInCatalog : ModelMatchStatus.matched,
    candidates: candidates,
    readText: text.trim(),
    ignoredSerials: ignored,
    conflicts: conflicts,
  );
}
