/// Printer login card strings, ar/en, for the plain-ipp warning.
const Map<String, Map<String, String>> _cr = {
  'plainIppWarn': {
    'ar': 'بيانات الدخول مش بتتبعت على HTTP أو ipp:// العادي لأن الاتصال غير مشفّر. وعلى TLS بشهادة ذاتية التوقيع، مش بتتبعت قبل تثبيت بصمة الشهادة. استخدم IPPS وثبّت البصمة بعد التحقق منها.',
    'en': 'Credentials are withheld on plain HTTP or ipp:// because the connection is unencrypted. On self-signed TLS, they are withheld until the certificate is pinned. Use IPPS and verify the fingerprint before trusting it.',
  },
};

String credentialsText(String lang, String key) => _cr[key]?[lang] ?? _cr[key]?['ar'] ?? key;

Iterable<String> get credentialsStringKeys => _cr.keys;

/// Legacy helper name: true means show the plain-IPP withholding warning,
/// never that credentials are actually sent in cleartext. Native code refuses it.
bool credentialsSentInCleartext(String protocol) {
  final p = protocol.trim().toLowerCase().replaceAll('://', '');
  return p == 'ipp';
}
