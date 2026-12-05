/// Refusal text for finishing the app cannot ask a printer for (staple, punch,
/// bind), ar/en. The engine carries the key; the words live here. One family with
/// the refusal.* lines in brain_strings.dart: each names what could not be done
/// and says it was not applied, and claims nothing beyond that one item.
///
/// The limitation belongs to the app, never to the printer: the print job has no
/// field for finishing, so no printer can be asked for it. A printer with a
/// finisher may staple perfectly well, and saying otherwise would be a false
/// claim about the user's hardware. Plain Cairene wording, no dialect overrides.
/// Flagged for native review.
const Map<String, Map<String, String>> _uf = {
  'refuse.staple': {
    'ar': 'التطبيق مش بيقدر يطلب التدبيس من الطابعة، فالتدبيس ماتطبّقش.',
    'en': 'The app cannot ask a printer to staple, so stapling was not applied.',
  },
  'refuse.punch': {
    'ar': 'التطبيق مش بيقدر يطلب التخريم من الطابعة، فالتخريم ماتطبّقش.',
    'en': 'The app cannot ask a printer to punch holes, so hole punching was not applied.',
  },
  'refuse.bind': {
    'ar': 'التطبيق مش بيقدر يطلب التجليد من الطابعة، فالتجليد ماتطبّقش.',
    'en': 'The app cannot ask a printer to bind, so binding was not applied.',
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
