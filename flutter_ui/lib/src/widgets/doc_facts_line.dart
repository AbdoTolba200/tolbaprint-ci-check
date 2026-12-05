import 'package:flutter/material.dart';

import '../models/app_models.dart';

/// Row 8.14: what the reader read off the document, on the print setup screen.
///
/// The host has sent these facts in the preview payload for a while; nothing in Flutter read them,
/// so the reader's work never reached the screen where the user decides. This line is that path.
///
/// The rules it keeps:
///  * No facts, no line. A null [facts] means the host has not answered about this source, and an
///    unanswered question is not a fact about the document.
///  * A field the reader could not fill says so. It never turns into 0, false, or "no colour".
///  * An unreadable document gets one honest sentence and no sizes or colours at all, so the page
///    count above it stays what it is: the printer's number, not the file's.
class DocFactsLine extends StatelessWidget {
  const DocFactsLine({super.key, required this.facts, required this.locale});

  final DocumentFactsVm? facts;
  final String locale;

  static const Map<String, Map<String, String>> _strings = {
    'unread': {
      'ar': 'لم تُقرأ تفاصيل الملف، فما بالأعلى من الطابعة لا من الملف.',
      'en': 'The file details could not be read, so the values above come from the printer, not the file.',
    },
    'sizeUnknown': {'ar': 'المقاس غير معروف', 'en': 'size not read'},
    'sizeUnnamed': {'ar': 'صفحة بمقاس غير معروف', 'en': 'a page with an unrecognised size'},
    'colour': {'ar': 'ملوّن', 'en': 'colour'},
    'mono': {'ar': 'أبيض وأسود', 'en': 'black and white'},
    'colourUnknown': {'ar': 'اللون غير معروف', 'en': 'colour not read'},
    'twoSided': {'ar': 'وجهان', 'en': 'two-sided'},
    'onePage': {'ar': 'صفحة واحدة', 'en': 'single page'},
    'duplexUnknown': {'ar': 'الوجهان غير معروف', 'en': 'two-sided not read'},
    'noBlanks': {'ar': 'لا صفحات فارغة', 'en': 'no blank pages'},
  };

  String _t(String key) => _strings[key]![locale == 'ar' ? 'ar' : 'en']!;

  String _colour(bool? value) {
    if (value == null) return _t('colourUnknown');
    return value ? _t('colour') : _t('mono');
  }

  String _sides(bool? value) {
    if (value == null) return _t('duplexUnknown');
    return value ? _t('twoSided') : _t('onePage');
  }

  /// A blank-page count is only ever shown when the reader looked at every page; null says nothing
  /// here, because "I did not finish looking" is not "no blank pages".
  String _blanks(int count) {
    if (count == 0) return _t('noBlanks');
    if (locale == 'ar') return '$count صفحة فارغة';
    return count == 1 ? '1 blank page' : '$count blank pages';
  }

  @override
  Widget build(BuildContext context) {
    final f = facts;
    if (f == null) return const SizedBox.shrink();
    final style = Theme.of(context).textTheme.bodySmall;
    if (!f.readable) {
      return Text(_t('unread'), key: const ValueKey('doc-facts-line'), style: style);
    }
    final parts = <String>[
      if (f.pageSizes == null)
        _t('sizeUnknown')
      else ...[
        ...f.pageSizes!,
        if (f.pageSizesIncludeUnknown == true) _t('sizeUnnamed'),
      ],
      _colour(f.colourNeed),
      _sides(f.duplexRelevant),
      if (f.blankPages != null) _blanks(f.blankPages!),
    ];
    return Text(
      parts.join(' · '),
      key: const ValueKey('doc-facts-line'),
      style: style,
      maxLines: 3,
      overflow: TextOverflow.ellipsis,
    );
  }
}
