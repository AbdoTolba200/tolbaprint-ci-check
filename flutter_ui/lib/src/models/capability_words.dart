/// The words the capabilities list uses for what an attribute is.
///
/// The host composes the attribute labels in Arabic (CapabilityConfidence.kt:258-264 - "أحجام الورق", "أوضاع الألوان"
/// and the rest) and the screen drew them as sent, so an English reader got Arabic headings over English values. The
/// attribute's own `key` is stable and is what this table keys on; a key this build has no word for is shown with the
/// host's label exactly as sent, because a wrong heading is worse than one in the other language.
///
/// What an attribute's VALUE says is the printer's claim and is never reworded here: it is evidence.
const Map<String, Map<String, String>> capabilityWords = {
  'supportedPaperSources': {'ar': 'مصادر الورق', 'en': 'Paper sources'},
  'supportedPaperSizes': {'ar': 'أحجام الورق', 'en': 'Paper sizes'},
  'supportedQualities': {'ar': 'جودات الطباعة', 'en': 'Print quality'},
  'supportedColorModes': {'ar': 'أوضاع الألوان', 'en': 'Colour modes'},
  'supportedDuplexModes': {'ar': 'الطباعة على الوجهين', 'en': 'Two-sided printing'},
  'supportedResolutions': {'ar': 'الدقة', 'en': 'Resolution'},
  'supportedMediaTypes': {'ar': 'أنواع الورق', 'en': 'Media types'},
};

/// The heading for an attribute: the word for its key, or the host's own label when this build has no word for it.
String capabilityWord(String lang, String key, String hostLabel) {
  final words = capabilityWords[key.trim()];
  if (words == null) return hostLabel;
  return words[lang == 'ar' ? 'ar' : 'en'] ?? hostLabel;
}
