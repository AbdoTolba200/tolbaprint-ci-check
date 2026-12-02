/// Printer login card strings, ar/en, for the plain-ipp warning.
const Map<String, Map<String, String>> _cr = {
  'plainIppWarn': {
    'ar': 'الطابعة دي على ipp:// عادي، يعني كلمة المرور هتتبعت للطابعة من غير تشفير ومن الممكن حد على نفس الشبكة يشوفها. استخدم IPPS لو الطابعة بتدعمه.',
    'en': 'This printer uses plain ipp://, so the password is sent to it unencrypted and anyone on the same network could read it. Use IPPS if the printer supports it.',
  },
};

String credentialsText(String lang, String key) => _cr[key]?[lang] ?? _cr[key]?['ar'] ?? key;

Iterable<String> get credentialsStringKeys => _cr.keys;

/// True for a printer whose login travels in cleartext: the protocol is IPP
/// and not IPPS. AUTO, RAW, LPD and unknown values stay quiet because nothing
/// says the login goes over ipp://.
bool credentialsSentInCleartext(String protocol) {
  final p = protocol.trim().toLowerCase().replaceAll('://', '');
  return p == 'ipp';
}
