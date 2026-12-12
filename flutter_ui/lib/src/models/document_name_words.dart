/// The name a job's document is shown by, in the language on screen.
///
/// The host stores a document's name on the job when it is sent, and for a text send it stores the English literal
/// "Text Document" (PrinterRepository.kt:7542). That value is history: a job already in the list must not start
/// saying something else because this build learned a new word, so nothing here rewrites what was stored. The word is
/// chosen when the row is drawn, from this table, keyed by the stored literal.
///
/// A stored name this build has no word for is shown exactly as stored. That is the honest fallback in both
/// directions: a job written by a newer build, a file the person named themselves, and a printer's own name all pass
/// through unchanged, and nothing is ever blanked.
const Map<String, Map<String, String>> documentNameWords = {
  // The one name the host writes rather than the person: a text send.
  'text document': {'ar': 'مستند نصي', 'en': 'Text Document'},
};

/// [stored] is what the job carries; [lang] is the language on screen.
String documentNameWord(String lang, String stored) {
  final key = stored.trim().toLowerCase();
  final words = documentNameWords[key];
  if (words == null) return stored;
  return words[lang] ?? words['en'] ?? stored;
}
