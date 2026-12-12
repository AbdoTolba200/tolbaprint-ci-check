import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../models/host_message_words.dart';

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
  const DocFactsLine({super.key, required this.facts, required this.locale, this.formatNote = ''});

  final DocumentFactsVm? facts;
  final String locale;

  /// The preview's own limitation sentence for this file, when the host sent one.
  final String formatNote;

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
    // The reader's own notes: what it could not do with this file, and what the app did to it instead. Worded here, in
    // the language on screen; a note this build cannot word is not drawn at all, because the alternative is an Arabic
    // sentence under an English screen. A deck is the case that matters: it is printed as one image per slide, and
    // without this line the screen would never say so.
    final notes = <String>[
      for (final note in f.notes)
        if (documentNoteText(locale, note) != null) documentNoteText(locale, note)!,
      if (formatNote.isNotEmpty)
        if (documentNoteText(locale, formatNote) != null) documentNoteText(locale, formatNote)!,
    ];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          parts.join(' · '),
          key: const ValueKey('doc-facts-line'),
          style: style,
          maxLines: 3,
          overflow: TextOverflow.ellipsis,
        ),
        for (final note in notes)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text(note, key: const ValueKey('doc-facts-note'), style: style),
          ),
      ],
    );
  }
}
