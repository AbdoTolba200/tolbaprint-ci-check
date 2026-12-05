/// Print-from-link strings, ar/en (const-map pattern as s1_strings.dart).
const Map<String, Map<String, String>> _lp = {
  'title': {'ar': 'الطباعة من رابط', 'en': 'Print from a link'},
  'sub': {
    'ar': 'الصق رابط ملف PDF أو JPEG أو PNG بحجم حتى 25 ميجابايت. يُنزَّل الملف فقط، ولا تُعرض صفحات الويب.',
    'en': 'Paste a link to a PDF, JPEG or PNG file up to 25 MB. Only the file is downloaded; web pages are not rendered.',
  },
  'label': {'ar': 'رابط الملف', 'en': 'File link'},
  'paste': {'ar': 'لصق من الحافظة', 'en': 'Paste from clipboard'},
  'download': {'ar': 'تنزيل ومتابعة', 'en': 'Download and continue'},
  'downloading': {'ar': 'جارٍ التنزيل…', 'en': 'Downloading…'},
  // The link the user gave was https; a redirect took the download to http.
  // The title says what was unencrypted: the download, not their link.
  'insecureTitleRedirect': {
    'ar': 'أُعيد توجيه التنزيل إلى اتصال غير مشفّر (http)',
    'en': 'The download was redirected to an unencrypted connection (http)',
  },
  'insecureBody': {
    'ar': 'أُعيد توجيه التنزيل إلى اتصال غير مشفّر، وقد يكون أحد غيّره أثناء النقل. لا تُرسله إلى الطباعة إلا إن كنت تثق بالمصدر.',
    'en': 'The download was redirected over an unencrypted connection, so it could have been changed on the way. Send it to print only if you trust the source.',
  },
  'insecureTitleBefore': {'ar': 'الرابط غير مشفّر (http)', 'en': 'This link is not encrypted (http)'},
  'insecureBodyBefore': {
    'ar': 'سيُنزّل الملف عبر اتصال غير مشفّر، ويمكن أن يتغيّر في الطريق. لن يُنزّل شيء قبل موافقتك.',
    'en': 'The file would be downloaded over an unencrypted connection and could be altered on the way. Nothing is downloaded until you agree.',
  },
  'insecureHost': {'ar': 'الموقع', 'en': 'Site'},
  'insecureDownloadAnyway': {'ar': 'تنزيل على أي حال', 'en': 'Download anyway'},
  'insecureUse': {'ar': 'استخدام الملف', 'en': 'Use this file'},
  'insecureDiscard': {'ar': 'إلغاء', 'en': 'Cancel'},
  // After the fetch the file already exists, so cancel has to say what happens
  // to it, and then actually delete it.
  'insecureDiscardFile': {'ar': 'حذف الملف', 'en': 'Discard file'},
  'insecureDiscardFailed': {
    'ar': 'تعذّر حذف الملف من التخزين المؤقت. لن يُرسل إلى الطباعة، لكنه قد يبقى على الجهاز.',
    'en': 'The file could not be removed from temporary storage. It was not sent to print, but it may still be on the device.',
  },
  'insecureDiscarded': {
    'ar': 'حُذف الملف الذي نُزّل، ولم يُرسل إلى الطباعة.',
    'en': 'The downloaded file was discarded and was not sent to print.',
  },
  'useFailed': {
    'ar': 'نُزّل الملف لكن تعذّر فتحه في مسار الطباعة.',
    'en': 'The file downloaded but could not be opened in the print flow.',
  },
  'rInvalid': {'ar': 'الرابط غير صالح.', 'en': 'That link is not valid.'},
  'rScheme': {
    'ar': 'يُقبل فقط رابط يبدأ بـ http أو https.',
    'en': 'Only links that start with http or https are accepted.',
  },
  'rCreds': {
    'ar': 'لا تُقبل الروابط التي تحتوي اسم مستخدم وكلمة مرور.',
    'en': 'Links that contain a username and password are not accepted.',
  },
  'rHost': {
    'ar': 'هذا العنوان غير مسموح به (عنوان الجهاز نفسه أو عنوان داخلي خاص).',
    'en': 'That address is not allowed (this device itself or a reserved internal address).',
  },
  'rHttp': {'ar': 'ردّ الخادم بخطأ HTTP', 'en': 'The server answered with an HTTP error'},
  // 52.23: a page that asks for a login or a subscription is not a broken link and not a generic server error. It is a
  // page this app will not take, and the sentence says which, so the user is not left retrying something that cannot work.
  'rProtected': {
    'ar': 'الصفحة محمية: تطلب تسجيل دخول أو اشتراكًا، ولا يمكن تنزيلها للطباعة. لم يُطبع شيء.',
    'en': 'This page is protected - it asks for a sign-in or a subscription - so it cannot be downloaded for '
        'printing. Nothing was printed.',
  },
  'rTooLarge': {'ar': 'الملف أكبر من 25 ميجابايت.', 'en': 'The file is larger than 25 MB.'},
  'rType': {
    'ar': 'نوع الملف غير مدعوم. المسموح: PDF أو JPEG أو PNG.',
    'en': 'That file type is not supported. Allowed: PDF, JPEG or PNG.',
  },
  'rDowngrade': {
    'ar': 'أعاد الرابط التوجيه إلى http غير مشفّر، فتوقف التنزيل.',
    'en': 'The link redirected to unencrypted http, so the download was stopped.',
  },
  'rRedirects': {'ar': 'الرابط أعاد التوجيه مرات كثيرة.', 'en': 'The link redirected too many times.'},
  'rEmpty': {'ar': 'الملف المُنزَّل فارغ.', 'en': 'The downloaded file is empty.'},
  'rStore': {'ar': 'تعذّر حفظ الملف على الجهاز.', 'en': 'Could not save the file on this device.'},
  'rNetwork': {
    'ar': 'تعذّر الوصول إلى الرابط. تحقق من الاتصال وحاول مرة أخرى.',
    'en': 'Could not reach the link. Check your connection and try again.',
  },
  'rGeneric': {
    'ar': 'تعذّر تنزيل الملف لسبب غير متوقع.',
    'en': 'The file could not be downloaded for an unexpected reason.',
  },
};

String linkPrintText(String lang, String key) => _lp[key]?[lang] ?? _lp[key]?['ar'] ?? key;

Iterable<String> get linkPrintStringKeys => _lp.keys;

/// Maps the fetch result's `reason` to a string key. Raw codes (including
/// exception names) are never shown; HTTP_<n> gets [httpStatus] for the number.
String linkReasonKey(String? reason) {
  final r = (reason ?? '').trim();
  // 52.23: 401/403/407 are a protected page, not a server fault. PAGE_PROTECTED is the same answer when the host can
  // tell from the body rather than the status.
  if (r == 'HTTP_401' || r == 'HTTP_403' || r == 'HTTP_407' || r == 'PAGE_PROTECTED') return 'rProtected';
  if (r.startsWith('HTTP_')) return 'rHttp';
  return switch (r) {
    'URL_INVALID' => 'rInvalid',
    'URL_SCHEME_NOT_ALLOWED' => 'rScheme',
    'URL_HAS_CREDENTIALS' => 'rCreds',
    'URL_HOST_NOT_ALLOWED' => 'rHost',
    'FILE_TOO_LARGE' => 'rTooLarge',
    'UNSUPPORTED_FILE_TYPE' => 'rType',
    'REDIRECT_DOWNGRADES_TO_HTTP' => 'rDowngrade',
    'TOO_MANY_REDIRECTS' => 'rRedirects',
    'EMPTY_DOCUMENT' => 'rEmpty',
    'STORE_FAILED' => 'rStore',
    'UNKNOWNHOSTEXCEPTION' || 'SOCKETTIMEOUTEXCEPTION' || 'CONNECTEXCEPTION' || 'NO_RESPONSE' => 'rNetwork',
    _ => 'rGeneric',
  };
}

String? linkHttpStatus(String? reason) {
  final r = reason ?? '';
  if (!r.startsWith('HTTP_')) return null;
  final n = r.substring(5);
  return RegExp(r'^\d{3}$').hasMatch(n) ? n : null;
}

/// Quick local check so obvious mistakes never reach the network. Returns a
/// reason in the same vocabulary as the engine, or null when it looks fine.
/// The engine still does the real checks.
String? linkLocalProblem(String raw) {
  final text = raw.trim();
  if (text.isEmpty || text.length > 2048 || text.contains(RegExp(r'\s'))) return 'URL_INVALID';
  final uri = Uri.tryParse(text);
  if (uri == null) return 'URL_INVALID';
  final scheme = uri.scheme.toLowerCase();
  if (scheme.isEmpty) return 'URL_INVALID';
  if (scheme != 'http' && scheme != 'https') return 'URL_SCHEME_NOT_ALLOWED';
  if (uri.userInfo.isNotEmpty) return 'URL_HAS_CREDENTIALS';
  if (uri.host.isEmpty) return 'URL_INVALID';
  return null;
}
