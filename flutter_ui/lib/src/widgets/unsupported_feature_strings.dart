/// Refusal text for finishing the printer cannot do (staple, punch, bind),
/// ar/en. The engine carries the key; the words live here. One family with the
/// refusal.* lines in brain_strings.dart: each names what could not be done and
/// says it was not applied, and claims nothing beyond that one item. Plain
/// Cairene wording, no dialect overrides. Flagged for native review.
const Map<String, Map<String, String>> _uf = {
  'refuse.staple': {
    'ar': 'الطابعة دي مش بتقدر تدبّس، فالتدبيس ماتطبّقش.',
    'en': 'This printer cannot staple, so stapling was not applied.',
  },
  'refuse.punch': {
    'ar': 'الطابعة دي مش بتقدر تخرّم الورق، فالتخريم ماتطبّقش.',
    'en': 'This printer cannot punch holes, so hole punching was not applied.',
  },
  'refuse.bind': {
    'ar': 'الطابعة دي مش بتقدر تجلّد، فالتجليد ماتطبّقش.',
    'en': 'This printer cannot bind, so binding was not applied.',
  },
};

/// Feature keys the engine names today.
const Set<String> kRefusedFeatureKeys = {'staple', 'punch', 'bind'};

/// One line for a finishing item listed in `refusals`.
String finishingRefusalText(String lang, String feature) {
  final e = _uf['refuse.$feature'] ?? _uf['refuse.staple']!;
  return e[lang] ?? e['ar']!;
}

Iterable<String> get unsupportedFeatureStringKeys => _uf.keys;
