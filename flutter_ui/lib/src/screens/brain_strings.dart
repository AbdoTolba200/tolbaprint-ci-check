import '../dialect/arabic_dialect.dart';
import '../dialect/brain_dialects.dart';
import '../models/brain_models.dart';
import '../widgets/unsupported_feature_strings.dart';

/// Strings for the suggestion surfaces, consent screen and saved-suggestions
/// screen. Kept out of the ARB files on purpose (separate, easy to review).
///
/// The Arabic text is Egyptian-friendly Modern Standard Arabic and is
/// MARKED FOR NATIVE REVIEW: do not treat it as final copy.
/// Every entry below is part of that review (`kBrainStringsNeedNativeReview`).
const bool kBrainStringsNeedNativeReview = true;

String bs(String languageCode, String key) {
  final entry = _brainStrings[key];
  if (entry == null) return '';
  if (languageCode == 'ar' && !kBrainNoDialect(key)) {
    final v = _dialectOverride(brainDialectOverride, key);
    if (v != null) return v;
  }
  return entry[languageCode == 'ar' ? 'ar' : 'en'] ?? entry['en'] ?? '';
}

/// Consent and delete/reset wording always uses the standard text, never a
/// dialect: people must read exactly what they agree to or erase.
bool kBrainNoDialect(String key) =>
    key.startsWith('consent.') ||
    key.startsWith('dialect.') ||
    key.endsWith('.reset') ||
    key.endsWith('.resetBody') ||
    key.endsWith('.resetPhrases') ||
    key.endsWith('.resetPhrasesBody') ||
    key.endsWith('.delete') ||
    key.endsWith('.cancel');

String? _dialectOverride(
    Map<String, String>? Function(ArabicDialect) pick, String key) {
  final d = DialectState.effective;
  if (d == ArabicDialect.cairene) return null;
  return pick(d)?[key];
}

/// Alexandrian or Saidi text for a key, or null (Cairene shows then).
Map<String, String>? brainDialectOverride(ArabicDialect d) =>
    d == ArabicDialect.alexandrian ? kBrainAlexandrian : kBrainSaidi;

/// Fault and action keys the UI can explain (Team 1 enums). A fault key not
/// in this list falls back to the generic `fault.UNKNOWN` line.
const List<String> kKnownFaultKeys = <String>[
  'PRINTER_OFFLINE',
  'PAPER_EMPTY',
  'PAPER_JAMMED',
  'TONER_LOW',
  'TONER_EMPTY',
  'TRAY_MISMATCH',
  'SLOW_RESPONSE',
  'UNKNOWN',
];

const List<String> kKnownActionKeys = <String>[
  'CHECK_POWER_AND_NETWORK',
  'REFILL_PAPER',
  'CLEAR_JAM',
  'REPLACE_TONER',
  'SWITCH_TRAY',
  'RETRY_LATER',
  'USE_ANOTHER_PRINTER',
];

String faultText(String languageCode, String faultKey) => bs(
    languageCode,
    kKnownFaultKeys.contains(faultKey) ? 'fault.$faultKey' : 'fault.UNKNOWN');

String actionText(String languageCode, String actionKey) =>
    bs(languageCode, 'action.$actionKey');

/// The six settings, named for the lines below.
String settingText(String languageCode, String key) =>
    bs(languageCode, 'setting.$key');

/// One short question for a value the request left open.
String clarifyText(String languageCode, String key) =>
    bs(languageCode, 'clarify.$key');

/// One line saying why a setting stayed as it was. [reason] is a host code;
/// a code this build does not know gets the plain wording.
String refusalText(String languageCode, String reason, String settingKey) {
  // Finishing (staple, punch, bind) the printer cannot do: it names the thing
  // and says it was not applied, whatever the code.
  if (kFinishingKeys.contains(settingKey)) {
    return finishingRefusalText(languageCode, settingKey);
  }
  final key =
      kRefusalReasons.contains(reason) ? 'refuse.$reason' : 'refuse.UNKNOWN';
  return bs(languageCode, key)
      .replaceAll('{setting}', settingText(languageCode, settingKey));
}

/// Every key defined below, for the parity test.
Iterable<String> get brainStringKeys => _brainStrings.keys;

const Map<String, Map<String, String>> _brainStrings = {
  // ---- suggestions in print setup ----
  'suggest.history': {
    'en': 'Pre-selected based on your last prints',
    'ar': 'تم الاختيار مسبقًا بناءً على آخر طباعاتك',
  },
  'suggest.printer': {
    'en': 'Pre-selected for this printer',
    'ar': 'تم الاختيار مسبقًا لهذه الطابعة',
  },
  'suggest.undo': {'en': 'Undo', 'ar': 'تراجع'},

  // ---- free-text request in print setup ----
  'request.label': {'en': 'Tell us how you want it', 'ar': 'اكتب كيف تريد الطباعة'},
  'request.hint': {
    'en': 'For example: color, both sides',
    'ar': 'مثال: ملون وعلى الوجهين',
  },
  'request.same': {
    'en': 'Already set that way. Nothing changed.',
    'ar': 'الإعدادات مضبوطة بهذا الشكل بالفعل. لم يتغير شيء.',
  },
  'request.unsupported': {
    'en': 'This printer does not offer that option. Nothing changed.',
    'ar': 'هذه الطابعة لا توفر هذا الخيار. لم يتغير شيء.',
  },
  'request.go': {'en': 'Apply', 'ar': 'تطبيق'},
  'request.local': {'en': 'Handled on this phone', 'ar': 'تتم المعالجة على هذا الهاتف'},
  'request.done': {'en': 'Settings updated from your note', 'ar': 'تم تحديث الإعدادات من ملاحظتك'},
  'request.none': {
    'en': 'Could not match that to a setting. Choose below.',
    'ar': 'تعذر ربط ذلك بإعداد. اختر من الأسفل.',
  },

  // ---- what the document looks like ----
  'doc.label': {'en': 'Looks like', 'ar': 'يبدو أنه'},
  'doc.photo': {'en': 'a photo', 'ar': 'صورة'},
  'doc.document': {'en': 'a document', 'ar': 'مستند'},
  'doc.spreadsheet': {'en': 'a spreadsheet', 'ar': 'جدول بيانات'},
  'doc.slides': {'en': 'slides', 'ar': 'عرض تقديمي'},
  'doc.form': {'en': 'a form', 'ar': 'نموذج'},
  'doc.id_card': {'en': 'an ID card', 'ar': 'بطاقة هوية'},
  'doc.receipt': {'en': 'a receipt', 'ar': 'إيصال'},
  'doc.other': {'en': 'a file', 'ar': 'ملف'},

  // ---- job failure help and scan name ----
  'jobfault.title': {'en': 'Why it failed and what to try', 'ar': 'لماذا فشلت وماذا تجرب'},
  'scan.savedAs': {'en': 'Saved as', 'ar': 'تم الحفظ باسم'},

  // ---- fault explanations in diagnostics ----
  'fault.title': {'en': 'What this usually means', 'ar': 'ماذا يعني هذا عادةً'},
  'fault.PRINTER_OFFLINE': {
    'en': 'The printer cannot be reached on the network.',
    'ar': 'لا يمكن الوصول إلى الطابعة على الشبكة.',
  },
  'fault.PAPER_EMPTY': {
    'en': 'The printer is out of paper.',
    'ar': 'الورق في الطابعة خلص.',
  },
  'fault.PAPER_JAMMED': {
    'en': 'Paper is stuck inside the printer.',
    'ar': 'فيه ورقة عالقة داخل الطابعة.',
  },
  'fault.TONER_LOW': {
    'en': 'Toner or ink is running low.',
    'ar': 'الحبر أو التونر قارب على الانتهاء.',
  },
  'fault.TONER_EMPTY': {
    'en': 'Toner or ink has run out.',
    'ar': 'الحبر أو التونر خلص.',
  },
  'fault.TRAY_MISMATCH': {
    'en': 'The paper in the tray does not match the job.',
    'ar': 'الورق الموجود في الدرج لا يطابق المطلوب في الطباعة.',
  },
  'fault.SLOW_RESPONSE': {
    'en': 'The printer is answering slowly.',
    'ar': 'الطابعة بطيئة في الرد.',
  },
  'fault.UNKNOWN': {
    'en': 'We could not tell exactly what is wrong. Check the printer and try again.',
    'ar': 'لم نتمكن من معرفة المشكلة بالضبط. افحص الطابعة وحاول مرة أخرى.',
  },
  'action.CHECK_POWER_AND_NETWORK': {
    'en': 'Check that the printer is on and on the same Wi-Fi as this phone.',
    'ar': 'تأكد أن الطابعة شغالة وعلى نفس شبكة الواي فاي التي عليها الهاتف.',
  },
  'action.REFILL_PAPER': {
    'en': 'Load paper in the tray.',
    'ar': 'ضع ورقًا في الدرج.',
  },
  'action.CLEAR_JAM': {
    'en': 'Open the covers and remove the stuck paper.',
    'ar': 'افتح الأغطية وأخرج الورقة العالقة.',
  },
  'action.REPLACE_TONER': {
    'en': 'Replace the toner or ink cartridge.',
    'ar': 'غيّر خرطوشة الحبر أو التونر.',
  },
  'action.SWITCH_TRAY': {
    'en': 'Choose another tray, or load the right paper in this one.',
    'ar': 'اختر درجًا آخر، أو ضع الورق المناسب في هذا الدرج.',
  },
  'action.RETRY_LATER': {
    'en': 'Wait a minute and try again.',
    'ar': 'انتظر دقيقة ثم حاول مرة أخرى.',
  },
  'action.USE_ANOTHER_PRINTER': {
    'en': 'Try another printer.',
    'ar': 'جرّب طابعة أخرى.',
  },

  // ---- consent (shown when a cloud key is added) ----
  'consent.title': {
    'en': 'Use your own cloud key?',
    'ar': 'تستخدم مفتاحك السحابي؟',
  },
  'consent.sent': {
    'en': 'What is sent: technical facts, such as printer model, print '
        'options, document type, page count and error codes. Never file '
        'contents, file names or document text.',
    'ar': 'ما الذي يتم إرساله: معلومات تقنية، مثل طراز الطابعة وخيارات '
        'الطباعة ونوع المستند وعدد الصفحات ورموز الأعطال. لا يتم إرسال '
        'محتوى الملفات ولا أسماءها ولا نص المستندات أبدًا.',
  },
  'consent.assistant': {
    'en': 'When you type a question, it also sends the printer\'s '
        'model, its current status and diagnostics, the last few print '
        'attempts, the earlier messages in this chat, and the words you typed. '
        'The printer\'s network address is removed before anything is sent.',
    'ar': 'لما تسأل المساعد، بيتبعت كمان طراز الطابعة وحالتها وتشخيصها، '
        'وآخر محاولات الطباعة، والرسائل السابقة في المحادثة، والكلام اللي كتبته. '
        'عنوان الطابعة على الشبكة بيتشال قبل ما أي حاجة تتبعت.',
  },
  'consent.to': {
    'en': 'Sent to: the provider you chose',
    'ar': 'يُرسل إلى: المزود الذي اخترته',
  },
  'consent.optional': {
    'en': 'This is optional. The app works without it, using suggestions that '
        'stay on this device.',
    'ar': 'هذا اختياري. التطبيق يعمل بدونه، بالاقتراحات التي تبقى على هذا '
        'الجهاز.',
  },
  'consent.learn': {
    'en': 'Answers you accept may be saved on this device to improve your '
        'suggestions. You can see and delete them in Settings.',
    'ar': 'الإجابات التي تقبلها قد تُحفظ على هذا الجهاز لتحسين اقتراحاتك. '
        'تقدر تشوفها وتحذفها من الإعدادات.',
  },
  'consent.revoke': {
    'en': 'You can turn this off any time by removing the key in Settings.',
    'ar': 'تقدر توقف هذا في أي وقت بحذف المفتاح من الإعدادات.',
  },
  'consent.accept': {'en': 'Accept and save key', 'ar': 'موافق وحفظ المفتاح'},
  'consent.decline': {'en': 'Decline', 'ar': 'رفض'},
  'consent.declined': {
    'en': 'Key not saved. Cloud features stay off.',
    'ar': 'لم يتم حفظ المفتاح. الميزات السحابية تبقى متوقفة.',
  },
  'consent.failed': {
    'en': 'Could not record your choice, so the key was not saved.',
    'ar': 'تعذر تسجيل اختيارك، لذلك لم يتم حفظ المفتاح.',
  },

  // ---- ask screen gate ----
  'ask.needKey': {
    'en': 'Add your own cloud key in Settings to use this section.',
    'ar': 'أضف مفتاحك السحابي من الإعدادات لاستخدام هذا القسم.',
  },
  'ask.openSettings': {'en': 'Open Settings', 'ar': 'فتح الإعدادات'},

  // ---- saved suggestions (settings) ----
  'saved.title': {'en': 'Saved suggestions', 'ar': 'الاقتراحات المحفوظة'},
  'saved.subtitle': {
    'en': 'What this device remembered from choices you accepted',
    'ar': 'ما حفظه هذا الجهاز من اختياراتك المقبولة',
  },
  'saved.empty': {'en': 'Nothing saved yet.', 'ar': 'لا يوجد شيء محفوظ بعد.'},
  'saved.unavailable': {
    'en': 'Saved suggestions are not available right now.',
    'ar': 'الاقتراحات المحفوظة غير متاحة حاليًا.',
  },
  'saved.delete': {'en': 'Delete', 'ar': 'حذف'},
  'saved.deleteBody': {
    'en': 'Delete this saved suggestion? It cannot be undone.',
    'ar': 'سيتم حذف هذا الاقتراح المحفوظ نهائيًا. هل تريد المتابعة؟',
  },
  'saved.reset': {'en': 'Delete all', 'ar': 'حذف الكل'},
  'saved.resetBody': {
    'en': 'All saved suggestions will be deleted from this device.',
    'ar': 'سيتم حذف كل الاقتراحات المحفوظة من هذا الجهاز.',
  },
  'saved.cancel': {'en': 'Cancel', 'ar': 'إلغاء'},
  'saved.failed': {
    'en': 'That did not work. Try again.',
    'ar': 'لم تنجح العملية. حاول مرة أخرى.',
  },
  'saved.kind.choice': {'en': 'Choice', 'ar': 'اختيار'},
  'saved.kind.term': {'en': 'Term', 'ar': 'مصطلح'},
  'saved.kind.habit': {'en': 'Habit', 'ar': 'عادة'},

  // ---- what the app learned (settings) ----
  'memory.title': {'en': 'What the app learned', 'ar': 'اللي التطبيق اتعلمه'},
  'memory.subtitle': {
    'en': 'Kept on this phone only. You can delete any of it.',
    'ar': 'محفوظ على الموبايل ده بس. تقدر تمسح أي حاجة منه.',
  },
  'memory.learning': {'en': 'Keep learning from my choices', 'ar': 'كمّل تعلّم من اختياراتي'},
  'memory.learningOff': {
    'en': 'Learning is off. Nothing new is saved.',
    'ar': 'التعلّم واقف. مفيش حاجة جديدة بتتحفظ.',
  },
  'memory.empty': {'en': 'Nothing learned yet.', 'ar': 'لسه مفيش حاجة اتعلمها.'},
  'memory.unavailable': {
    'en': 'This is not available right now.',
    'ar': 'ده مش متاح دلوقتي.',
  },
  'memory.reset': {'en': 'Delete everything', 'ar': 'امسح كل حاجة'},
  'memory.resetBody': {
    'en': 'Everything the app learned will be deleted from this phone. This cannot be undone.',
    'ar': 'كل اللي التطبيق اتعلمه هيتمسح من الموبايل ده. مينفعش ترجّعه.',
  },
  'memory.delete': {'en': 'Delete', 'ar': 'مسح'},
  'memory.deleteBody': {
    'en': 'Delete this one? It cannot be undone.',
    'ar': 'تمسح الحاجة دي؟ مش هينفع ترجعها.',
  },
  'memory.cancel': {'en': 'Cancel', 'ar': 'إلغاء'},
  'memory.failed': {
    'en': 'That did not work. Try again.',
    'ar': 'العملية ما نجحتش. جرب تاني.',
  },
  'memory.kind.example': {'en': 'Examples', 'ar': 'أمثلة'},
  'memory.kind.glossary': {'en': 'Terms', 'ar': 'مصطلحات'},
  'memory.kind.phrases': {'en': 'Learned phrases', 'ar': 'عبارات اتعلمها'},
  'memory.resetPhrases': {'en': 'Delete learned phrases', 'ar': 'امسح العبارات اللي اتعلمها'},
  'memory.resetPhrasesBody': {
    'en': 'The phrases the app learned will be deleted from this phone. Other things it learned stay.',
    'ar': 'العبارات اللي التطبيق اتعلمها هتتمسح من الموبايل ده. باقي اللي اتعلمه هيفضل.',
  },
  'memory.kind.pref': {'en': 'Preferences', 'ar': 'تفضيلات'},
  'memory.kind.audit': {'en': 'Activity log', 'ar': 'سجل النشاط'},
  'memory.kind.history': {'en': 'History', 'ar': 'السجل'},

  // ---- provider choice (no hidden default) ----
  'provider.choose': {'en': 'Choose a provider', 'ar': 'اختر المزود'},
  'provider.required': {
    'en': 'Choose a provider first, then save the key.',
    'ar': 'اختر المزود أولًا، ثم احفظ المفتاح.',
  },

  // ---- Arabic wording choice (settings) ----
  'dialect.title': {'en': 'Arabic wording', 'ar': 'لهجة الكلام'},
  'dialect.auto': {'en': 'Automatic (follow what I type)', 'ar': 'تلقائي (حسب اللي بكتبه)'},
  'dialect.cairene': {'en': 'Cairene (plain Egyptian)', 'ar': 'مصري (قاهري)'},
  'dialect.alexandrian': {'en': 'Alexandrian', 'ar': 'إسكندراني'},
  'dialect.saidi': {'en': 'Saidi', 'ar': 'صعيدي'},

  // ---- settings tile text ----
  'ask.tile': {'en': 'Ask about printing', 'ar': 'اسأل عن الطباعة'},

  // ---- one question before overwriting settings the user chose ----
  // NATIVE REVIEW REQUIRED (UX layer owns these): {what} is "setting value" pairs, e.g. "paper size A4".
  'overwrite.ask': {
    'en': 'You set {what}. Change it?',
    'ar': 'انت مختار {what}. أغيّره؟',
  },
  'overwrite.keep': {'en': 'Keep it', 'ar': 'سيبه زي ما هو'},
  'overwrite.change': {'en': 'Change it', 'ar': 'غيّره'},

  // ---- one question when the request left a value open ----
  'clarify.paperSize': {'en': 'Which paper size?', 'ar': 'أنهي مقاس ورق تحب؟'},
  'clarify.colorMode': {
    'en': 'Color or black and white?',
    'ar': 'تحب الطباعة ملونة ولا أبيض وأسود؟',
  },
  'clarify.duplexMode': {
    'en': 'One side or both sides?',
    'ar': 'تحب على وش واحد ولا الوشين؟',
  },
  'clarify.quality': {
    'en': 'Normal quality or higher?',
    'ar': 'تحب الجودة عادية ولا أعلى؟',
  },
  'clarify.paperSource': {'en': 'Which tray?', 'ar': 'تحب من أنهي درج؟'},
  'clarify.copies': {'en': 'How many copies?', 'ar': 'تحب كام نسخة؟'},

  // ---- the settings, named in one line ----
  'setting.paperSize': {'en': 'paper size', 'ar': 'مقاس الورق'},
  'setting.colorMode': {'en': 'color', 'ar': 'الألوان'},
  'setting.duplexMode': {'en': 'double-sided printing', 'ar': 'الطباعة على الوشين'},
  'setting.quality': {'en': 'quality', 'ar': 'الجودة'},
  'setting.paperSource': {'en': 'the tray', 'ar': 'الدرج'},
  'setting.copies': {'en': 'the number of copies', 'ar': 'عدد النسخ'},

  // ---- why a setting stayed as it was (never swap a value in silence) ----
  'refuse.NOT_SUPPORTED': {
    'en': 'This printer cannot do {setting} that way, so the setting stayed as it was.',
    'ar': 'الطابعة دي مش بتدعم {setting} بالشكل اللي طلبته، والإعداد فضل زي ما هو.',
  },
  'refuse.CAPABILITY_UNKNOWN': {
    'en': 'We could not read what this printer can do, so the setting stayed as it was.',
    'ar': 'معرفناش نقرا إمكانيات الطابعة، والإعداد فضل زي ما هو.',
  },
  'refuse.GATE_REJECTED': {
    'en': 'The printer refused {setting} before sending, so the setting stayed as it was.',
    'ar': 'الطابعة رفضت {setting} قبل ما نرسل، والإعداد فضل زي ما هو.',
  },
  'refuse.CONFLICT': {
    'en': 'The request contradicted itself on {setting}, so the setting stayed as it was.',
    'ar': 'الطلب كان فيه تعارض في {setting}، والإعداد فضل زي ما هو.',
  },
  'refuse.UNKNOWN': {
    'en': 'This printer will not take {setting} that way, so the setting stayed as it was.',
    'ar': 'الطابعة مش بتاخد {setting} بالشكل اللي طلبته، والإعداد فضل زي ما هو.',
  },

  // ---- print options guide (row 13.3) ----
  'options.title': {'en': 'What these options mean', 'ar': 'ماذا تعني هذه الخيارات'},
  'options.tooltip': {'en': 'What these options mean', 'ar': 'ماذا تعني هذه الخيارات'},
  'options.intro': {
    'en': 'What each setting does, and what the app sends to this printer.',
    'ar': 'كل إعداد بيعمل إيه، والتطبيق بيبعت إيه للطابعة دي.',
  },
  'options.loading': {
    'en': 'Reading the printer options…',
    'ar': 'جارٍ قراءة خيارات الطابعة…',
  },
  'options.unavailable': {
    'en': 'The printer options are not available right now.',
    'ar': 'خيارات الطابعة مش متاحة دلوقتي.',
  },
  'options.close': {'en': 'Close', 'ar': 'إغلاق'},
  'options.family.paperSize': {'en': 'Paper size', 'ar': 'حجم الورق'},
  'options.family.paperSource': {'en': 'Paper source', 'ar': 'مصدر الورق'},
  'options.family.colorMode': {'en': 'Colour', 'ar': 'الألوان'},
  'options.family.duplexMode': {'en': 'Two-sided printing', 'ar': 'الطباعة على الوجهين'},
  'options.family.quality': {'en': 'Print quality', 'ar': 'جودة الطباعة'},
  'options.state.changed': {
    'en': 'The app sends this instead:',
    'ar': 'التطبيق بيبعت بدالها:',
  },
  'options.state.notListed': {
    'en': 'The printer did not list this, so the app leaves the choice to the printer.',
    'ar': 'الطابعة ما ذكرتش الخيار ده، فالتطبيق بيسيب الاختيار للطابعة.',
  },
  'options.state.notReported': {
    'en': 'The printer did not report this setting, so the app cannot confirm it.',
    'ar': 'الطابعة ما بلّغتش عن الإعداد ده، فالتطبيق مش قادر يتأكد منه.',
  },
  'options.state.notChecked': {
    'en': 'The app cannot check this setting against the printer.',
    'ar': 'التطبيق مش بيقدر يتحقق من الإعداد ده على الطابعة.',
  },
  'options.finishingTitle': {'en': 'Not available', 'ar': 'غير متاح'},
  'options.finishing': {
    'en': 'Stapling, hole punching and binding: the print job this app sends has no field for them, so it cannot ask any printer for them.',
    'ar': 'التدبيس والتخريم والتجليد: ملف الطباعة اللي التطبيق بيبعته مفيهوش خانة ليهم، فمش ممكن يطلبهم من أي طابعة.',
  },

  // ---- printer status (row 13.3) ----
  'status.title': {'en': 'Printer status', 'ar': 'حالة الطابعة'},
  'status.tooltip': {'en': 'What the printer is saying', 'ar': 'الطابعة بتقول إيه'},
  'status.intro': {
    'en': 'What the printer itself reported, reading by reading.',
    'ar': 'اللي الطابعة بلّغت عنه بنفسها، قراءة بقراءة.',
  },
  'status.loading': {
    'en': 'Reading the printer status…',
    'ar': 'جارٍ قراءة حالة الطابعة…',
  },
  'status.unavailable': {
    'en': 'The printer status is not available right now.',
    'ar': 'حالة الطابعة مش متاحة دلوقتي.',
  },
  'status.close': {'en': 'Close', 'ar': 'إغلاق'},
  'status.line.online': {'en': 'Connection', 'ar': 'الاتصال'},
  'status.line.paper': {'en': 'Paper', 'ar': 'الورق'},
  'status.line.toner': {'en': 'Toner', 'ar': 'الحبر'},
  'status.line.error': {'en': 'Errors', 'ar': 'الأخطاء'},
  'status.headline.offline': {
    'en': 'The app cannot reach the printer right now. Everything below is from the last time it answered.',
    'ar': 'التطبيق مش قادر يوصل للطابعة دلوقتي. كل اللي تحت من آخر مرة ردّت فيها.',
  },
  'status.headline.paperJammed': {
    'en': 'Paper is jammed. Clear the jam before printing.',
    'ar': 'في ورق محشور. لازم تشيله قبل الطباعة.',
  },
  'status.headline.paperEmpty': {
    'en': 'The printer has no paper.',
    'ar': 'الطابعة مفيهاش ورق.',
  },
  'status.headline.tonerEmpty': {
    'en': 'The toner is empty.',
    'ar': 'الحبر فارغ.',
  },
  'status.headline.error': {
    'en': 'The printer reported an error.',
    'ar': 'الطابعة بلّغت عن خطأ.',
  },
  'status.headline.paperLow': {
    'en': 'The paper is running low.',
    'ar': 'الورق بيخلص.',
  },
  'status.headline.tonerLow': {
    'en': 'The toner is running low.',
    'ar': 'الحبر بيخلص.',
  },
  'status.headline.warning': {
    'en': 'The printer reported a warning.',
    'ar': 'الطابعة بلّغت عن تحذير.',
  },
  'status.headline.degraded': {
    'en': 'The printer is working, but it reported low performance.',
    'ar': 'الطابعة شغالة، بس بلّغت عن أداء منخفض.',
  },
  'status.headline.ready': {
    'en': 'The printer is ready, and it reported every reading.',
    'ar': 'الطابعة جاهزة، وبلّغت عن كل القراءات.',
  },
  'status.headline.partlyReported': {
    'en': 'The printer is reachable, but it did not report every reading.',
    'ar': 'الطابعة متاحة، بس ما بلّغتش عن كل القراءات.',
  },
  'status.headline.unknown': {
    'en': 'The app does not know this printer state right now.',
    'ar': 'التطبيق مش عارف حالة الطابعة دي دلوقتي.',
  },
  'status.state.ONLINE': {'en': 'connected', 'ar': 'متصلة'},
  'status.state.OFFLINE': {'en': 'not reachable', 'ar': 'غير متصلة'},
  'status.state.BUSY': {'en': 'busy', 'ar': 'مشغولة'},
  'status.state.DEGRADED': {'en': 'low performance', 'ar': 'أداء منخفض'},
  'status.state.UNKNOWN': {'en': 'unknown', 'ar': 'غير معروف'},
  'status.state.NOT_REPORTED': {'en': 'not reported', 'ar': 'لم تُبلّغ'},
  'status.state.UNSUPPORTED': {'en': 'not supported', 'ar': 'غير مدعوم'},
  'status.state.READY': {'en': 'ready', 'ar': 'جاهز'},
  'status.state.LOW': {'en': 'low', 'ar': 'منخفض'},
  'status.state.EMPTY': {'en': 'empty', 'ar': 'فارغ'},
  'status.state.JAMMED': {'en': 'jammed', 'ar': 'محشور'},
  'status.state.OK': {'en': 'fine', 'ar': 'جيد'},
  'status.state.NONE': {'en': 'none', 'ar': 'لا يوجد'},
  'status.state.WARNING': {'en': 'warning', 'ar': 'تحذير'},
  'status.state.ERROR': {'en': 'error', 'ar': 'خطأ'},

  // ---- diagnostics reading (row 13.3) ----
  'diagnostics.title': {'en': 'What the checks mean', 'ar': 'معنى نتائج الفحوصات'},
  'diagnostics.stale': {
    'en': 'These results are from the last discovery, not a fresh check.',
    'ar': 'النتايج دي من آخر استكشاف، مش فحص جديد.',
  },
  'diagnostics.failed': {
    'en': '{failed} of {total} checks failed.',
    'ar': '{failed} من {total} فحص فشل.',
  },
  'diagnostics.warned': {
    'en': '{warned} of {total} checks came back with a warning.',
    'ar': '{warned} من {total} فحص رجع بتحذير.',
  },
  'diagnostics.headline.noTests': {
    'en': 'The run did not produce any checks to read.',
    'ar': 'الفحص ما طلّعش أي اختبارات تتقرأ.',
  },
  'diagnostics.headline.printerOffline': {
    'en': 'The printer did not answer. Nothing past that point could be checked.',
    'ar': 'الطابعة ما ردّتش. اللي بعد النقطة دي ما اتفحصش.',
  },
  'diagnostics.headline.networkUnreachable': {
    'en': 'The app could not reach the printer over the network. Check the network before the printer.',
    'ar': 'التطبيق مش قادر يوصل للطابعة عن طريق الشبكة. اتأكد من الشبكة قبل الطابعة.',
  },
  'diagnostics.headline.portClosed': {
    'en': 'The printer answered, but the printing port is closed. Check that printing is turned on for it.',
    'ar': 'الطابعة ردّت، بس منفذ الطباعة مقفول. اتأكد إن الطباعة مفعّلة عليها.',
  },
  'diagnostics.headline.protocolUnsupported': {
    'en': 'The printer speaks a printing language the app cannot use for this job.',
    'ar': 'الطابعة بتتكلم لغة طباعة التطبيق مش قادر يستخدمها للمهمة دي.',
  },
  'diagnostics.headline.authFailure': {
    'en': 'The printer refused the login. Check the password saved for it.',
    'ar': 'الطابعة رفضت تسجيل الدخول. راجع كلمة السر المحفوظة لها.',
  },
  'diagnostics.headline.printerError': {
    'en': 'The printer reported an error of its own. Clear it before printing.',
    'ar': 'الطابعة بلّغت عن خطأ عندها. لازم يتشال قبل الطباعة.',
  },
  'diagnostics.headline.statusNotReported': {
    'en': 'The printer did not report its status, so the app could not check it.',
    'ar': 'الطابعة ما بلّغتش عن حالتها، فالتطبيق ما قدرش يفحصها.',
  },
  'diagnostics.headline.failedUnexplained': {
    'en': 'A check failed and the app could not tell why.',
    'ar': 'في فحص فشل والتطبيق مش عارف السبب.',
  },
  'diagnostics.headline.warningOnly': {
    'en': 'Nothing failed, but at least one check came back with a warning.',
    'ar': 'مفيش حاجة فشلت، بس فحص واحد على الأقل رجع بتحذير.',
  },
  'diagnostics.headline.nothingConcluded': {
    'en': 'The checks came back unknown, so this run concluded nothing either way.',
    'ar': 'الفحوصات رجعت غير معروفة، فالفحص ده ما استنتجش حاجة في أي اتجاه.',
  },
  'diagnostics.headline.ready': {
    'en': 'Every check passed.',
    'ar': 'كل الفحوصات نجحت.',
  },
  'diagnostics.cause.printer_offline': {'en': 'Printer not answering', 'ar': 'الطابعة مش بترد'},
  'diagnostics.cause.network_unreachable': {'en': 'Network unreachable', 'ar': 'الشبكة مش متاحة'},
  'diagnostics.cause.port_closed': {'en': 'Printing port closed', 'ar': 'منفذ الطباعة مقفول'},
  'diagnostics.cause.protocol_unsupported': {'en': 'Printing language not supported', 'ar': 'لغة الطباعة غير مدعومة'},
  'diagnostics.cause.auth_failure': {'en': 'Login refused', 'ar': 'تسجيل الدخول مرفوض'},
  'diagnostics.cause.printer_error': {'en': 'Printer error', 'ar': 'خطأ في الطابعة'},
  'diagnostics.cause.status_not_reported': {'en': 'Status not reported', 'ar': 'الحالة غير مُبلّغة'},
  'diagnostics.cause.not_determined': {'en': 'Cause not determined', 'ar': 'السبب غير محدد'},

  // Paper sizes.
  'opt.paperSize.A4': {'en': 'A4', 'ar': 'A4'},
  'opt.paperSize.A4.why': {
    'en': 'The usual office size in most countries: 210 by 297 mm.',
    'ar': 'حجم المكتب المعتاد في أغلب الدول: 210 × 297 مم.',
  },
  'opt.paperSize.LETTER': {'en': 'Letter', 'ar': 'ليتر'},
  'opt.paperSize.LETTER.why': {
    'en': 'The US letter size: 216 by 279 mm. A little wider and shorter than A4.',
    'ar': 'حجم ليتر الأمريكي: 216 × 279 مم، أعرض وأقصر شوية من A4.',
  },
  'opt.paperSize.LEGAL': {'en': 'Legal', 'ar': 'ليجال'},
  'opt.paperSize.LEGAL.why': {
    'en': 'The long US size: 216 by 356 mm. Used for contracts.',
    'ar': 'الحجم الأمريكي الطويل: 216 × 356 مم، بيستخدم في العقود.',
  },
  'opt.paperSize.A5': {'en': 'A5', 'ar': 'A5'},
  'opt.paperSize.A5.why': {
    'en': 'Half of A4: 148 by 210 mm. Used for notebooks and small booklets.',
    'ar': 'نص A4: 148 × 210 مم، للدفاتر والكتيبات الصغيرة.',
  },

  // Paper sources.
  'opt.paperSource.AUTO': {'en': 'Automatic', 'ar': 'تلقائي'},
  'opt.paperSource.AUTO.why': {
    'en': 'The printer picks a drawer that has the right paper.',
    'ar': 'الطابعة تختار الدرج اللي فيه الورق المناسب.',
  },
  'opt.paperSource.TRAY1': {'en': 'Drawer 1', 'ar': 'الدرج 1'},
  'opt.paperSource.TRAY1.why': {'en': 'The main drawer.', 'ar': 'الدرج الأساسي.'},
  'opt.paperSource.TRAY2': {'en': 'Drawer 2', 'ar': 'الدرج 2'},
  'opt.paperSource.TRAY2.why': {
    'en': 'The second drawer, usually for another size.',
    'ar': 'الدرج التاني، عادةً لحجم ورق مختلف.',
  },
  'opt.paperSource.MP': {'en': 'Multi-purpose feed', 'ar': 'درج متعدد الأغراض'},
  'opt.paperSource.MP.why': {
    'en': 'The multi-purpose feed: for thick paper, envelopes and labels.',
    'ar': 'الدرج متعدد الأغراض: للورق السميك والظروف والاستيكرات.',
  },

  // Colour.
  'opt.colorMode.AUTO': {'en': 'Automatic', 'ar': 'تلقائي'},
  'opt.colorMode.AUTO.why': {
    'en': 'The printer decides from the document itself.',
    'ar': 'الطابعة تقرر حسب المستند نفسه.',
  },
  'opt.colorMode.MONO': {'en': 'Black and white', 'ar': 'أبيض وأسود'},
  'opt.colorMode.MONO.why': {
    'en': 'Black and white only. Usually cheaper and faster.',
    'ar': 'أبيض وأسود بس. عادةً أرخص وأسرع.',
  },
  'opt.colorMode.COLOR': {'en': 'Colour', 'ar': 'ألوان'},
  'opt.colorMode.COLOR.why': {'en': 'Full colour.', 'ar': 'ألوان كاملة.'},

  // Two-sided printing.
  'opt.duplexMode.AUTO': {'en': 'Automatic', 'ar': 'تلقائي'},
  'opt.duplexMode.AUTO.why': {
    'en': 'The printer decides whether to use both sides.',
    'ar': 'الطابعة تقرر تستخدم الوجهين ولا لأ.',
  },
  'opt.duplexMode.SIMPLEX': {'en': 'One side', 'ar': 'وجه واحد'},
  'opt.duplexMode.SIMPLEX.why': {
    'en': 'One side of the sheet only.',
    'ar': 'وجه واحد من الورقة بس.',
  },
  'opt.duplexMode.DUPLEX_LONG': {'en': 'Both sides, long edge', 'ar': 'وجهان - الحافة الطويلة'},
  'opt.duplexMode.DUPLEX_LONG.why': {
    'en': 'Both sides, flipped along the long edge: like a book.',
    'ar': 'الوجهين مع قلب على الحافة الطويلة: زي الكتاب.',
  },
  'opt.duplexMode.DUPLEX_SHORT': {'en': 'Both sides, short edge', 'ar': 'وجهان - الحافة القصيرة'},
  'opt.duplexMode.DUPLEX_SHORT.why': {
    'en': 'Both sides, flipped along the short edge: like a calendar.',
    'ar': 'الوجهين مع قلب على الحافة القصيرة: زي التقويم.',
  },

  // Quality.
  'opt.quality.DRAFT': {'en': 'Draft', 'ar': 'مسودة'},
  'opt.quality.DRAFT.why': {
    'en': 'Faster and lighter on ink. Fine for drafts and checks.',
    'ar': 'أسرع وبتستهلك حبر أقل. مناسبة للمسودات والمراجعة.',
  },
  'opt.quality.NORMAL': {'en': 'Normal', 'ar': 'عادي'},
  'opt.quality.NORMAL.why': {'en': 'The everyday setting.', 'ar': 'الإعداد اليومي.'},
  'opt.quality.HIGH': {'en': 'High', 'ar': 'عالية'},
  'opt.quality.HIGH.why': {
    'en': 'Slower, uses more ink, sharper text and photos.',
    'ar': 'أبطأ وبتستهلك حبر أكتر، والنص والصور أوضح.',
  },
};
