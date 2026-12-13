/// Secure print (PIN) strings, ar/en. Same const-map pattern as s1_strings.dart.
const Map<String, Map<String, String>> _sp = {
  'title': {'ar': 'طباعة سرّية (رقم PIN)', 'en': 'Secure print (PIN)'},
  'sub': {
    'ar': 'اختياري. إن كتبت رقماً يطلب التطبيق من الطابعة حجز الطباعة حتى تُدخله عليها. اتركه فارغاً للطباعة العادية. لا يحفظ التطبيق الرقم.',
    'en': 'Optional. If you enter a PIN, the app asks the printer to hold the job until you enter it there. Leave empty to print normally. The app does not save the PIN.',
  },
  'label': {'ar': 'رقم PIN', 'en': 'PIN'},
  'show': {'ar': 'إظهار الرقم', 'en': 'Show PIN'},
  'hide': {'ar': 'إخفاء الرقم', 'en': 'Hide PIN'},
  'needsIpp': {
    'ar': 'الطباعة السرّية تعمل عبر بروتوكول IPP فقط. اختر IPP من الإعدادات المتقدمة لاستخدامها.',
    'en': 'Secure print works over IPP only. Choose IPP in the advanced settings to use it.',
  },
  'caveat': {
    'ar': 'قد تتجاهل بعض الطابعات الرقم. الرقم يُرسل للطابعة كما هو. الطباعة السرّية مرفوضة على ipp:// العادي ولا يُرسل شيء.',
    'en': 'Some printers ignore the PIN. It is sent to the printer as typed. Secure print is refused over plain ipp:// and nothing is sent.',
  },
  'errRequiresIpp': {
    'ar': 'الطباعة السرّية تتطلب بروتوكول IPP. لم تُرسَل أي طباعة.',
    'en': 'Secure print requires IPP. Nothing was sent.',
  },
  'errInvalid': {
    'ar': 'رقم PIN غير صالح. لم تُرسَل أي طباعة.',
    'en': 'That PIN is not valid. Nothing was sent.',
  },
  'errRequiresIpps': {
    'ar': 'الطباعة السرّية لازم تتم على اتصال مؤمّن (IPPS)، ومش بتشتغل على ipp:// العادي. غيّر عنوان الطابعة لـ IPPS لو بتدعمه. لم تُرسَل أي طباعة.',
    'en': 'Secure print needs a secure (IPPS) connection and does not run over plain ipp://. Switch the printer to IPPS if it supports it. Nothing was sent.',
  },
  'errCredentialsLost': {
    'ar': 'انتهت صلاحية الرقم السرّي وإنتَ مستني الطباعة. اكتب الرقم تاني وجرّب مرة كمان. لم تُرسَل أي طباعة.',
    'en': 'The PIN expired while the job was waiting. Enter it again and retry. Nothing was sent.',
  },
  'errJobPassword': {
    'ar': 'الرقم السرّي مش مقبول للطابعة دي. جرّب رقم تاني. لم تُرسَل أي طباعة.',
    'en': 'The printer does not accept that PIN. Try a different one. Nothing was sent.',
  },
  'errHoldUntil': {
    'ar': 'وقت تأجيل الطباعة مش صالح. اختار وقت تاني وجرّب تاني. لم تُرسَل أي طباعة.',
    'en': 'That hold time is not valid. Pick another time and try again. Nothing was sent.',
  },
  'errTrustCertFirst': {
    'ar': 'لازم تثق في شهادة الطابعة الأول قبل الطباعة السرّية. افتح صفحة الطابعة، قارن البصمة ووافق عليها، وبعدين جرّب تاني. لم تُرسَل أي طباعة.',
    'en': "Trust the printer's certificate first before using secure print. Open the printer page, compare the fingerprint and trust it, then try again. Nothing was sent.",
  },
  'errGeneric': {
    'ar': 'تعذّر تجهيز الطباعة السرّية. لم تُرسَل أي طباعة.',
    'en': 'Could not prepare secure print. Nothing was sent.',
  },
  // 51.87: a held job the host says is missing something. Says nothing was sent and why, and names no
  // refusal: the printer refused nothing, the job is simply not ready to be held yet.
  'errNeedsDecision': {
    'ar': 'لم تُرسل كمهمة آمنة: ما زالت تحتاج شيئًا قبل أن تحجزها الطابعة.',
    'en': 'Nothing was sent as a secure job: it still needs something before the printer can hold it.',
  },
  // 51.87: the host sent a hold value this build cannot name. The app says it cannot verify the hold; it
  // never words that as the printer refusing, and it does not send the job as an ordinary print either.
  'errHoldUnreadable': {
    'ar': 'لم يستطع التطبيق قراءة ما قالته الطابعة عن حجز هذه المهمة، فلم يُرسل شيء كمهمة آمنة.',
    'en': 'The app could not read what the printer said about holding this job, so nothing was sent as a '
        'secure job.',
  },
  'errNoHold': {
    'ar': 'الطابعة لا تحتجز المهمة حتى تُفرج عنها، فلن تنتظر إدخال الرقم. يمكنك الطباعة بدون رقم PIN. لم تُرسَل أي طباعة سرّية.',
    'en': 'This printer does not hold a job until you release it, so the job would not wait for the PIN. You can still print without a PIN. Nothing was sent as a secure job.',
  },
};

String securePrintText(String lang, String key) => _sp[key]?[lang] ?? _sp[key]?['ar'] ?? key;

Iterable<String> get securePrintStringKeys => _sp.keys;

/// Codes the engine uses for "the printer's TLS certificate is not trusted yet".
/// The wire name is owned by the engine; any of these means the same thing.
const Set<String> kTrustCertFirstCodes = {'TLS_PIN_REQUIRED_FOR_SECURE_PRINT'};

/// Codes the engine refuses a secure print with. Each one is a refusal before
/// anything is sent, so the screen may say "nothing was sent" and offer a plain
/// retry. Used for both setSecurePrint and submitPrintPlan answers.
const Set<String> kSecurePrintRefusalCodes = {
  'SECURE_PRINT_REQUIRES_IPP',
  'SECURE_PRINT_REQUIRES_IPPS',
  'SECURE_PRINT_CREDENTIALS_LOST',
  'INVALID_PIN_OR_HOLD',
  'INVALID_JOB_PASSWORD',
  'INVALID_JOB_HOLD_UNTIL',
  ...kTrustCertFirstCodes,
};

/// Maps the engine's error code to user text. Unknown codes get the generic
/// message; the code itself is never shown raw.
String securePrintErrorText(String lang, String code) {
  switch (code) {
    case 'SECURE_PRINT_REQUIRES_IPP':
      return securePrintText(lang, 'errRequiresIpp');
    case 'TLS_PIN_REQUIRED_FOR_SECURE_PRINT':
      return securePrintText(lang, 'errTrustCertFirst');
    case 'SECURE_PRINT_REQUIRES_IPPS':
      return securePrintText(lang, 'errRequiresIpps');
    case 'SECURE_PRINT_CREDENTIALS_LOST':
      return securePrintText(lang, 'errCredentialsLost');
    case 'INVALID_JOB_PASSWORD':
      return securePrintText(lang, 'errJobPassword');
    case 'INVALID_JOB_HOLD_UNTIL':
      return securePrintText(lang, 'errHoldUntil');
    case 'INVALID_PIN_OR_HOLD':
      return securePrintText(lang, 'errInvalid');
    default:
      return securePrintText(lang, 'errGeneric');
  }
}
