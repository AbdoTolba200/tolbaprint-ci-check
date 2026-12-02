/// Shared-link intake strings, ar/en (const-map pattern).
const Map<String, Map<String, String>> _sl = {
  'title': {'ar': 'طباعة هذا الرابط؟', 'en': 'Print this link?'},
  'hostLabel': {'ar': 'الموقع', 'en': 'Site'},
  'urlLabel': {'ar': 'الرابط الكامل', 'en': 'Full link'},
  'insecure': {
    'ar': 'هذا الرابط غير مشفّر (http). سيُجلب الملف عبر اتصال غير آمن.',
    'en': 'This link is not encrypted (http). The file will be downloaded over an unencrypted connection.',
  },
  'lan': {
    'ar': 'هذا عنوان على شبكتك المحلية.',
    'en': 'This is an address on your local network.',
  },
  'onlyFirst': {
    'ar': 'عند مشاركة عدة ملفات يُستخدم الملف الأول فقط.',
    'en': 'When several files are shared, only the first one is used.',
  },
  'replacesDraft': {
    'ar': 'سيستبدل هذا الملف المستند الذي تجهزه الآن.',
    'en': 'This will replace the document you are preparing now.',
  },
  'cancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'print': {'ar': 'تنزيل وطباعة', 'en': 'Download and print'},
  'fetchFailed': {
    'ar': 'تعذّر تنزيل الملف. لم يُطبع شيء.',
    'en': 'The file could not be downloaded. Nothing was printed.',
  },
  'useFailed': {
    'ar': 'تعذّر تجهيز الملف للطباعة. لم يُطبع شيء.',
    'en': 'The file could not be prepared for printing. Nothing was printed.',
  },
  'submitBusy': {
    'ar': 'نُزّل الملف، لكن كانت هناك طباعة قيد الإرسال، فلم يُستخدم. أعد مشاركة الرابط أو لصقه بعد انتهاء الطباعة.',
    'en': 'The file downloaded, but a print was already being sent, so the link was not used. Share or paste it again when the print finishes.',
  },
  'close': {'ar': 'إغلاق', 'en': 'Close'},
};

String sharedLinkText(String lang, String key) => _sl[key]?[lang] ?? _sl[key]?['ar'] ?? key;

Iterable<String> get sharedLinkStringKeys => _sl.keys;

/// The host to show. Falls back to the whole link when it does not parse, so the
/// user always sees what will be fetched.
String sharedLinkHost(String url) {
  try {
    final host = Uri.parse(url.trim()).host;
    if (host.isNotEmpty) return host;
  } catch (_) {
    // Not a parseable URI: show it as typed.
  }
  return url.trim();
}

/// True only for https. Anything else (http, or no scheme) is treated as
/// unencrypted, because that is what the fetch would be.
bool sharedLinkIsEncrypted(String url) {
  try {
    return Uri.parse(url.trim()).scheme.toLowerCase() == 'https';
  } catch (_) {
    return false;
  }
}

/// A private / link-local / localhost target. Shown as a note, never as a reason
/// to refuse: printing from the user's own network is normal.
bool sharedLinkIsLocalHost(String url) {
  final host = sharedLinkHost(url).toLowerCase();
  if (host.isEmpty) return false;
  if (host == 'localhost' || host.endsWith('.local') || host.endsWith('.localhost')) return true;
  final parts = host.split('.');
  if (parts.length == 4 && parts.every((p) => int.tryParse(p) != null)) {
    final a = int.parse(parts[0]);
    final b = int.parse(parts[1]);
    if (a == 10 || a == 127) return true;
    if (a == 192 && b == 168) return true;
    if (a == 172 && b >= 16 && b <= 31) return true;
    if (a == 169 && b == 254) return true;
  }
  return false;
}
