/// The words a job's file type is shown with, in the language on screen.
///
/// The host writes `fileType` as its own English literal and stores it on the row - "Text" (PrinterRepository.kt
/// :4622, :4646, :4661, :4695), "Prepared files" (:5103, :5121, :5163), "Files" (:5363, :5376, :5407). That value
/// is the KEY and it stays the key: the history filter compares against it, the type chips are built from the
/// values the rows actually carry, and every stored row already holds it. This table turns the key into a word
/// for the places that show it, and nothing else.
///
/// A value this table does not know is shown exactly as the host sent it, never guessed at: a wrong type name is
/// worse than an English one, and the raw value is still what the filter and the search compare.
const Map<String, Map<String, String>> fileTypeWords = {
  'text': {'ar': 'نص', 'en': 'Text'},
  'prepared files': {'ar': 'ملفات مجهّزة', 'en': 'Prepared files'},
  'files': {'ar': 'ملفات', 'en': 'Files'},
};

/// The word for [raw] in [lang] ('en' anything else reads as 'ar', like the rest of the app), or [raw] itself
/// when this build has no word for it.
String fileTypeWord(String lang, String raw) {
  final l = lang.toLowerCase().startsWith('en') ? 'en' : 'ar';
  final trimmed = raw.trim();
  final words = fileTypeWords[trimmed.toLowerCase()];
  return words == null ? trimmed : (words[l] ?? words['ar']!);
}

/// Whether a job of type [raw] matches what the person typed into the search box.
///
/// Both the stored value and the word for it are tried, because a person searching "نص" for a Text job is
/// searching for the word the screen shows, not for the English literal on the row. An empty query matches,
/// which is what the screen already does before it asks.
bool fileTypeMatchesQuery(String lang, String raw, String query) {
  final q = query.trim().toLowerCase();
  if (q.isEmpty) return true;
  return raw.toLowerCase().contains(q) || fileTypeWord(lang, raw).toLowerCase().contains(q);
}
