import 'package:flutter/material.dart';

import '../models/printer_location.dart';

const Map<String, Map<String, String>> _ls = {
  'where': {'ar': 'مكانها: {v}', 'en': 'Location: {v}'},
  'near': {
    'ar': 'قريبة جدًا منك (تقديري)',
    'en': 'Very close to you (estimate)',
  },
  'walk': {
    'ar': 'حوالي {m} دقيقة مشيًا، نحو {d} م (تقديري)',
    'en': 'About {m} min walk, around {d} m (estimate)',
  },
  'whyTitle': {
    'ar': 'نحتاج موقعك لحساب المسافة',
    'en': 'We need your location to measure the distance',
  },
  'whyBody': {
    'ar': 'نستخدم موقعك الآن فقط لنُظهر لك أقرب طابعة وكم تبعد عنك. لا نحفظه ولا نشاركه.',
    'en': 'We use your location only to show how far each printer is. We do not store or share it.',
  },
  'allow': {'ar': 'متابعة', 'en': 'Continue'},
  'notNow': {'ar': 'ليس الآن', 'en': 'Not now'},
  'setPlace': {'ar': 'حدّد مكان هذه الطابعة', 'en': 'Set where this printer is'},
  'showDistance': {'ar': 'كم تبعد عني؟', 'en': 'How far is it?'},
  'measuring': {'ar': 'نقيس المسافة…', 'en': 'Measuring the distance...'},
  'noFix': {
    'ar': 'لم نتمكن من قراءة موقعك الآن. جرّب مرة أخرى عندما يكون تحديد الموقع مفعّلًا.',
    'en': 'We could not read your location just now. Try again with location turned on.',
  },
  'needPermission': {
    'ar': 'لم يُسمح بالوصول إلى موقعك، لذلك لا يمكننا قياس المسافة.',
    'en': 'Location access is off, so the distance cannot be measured.',
  },
  'saveFailed': {
    'ar': 'لم نتمكن من حفظ مكان الطابعة.',
    'en': 'We could not save the printer\'s place.',
  },
};

String locationText(String locale, String key, [Map<String, String> v = const {}]) {
  final t = _ls[key];
  if (t == null) return key;
  var s = t[locale] ?? t['ar'] ?? key;
  v.forEach((k, value) => s = s.replaceAll('{$k}', value));
  return s;
}

/// One line with the user's own note for a printer (50.29). Renders nothing
/// when there is no note. [emphasis] leads with it for same-model printers
/// (50.26, 50.31).
class PrinterNoteLine extends StatelessWidget {
  const PrinterNoteLine({
    super.key,
    required this.note,
    required this.localeName,
    this.emphasis = false,
  });

  final String? note;
  final String localeName;
  final bool emphasis;

  @override
  Widget build(BuildContext context) {
    final n = PrinterNote.from(note);
    if (n.isEmpty) return const SizedBox.shrink();
    final style = Theme.of(context).textTheme.bodyMedium?.copyWith(
          fontWeight: emphasis ? FontWeight.w800 : FontWeight.w500,
          color: emphasis
              ? Theme.of(context).colorScheme.primary
              : Theme.of(context).colorScheme.onSurfaceVariant,
        );
    return Padding(
      padding: const EdgeInsets.only(top: 6),
      child: Row(
        children: [
          Icon(Icons.place_outlined, size: 16, color: style?.color),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              locationText(localeName, 'where', {'v': n.text}),
              key: const Key('printer-note-line'),
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: style,
            ),
          ),
        ],
      ),
    );
  }
}

/// Distance and walking time, always marked as an estimate (50.28).
class DistanceLine extends StatelessWidget {
  const DistanceLine({super.key, required this.estimate, required this.localeName});

  final WalkEstimate estimate;
  final String localeName;

  @override
  Widget build(BuildContext context) {
    final text = estimate.veryClose
        ? locationText(localeName, 'near')
        : locationText(localeName, 'walk', {
            'm': '${estimate.minutes}',
            'd': '${estimate.roundedMeters}',
          });
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: Row(
        children: [
          const Icon(Icons.directions_walk_rounded, size: 16),
          const SizedBox(width: 6),
          Expanded(child: Text(text, key: const Key('distance-line'))),
        ],
      ),
    );
  }
}

/// Shows the reason at the moment of first use. true = continue to the system
/// prompt, false/null = not now.
Future<bool?> showLocationWhyDialog(BuildContext context, String localeName) {
  return showDialog<bool>(
    context: context,
    builder: (c) => AlertDialog(
      key: const Key('location-why-dialog'),
      title: Text(locationText(localeName, 'whyTitle')),
      content: Text(locationText(localeName, 'whyBody')),
      actions: [
        TextButton(
          key: const Key('location-not-now'),
          onPressed: () => Navigator.of(c).pop(false),
          child: Text(locationText(localeName, 'notNow')),
        ),
        FilledButton(
          key: const Key('location-allow'),
          onPressed: () => Navigator.of(c).pop(true),
          child: Text(locationText(localeName, 'allow')),
        ),
      ],
    ),
  );
}
