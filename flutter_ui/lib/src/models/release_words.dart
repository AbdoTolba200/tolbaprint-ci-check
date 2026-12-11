/// The release description's reason keys, worded in the language on screen.
///
/// The host decides what the job will do (ReleaseModel.kt) and says why with a key; the sentence a person reads
/// is built here. That split is deliberate: the host has no idea which language the screen is speaking, and a
/// sentence built there is written in one language and shown on a screen that speaks another. The release line
/// used to arrive as English prose and render verbatim, so an Arabic screen showed it in English.
///
/// This mirrors document_identity_words.dart, and follows the same convention for the Arabic: Egyptian-friendly
/// Modern Standard Arabic, MARKED FOR NATIVE REVIEW. It is not final copy.
///
/// The host also sends what a sentence needs - [missing] names the fields still required, [holdUntil] the keyword
/// to send - so nothing here is guessed.
const bool kReleaseWordingNeedsNativeReview = true;

const Map<String, Map<String, String>> kReleaseWording = {
  // The printer does not say it supports held release at all, so the job is not sent as a secure job.
  'RELEASE_NO_HELD_RELEASE_SUPPORT': {
    'ar': 'هذه الطابعة لا تذكر أنها تدعم حجز المهام حتى الإفراج عنها. لم تُحجز المهمة وكانت ستُطبع الآن، فلم تُرسل كمهمة آمنة.',
    'en': 'This printer does not say it supports held release. The job was not held and would print now, so '
        'it is not sent as a secure job.',
  },
  // Fields still required. {fields} is filled from the host's own list, in this table's field names.
  'RELEASE_NEEDS_FIELDS': {
    'ar': 'المطلوب: {fields}',
    'en': 'Needs: {fields}',
  },
  // 51.72: the third answer. The printer never said whether it takes a job password, and the app must not turn
  // that into a refusal on the printer's behalf.
  'RELEASE_PIN_UNSTATED': {
    'ar': 'لم تُبلّغ الطابعة عمّا إذا كانت تقبل رمزًا للمهمة، فلا يستطيع التطبيق الجزم بأن المهمة ستنتظر الإفراج. لم يُرسل شيء إلى الطابعة.',
    'en': 'This printer did not say whether it takes a job password, so the app cannot say this job will wait '
        'for release. Nothing was sent as a secure job.',
  },
  // The printer said it does not hold a job until release: a true refusal, and the old sentence for it.
  'RELEASE_PRINTER_SAYS_NO_HOLD': {
    'ar': 'هذه الطابعة لا تحجز المهمة حتى تُفرج عنها، فلن تنتظر المهمة الرمز. يمكنك طباعتها بلا رمز. لم يُرسل شيء كمهمة آمنة.',
    'en': 'This printer does not hold a job until you release it, so the job would not wait for the PIN. You '
        'can still print it without a PIN. Nothing was sent as a secure job.',
  },
  'RELEASE_WILL_HOLD': {
    'ar': 'ستنتظر المهمة عند الطابعة حتى تُفرج عنها بالرمز.',
    'en': 'Will wait at the printer until released with the PIN.',
  },
  'RELEASE_NOT_HELD': {
    'ar': 'غير محجوزة عند الطابعة: تُطبع عند قبول الإرسال.',
    'en': 'Not held at the printer: it prints when the send is accepted.',
  },
};

/// The host's field names, in the language on screen. An unknown name is shown as it came, so a field the host
/// learned later is named by its own token rather than dropped out of the sentence.
const Map<String, Map<String, String>> kReleaseFieldNames = {
  'PIN': {'ar': 'رمز المهمة', 'en': 'PIN'},
  'ACCOUNT_ID': {'ar': 'معرّف الحساب', 'en': 'Account ID'},
  'ACCOUNTING_USER_ID': {'ar': 'مستخدم المحاسبة', 'en': 'Accounting user'},
};

/// What is said for a key this build has no words for, when the host sent no sentence either. It claims nothing
/// about the job and never prints the key.
String releaseFallback(String lang) =>
    lang == 'en' ? 'The app could not show what the printer said about this job.' : 'لم يُعرض جواب الطابعة عن هذه المهمة.';

/// The sentence for [reasonKey] in [lang], or null when this build has no words for that key.
String? releaseWording(String lang, String reasonKey, {List<String> fields = const <String>[]}) {
  final l = lang == 'en' ? 'en' : 'ar';
  final key = reasonKey.trim();
  final template = kReleaseWording[key]?[l];
  if (template == null || template.isEmpty) return null;
  final names = fields
      .map((field) => kReleaseFieldNames[field.trim()]?[l] ?? field.trim())
      .where((name) => name.isNotEmpty)
      .join(l == 'ar' ? '، ' : ', ');
  return template.replaceAll('{fields}', names);
}

/// The line to render. A key this build knows is worded here, whatever [hostMessage] says - a host sentence
/// under an Arabic line is how a screen that says it speaks two languages ends up speaking one. A key this build
/// does not know falls back to the host's own sentence, and then to [releaseFallback] rather than to a token.
String releaseText(
  String lang,
  String reasonKey, {
  List<String> fields = const <String>[],
  String hostMessage = '',
}) {
  final l = lang == 'en' ? 'en' : 'ar';
  final worded = releaseWording(l, reasonKey, fields: fields);
  if (worded != null) return worded;
  final host = hostMessage.trim();
  return host.isNotEmpty ? host : releaseFallback(l);
}
