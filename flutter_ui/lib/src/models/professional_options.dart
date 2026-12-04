/// Row 19.14: a professional print option the printer itself reported (from its stored supported
/// attributes). Only reported options are shown; nothing is added to the list.
class ProfessionalOptionVm {
  const ProfessionalOptionVm({required this.key, required this.label, required this.values});

  final String key;
  final String label;
  final List<String> values;
}

/// Parses the host answer: a list, or a map with an `options` list. Entries with reported != true,
/// or with no label and no key, are dropped (unknown is never shown as an option).
List<ProfessionalOptionVm> professionalOptionsFrom(Object? raw) {
  if (raw is Map && raw['ok'] == false) return const [];
  final list = raw is Map ? raw['options'] : raw;
  if (list is! List) return const [];
  final out = <ProfessionalOptionVm>[];
  for (final e in list) {
    if (e is! Map || e['reported'] != true) continue;
    final key = '${e['key'] ?? ''}';
    final label = '${e['label'] ?? ''}';
    if (key.isEmpty && label.isEmpty) continue;
    final values = e['values'];
    out.add(ProfessionalOptionVm(
      key: key,
      label: label.isEmpty ? key : label,
      values: values is List ? [for (final v in values) '$v'] : const [],
    ));
  }
  return out;
}
