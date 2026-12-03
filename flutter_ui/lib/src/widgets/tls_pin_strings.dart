/// TLS certificate trust strings, ar/en (const-map pattern as s1_strings.dart).
const Map<String, Map<String, String>> _tls = {
  'title': {'ar': 'شهادة الأمان (TLS) للطابعة', 'en': 'Printer security certificate (TLS)'},
  'refresh': {'ar': 'تحديث الحالة', 'en': 'Refresh status'},
  'noCert': {
    'ar': 'لم تُشاهد أي شهادة بعد. تظهر البصمة فقط بعد أن يحاول التطبيق الاتصال بالطابعة عبر HTTPS (IPPS).',
    'en': 'No certificate seen yet. A fingerprint appears only after the app has tried an HTTPS (IPPS) connection to this printer.',
  },
  'notPinned': {
    'ar': 'الطابعة قدّمت شهادة لم تُعتمد بعد. لن يثق بها التطبيق إلا إذا اعتمدتها أنت.',
    'en': 'The printer presented a certificate you have not trusted. The app trusts it only if you do.',
  },
  'pinnedNotSeen': {
    'ar': 'توجد بصمة معتمدة لهذه الطابعة، لكنها لم تقدّم شهادة منذ ذلك الحين، فلم يُتحقَّق من أي شيء بعد. ستظهر الحالة الحقيقية بعد أول اتصال عبر HTTPS (IPPS).',
    'en': 'A fingerprint is trusted for this printer, but it has not presented a certificate since, so nothing has been checked yet. The real state appears after the next HTTPS (IPPS) connection.',
  },
  'match': {
    'ar': 'موثوقة: شهادة الطابعة الحالية تطابق البصمة التي اعتمدتها.',
    'en': 'Trusted: the printer\'s current certificate matches the fingerprint you trusted.',
  },
  'changedTitle': {'ar': 'تغيّرت شهادة الطابعة!', 'en': 'The printer\'s certificate has changed!'},
  'changedBody': {
    'ar': 'قد يعني هذا أن الطابعة أُعيد ضبطها أو استُبدلت، وقد يعني أن أحداً يعترض الاتصال. لا تعتمد الشهادة الجديدة إلا إذا استطعت التأكد منها.',
    'en': 'This can mean the printer was reset or replaced, or that someone is intercepting the connection. Do not trust the new certificate unless you can verify it.',
  },
  'savedFp': {'ar': 'البصمة المعتمدة', 'en': 'Trusted fingerprint'},
  'presentedFp': {'ar': 'البصمة الحالية', 'en': 'Fingerprint now presented'},
  'endpoint': {'ar': 'العنوان', 'en': 'Address'},
  'review': {'ar': 'مراجعة الشهادة واعتمادها', 'en': 'Review and trust certificate'},
  'reviewNew': {'ar': 'مراجعة الشهادة الجديدة', 'en': 'Review the new certificate'},
  'remove': {'ar': 'إزالة الاعتماد', 'en': 'Remove trust'},
  'dlgTitle': {'ar': 'هل تعتمد هذه الشهادة؟', 'en': 'Trust this certificate?'},
  'dlgBody': {
    'ar': 'قارن البصمة أدناه ببصمة الطابعة من صفحة إعداداتها أو من تقريرها المطبوع. اعتمدها فقط إذا تطابقتا.',
    'en': 'Compare the fingerprint below with the one on the printer\'s settings page or printed report. Trust it only if they match.',
  },
  'dlgChangedExtra': {
    'ar': 'تحذير: هذه شهادة مختلفة عن التي اعتمدتها من قبل.',
    'en': 'Warning: this is a different certificate from the one you trusted before.',
  },
  'dlgTrust': {'ar': 'اعتماد هذه الشهادة', 'en': 'Trust this certificate'},
  'dlgCancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'rmTitle': {'ar': 'إزالة اعتماد الشهادة؟', 'en': 'Remove certificate trust?'},
  'rmBody': {
    'ar': 'سيتوقف التطبيق عن الوثوق بالبصمة المحفوظة لهذه الطابعة.',
    'en': 'The app will stop trusting the saved fingerprint for this printer.',
  },
  'trusted': {'ar': 'تم اعتماد الشهادة', 'en': 'Certificate trusted'},
  'removed': {'ar': 'أُزيل الاعتماد', 'en': 'Trust removed'},
  'errNotPresentedNow': {
    'ar': 'الطابعة لا تقدّم شهادة الآن. جرّب الاتصال أو الطباعة عبر HTTPS أولاً ثم أعد المراجعة.',
    'en': 'The printer is not presenting a certificate right now. Try connecting or printing over HTTPS first, then review again.',
  },
  'errInvalidFingerprint': {
    'ar': 'البصمة المعروضة ليست بصمة SHA-256 صالحة. لم يتغيّر شيء.',
    'en': 'That is not a valid SHA-256 fingerprint. Nothing changed.',
  },
  'errCertChanged': {
    'ar': 'الطابعة تقدّم الآن شهادة مختلفة عن التي عُرضت عليك. راجع الشهادة الجديدة قبل اعتمادها.',
    'en': 'The printer is presenting a different certificate now than the one you were shown. Review the new one before trusting it.',
  },
  'errFingerprintRequired': {
    'ar': 'لم تُحدَّد بصمة لاعتمادها. افتح المراجعة من جديد.',
    'en': 'No fingerprint was selected to trust. Open the review again.',
  },
  'errStoreUnavailable': {
    'ar': 'تعذّر حفظ الاعتماد على هذا الجهاز. لم يتغيّر شيء.',
    'en': 'The trust could not be saved on this device. Nothing changed.',
  },
  'errCouldNotCheck': {
    'ar': 'تعذّر التحقق من شهادة الطابعة الآن، ولم يتغيّر شيء. أعد المحاولة عندما تكون الطابعة متاحة.',
    'en': 'Could not check the printer\'s certificate right now, and nothing changed. Try again when the printer is reachable.',
  },
  'dlgCertChangedNow': {
    'ar': 'تحذير: الشهادة تغيّرت أثناء المراجعة. هذه هي الشهادة التي تقدّمها الطابعة الآن.',
    'en': 'Warning: the certificate changed while you were reviewing. This is the one the printer presents now.',
  },
  'errGeneric': {'ar': 'تعذّر إتمام العملية. لم يتغيّر شيء.', 'en': 'Could not complete that. Nothing changed.'},
  // The Print-Job gate. The engine refuses before it opens a connection, so
  // nothing was sent: this is the step that unblocks printing, not a failure,
  // and it says what the fingerprint is for.
  'printNeedsTrust': {
    'ar': 'لم تعتمد شهادة هذه الطابعة بعد، فلم يُرسَل المستند. اعتماد الشهادة هو الخطوة المطلوبة للطباعة: قارن البصمة أدناه ببصمة الطابعة من صفحة إعداداتها أو من تقريرها المطبوع، ثم اعتمدها. تُطبع من المحاولة التالية.',
    'en': "This printer's certificate has not been trusted yet, so the document was not sent. Trusting the certificate is the step that unblocks printing: compare the fingerprint below with the one on the printer's settings page or printed report, then trust it. Printing works from the next attempt.",
  },
  'printNoFingerprint': {
    'ar': 'لم تعتمد شهادة هذه الطابعة بعد، فلم يُرسَل المستند، ولم يتمكن التطبيق من قراءة شهادتها الآن. هذه مشكلة في الوصول إلى الطابعة وليست اعتمادًا ناقصًا. أعد المحاولة عندما تكون الطابعة متاحة، ثم اعتمد الشهادة.',
    'en': "This printer's certificate has not been trusted yet, so the document was not sent, and the app could not read the certificate just now. That is a reachability problem, not a missing approval. Try again when the printer is reachable, then trust the certificate.",
  },
};

String tlsPinText(String lang, String key) => _tls[key]?[lang] ?? _tls[key]?['ar'] ?? key;

Iterable<String> get tlsPinStringKeys => _tls.keys;

/// Maps an engine error code to user text; raw codes are never shown.
String tlsPinErrorText(String lang, String code) => switch (code) {
      'NOT_PRESENTED_NOW' => tlsPinText(lang, 'errNotPresentedNow'),
      'INVALID_FINGERPRINT' => tlsPinText(lang, 'errInvalidFingerprint'),
      'CERT_CHANGED_SINCE_SHOWN' => tlsPinText(lang, 'errCertChanged'),
      'FINGERPRINT_REQUIRED' => tlsPinText(lang, 'errFingerprintRequired'),
      'STORE_UNAVAILABLE' => tlsPinText(lang, 'errStoreUnavailable'),
      _ => tlsPinText(lang, 'errGeneric'),
    };
