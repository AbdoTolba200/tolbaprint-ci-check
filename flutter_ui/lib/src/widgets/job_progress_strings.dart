/// Job progress strings, ar/en. Same const-map pattern as secure_print_strings.dart.
const Map<String, Map<String, String>> _jp = {
  'unknown': {'ar': 'التقدم غير معروف', 'en': 'Progress unknown'},
};

String jobProgressText(String lang, String key) => _jp[key]?[lang] ?? _jp[key]?['ar'] ?? key;

Iterable<String> get jobProgressStringKeys => _jp.keys;
