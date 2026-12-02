/// Alexandrian and Saidi wording for the suggestion, consent, saved
/// suggestions and "what the app learned" strings. MARKED FOR NATIVE REVIEW.
/// A key missing here shows the Cairene text from brain_strings.dart. Short
/// words that read the same in every dialect are left out on purpose.
const bool kBrainDialectsNeedNativeReview = true;

const Map<String, String> kBrainAlexandrian = {
  'suggest.history': 'اتختار من الأول على حسب آخر طباعاتك',
  'suggest.printer': 'اتختار من الأول للطابعة دي',
  'request.label': 'اكتب عاوز تطبع إزاي',
  'request.hint': 'مثلا: ملون وعلى الوشين',
  'request.local': 'بتتعالج على الموبايل دا',
  'request.done': 'الإعدادات اتغيرت من كلامك',
  'request.none': 'مافهمتش ده يطابق أنهي إعداد. اختار من تحت.',
  'jobfault.title': 'ليه فشلت وأجرب إيه',
  'scan.savedAs': 'اتحفظ باسم',
  'fault.title': 'ده معناه إيه في العادة',
  'fault.PRINTER_OFFLINE': 'مش قادر أوصل للطابعة على الشبكة.',
  'fault.PAPER_EMPTY': 'الورق في الطابعة خلص.',
  'fault.PAPER_JAMMED': 'فيه ورقة عالقة جوا الطابعة.',
  'fault.TONER_LOW': 'الحبر أو التونر قرب يخلص.',
  'fault.TONER_EMPTY': 'الحبر أو التونر خلص.',
  'fault.TRAY_MISMATCH': 'الورق اللي في الدرج مش زي اللي مطلوب في الطباعة.',
  'fault.SLOW_RESPONSE': 'الطابعة بطيئة في الرد.',
  'fault.UNKNOWN':
      'ماعرفتش المشكلة فين بالظبط. شوف الطابعة وجرب تاني.',
  'action.CHECK_POWER_AND_NETWORK':
      'اتأكد إن الطابعة شغالة وعلى نفس الواي فاي اللي عليه الموبايل.',
  'action.REFILL_PAPER': 'حط ورق في الدرج.',
  'action.CLEAR_JAM': 'افتح الأغطية وطلع الورقة العالقة.',
  'action.REPLACE_TONER': 'غير خرطوشة الحبر أو التونر.',
  'action.SWITCH_TRAY': 'اختار درج تاني، أو حط الورق المناسب في الدرج دا.',
  'action.RETRY_LATER': 'استنى دقيقة وجرب تاني.',
  'action.USE_ANOTHER_PRINTER': 'جرب طابعة تانية.',
  'ask.needKey': 'ضيف مفتاحك السحابي من الإعدادات علشان تستخدم القسم دا.',
  'saved.subtitle': 'اللي الجهاز دا فكره من اختياراتك اللي وافقت عليها',
  'saved.empty': 'مافيش حاجة محفوظة لسه.',
  'saved.unavailable': 'الاقتراحات المحفوظة مش متاحة دلوقت.',
  'saved.failed': 'ماحصلش كدا. جرب تاني.',
  'memory.title': 'اللي التطبيق اتعلمه',
  'memory.subtitle': 'محفوظ على الموبايل دا بس. تقدر تمسح أي حاجة منه.',
  'memory.learning': 'كمل تعلم من اختياراتي',
  'memory.learningOff': 'التعلم واقف. مافيش حاجة جديدة بتتحفظ.',
  'memory.empty': 'لسه مافيش حاجة اتعلمها.',
  'memory.unavailable': 'ده مش متاح دلوقت.',
  'memory.failed': 'ماحصلش كدا. جرب تاني.',
  'provider.required': 'اختار المزود الأول، وبعدين احفظ المفتاح.',
  // The asking and refusal lines added with the clarification surface use the
  // same words in Alexandrian, so they are not listed here and fall back to
  // the Cairene text.
};

const Map<String, String> kBrainSaidi = {
  'suggest.history': 'اتختار من جبل على حسب آخر طباعاتك',
  'suggest.printer': 'اتختار من جبل للطابعة دي',
  'request.label': 'جول عاوز تطبع إزاي',
  'request.hint': 'مثلا: ملون وعلى الوشين',
  'request.local': 'بتتعالج على الموبايل ده',
  'request.done': 'الإعدادات اتغيرت من كلامك',
  'request.none': 'ماجدرتش أربطه بإعداد. اختار من تحت.',
  'jobfault.title': 'ليه فشلت وأجرب إيه',
  'scan.savedAs': 'اتحفظ باسم',
  'fault.title': 'ده معناه إيه في العادة',
  'fault.PRINTER_OFFLINE': 'مجدرش أوصل للطابعة على الشبكة.',
  'fault.PAPER_EMPTY': 'الورج في الطابعة خلص.',
  'fault.PAPER_JAMMED': 'فيه ورجة محشورة جوه الطابعة.',
  'fault.TONER_LOW': 'الحبر أو التونر جرب يخلص.',
  'fault.TONER_EMPTY': 'الحبر أو التونر خلص.',
  'fault.TRAY_MISMATCH': 'الورج اللي في الدرج مش زي المطلوب في الطباعة.',
  'fault.SLOW_RESPONSE': 'الطابعة بطيئة في الرد.',
  'fault.UNKNOWN': 'معرفتش المشكلة فين بالضبط. شوف الطابعة وجرب تاني.',
  'action.CHECK_POWER_AND_NETWORK':
      'اتأكد إن الطابعة شغالة وعلى نفس الواي فاي اللي عليه الموبايل.',
  'action.REFILL_PAPER': 'حط ورج في الدرج.',
  'action.CLEAR_JAM': 'افتح الأغطية وطلع الورجة المحشورة.',
  'action.REPLACE_TONER': 'غير خرطوشة الحبر أو التونر.',
  'action.SWITCH_TRAY': 'اختار درج تاني، أو حط الورج المناسب في الدرج ده.',
  'action.RETRY_LATER': 'استنى دجيجة وجرب تاني.',
  'action.USE_ANOTHER_PRINTER': 'جرب طابعة تانية.',
  'ask.needKey': 'ضيف مفتاحك السحابي من الإعدادات علشان تستخدم القسم ده.',
  'saved.subtitle': 'اللي الجهاز ده فكره من اختياراتك اللي وافجت عليها',
  'saved.empty': 'مافيهوش حاجة محفوظة لساته.',
  'saved.unavailable': 'الاقتراحات المحفوظة مش متاحة دلوك.',
  'saved.failed': 'ماحصلش إكده. جرب تاني.',
  'memory.title': 'اللي التطبيق اتعلمه',
  'memory.subtitle': 'محفوظ على الموبايل ده بس. تجدر تمسح أي حاجة منه.',
  'memory.learning': 'كمل تعلم من اختياراتي',
  'memory.learningOff': 'التعلم واجف. مافيهوش حاجة جديدة بتتحفظ.',
  'memory.empty': 'لساته مافيهوش حاجة اتعلمها.',
  'memory.unavailable': 'ده مش متاح دلوك.',
  'memory.failed': 'ماحصلش إكده. جرب تاني.',
  'provider.required': 'اختار المزود الأول، وبعدين احفظ المفتاح.',
  // Paper is ورج in Saidi; the rest of the asking and refusal lines use the
  // same words as the Cairene text.
  'clarify.paperSize': 'أنهي مقاس ورج تحب؟',
};
