import 'package:flutter/widgets.dart';

/// Next-step lines for empty states (spec 50.61: an empty state explains the
/// next step instead of showing a blank screen). Arabic first.
const Map<String, List<String>> _hints = {
  'filterNoMatch': [
    'جرّب كلمة بحث أخرى، أو أزل التصفية لعرض كل العناصر.',
    'Try another search word, or clear the filter to see everything.',
  ],
  'noPrinterSelected': [
    'اختر طابعة من قائمة الطابعات المحفوظة، أو أضف طابعة جديدة.',
    'Pick a printer from your saved printers, or add a new one.',
  ],
  'jobsEmpty': [
    'تظهر هنا كل مهمة تطبعها على هذه الطابعة بعد أول طباعة.',
    'Every job you print on this printer shows up here after the first print.',
  ],
};

String emptyHintFor(String languageCode, String key) {
  final v = _hints[key] ?? _hints['filterNoMatch']!;
  return languageCode == 'ar' ? v[0] : v[1];
}

String emptyHint(BuildContext context, String key) =>
    emptyHintFor(Localizations.localeOf(context).languageCode, key);

List<String> get emptyHintKeys => _hints.keys.toList();
