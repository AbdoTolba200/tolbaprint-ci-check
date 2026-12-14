import 'package:flutter/widgets.dart';

/// Spoken names for icon-only buttons (spec 50.76). Arabic first.
const Map<String, List<String>> _l = {
  'clear': ['مسح', 'Clear'],
  'retry': ['إعادة المحاولة', 'Retry'],
  'cancel': ['إلغاء', 'Cancel'],
  'fewer': ['تقليل', 'Decrease'],
  'more': ['زيادة', 'Increase'],
  // The copies stepper names what it changes, not just the direction: two buttons
  // a few pixels apart that only say "Decrease" and "Increase" are not tellable
  // apart by ear (row 53, setup step).
  'fewerCopies': ['تقليل النسخ', 'Fewer copies'],
  'moreCopies': ['زيادة النسخ', 'More copies'],
  'apply': ['تطبيق', 'Apply'],
  'previous': ['السابق', 'Previous'],
  'next': ['التالي', 'Next'],
  'refresh': ['تحديث', 'Refresh'],
  'rotate': ['تدوير', 'Rotate'],
  'action': ['إجراء', 'Action'],
};

String a11yLabel(BuildContext context, String key) {
  final v = _l[key] ?? _l['action']!;
  return Localizations.localeOf(context).languageCode == 'ar' ? v[0] : v[1];
}

/// Same table without a context, for tests.
String a11yLabelFor(String languageCode, String key) {
  final v = _l[key] ?? _l['action']!;
  return languageCode == 'ar' ? v[0] : v[1];
}

List<String> get a11yLabelKeys => _l.keys.toList();
