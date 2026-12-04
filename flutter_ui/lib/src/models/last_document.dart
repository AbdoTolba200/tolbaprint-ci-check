/// Reuse the last document in one tap (spec 50.2). Pure Dart.
///
/// The host keeps the last document. `useLastDocument` replies the preview map
/// with ok:true, or ok:false with LAST_DOCUMENT_NONE, LAST_DOCUMENT_MISSING or
/// LAST_DOCUMENT_NOT_SERVABLE. The app never rebuilds the file on its own.
library;

enum LastDocumentFailure { none, missing, notServable, unknown }

LastDocumentFailure lastDocumentFailure(Object? code) => switch (code) {
      'LAST_DOCUMENT_NONE' => LastDocumentFailure.none,
      'LAST_DOCUMENT_MISSING' => LastDocumentFailure.missing,
      'LAST_DOCUMENT_NOT_SERVABLE' => LastDocumentFailure.notServable,
      _ => LastDocumentFailure.unknown,
    };

const Map<String, Map<String, String>> _ld = {
  'button': {'ar': 'استخدم آخر مستند', 'en': 'Use the last document'},
  'none': {
    'ar': 'لا يوجد مستند سابق بعد. اختر مستندًا.',
    'en': 'There is no earlier document yet. Pick one.',
  },
  'missing': {
    'ar': 'آخر مستند لم يعد موجودًا على الجهاز. اختر مستندًا.',
    'en': 'The last document is no longer on the device. Pick one.',
  },
  'notServable': {
    'ar': 'تعذّر فتح آخر مستند. اختر مستندًا.',
    'en': 'The last document could not be opened. Pick one.',
  },
  'unknown': {
    'ar': 'تعذّر استخدام آخر مستند. اختر مستندًا.',
    'en': 'The last document could not be used. Pick one.',
  },
};

String lastDocumentText(String locale, String key) =>
    (_ld[key]?[locale]) ?? (_ld[key]?['ar']) ?? key;

String lastDocumentFailureText(String locale, LastDocumentFailure f) =>
    lastDocumentText(locale, switch (f) {
      LastDocumentFailure.none => 'none',
      LastDocumentFailure.missing => 'missing',
      LastDocumentFailure.notServable => 'notServable',
      LastDocumentFailure.unknown => 'unknown',
    });
