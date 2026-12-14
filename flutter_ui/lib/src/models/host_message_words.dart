/// Sentences the host used to compose in its own words, worded where they are drawn.
///
/// The host knows what happened to the file; it does not know which language the person is reading in. It used to
/// decide both, so an Arabic screen showed an English sentence. Now it sends a key with the facts and this table turns
/// the key into the sentence on screen.
///
/// A key this build has no word for is not an error: the host's own text is shown exactly as sent. That is the honest
/// fallback in both directions - a newer host's key, a device's own status text, and a sentence that carries numbers
/// the app cannot recompose all pass through unchanged, and nothing is ever blanked.
const Map<String, Map<String, String>> hostMessageWords = {
  // Spec 8.2/8.3: what the preview is showing.
  'preview.pdfReady': {
    'ar': 'معاينة PDF جاهزة. يمكنك اختيار الصفحات بدقة.',
    'en': 'Real PDF preview is ready. You can select exact pages.',
  },
  'preview.pdfPageParseUnavailable': {
    'ar': 'تم التعرف على ملف PDF، لكن قراءة صفحاته غير متاحة لهذا المصدر.',
    'en': 'PDF detected, but page parsing is unavailable for this source.',
  },
  'preview.imageReady': {
    'ar': 'معاينة الصورة جاهزة. يُرسل هذا المصدر كصفحة واحدة.',
    'en': 'Image preview is ready. This source is submitted as a single-page print payload.',
  },
  'preview.typeUnavailable': {
    'ar': 'معاينة هذا النوع غير متاحة. يمكن إرسال الملف كاملًا.',
    'en': 'Preview rendering is unavailable for this file type. Full file can still be submitted.',
  },
  // The diagnostics rows: their titles, the two lines that describe what a row is showing, and the word for a
  // cause the printer never gave. These were English literals built inside the bridge, so an Arabic screen showed
  // "Protocol", "Visual match" and "Suggested steps" under Arabic copy.
  'diagnostics.rowProtocol': {'ar': 'البروتوكول', 'en': 'Protocol'},
  'diagnostics.rowVisualMatch': {'ar': 'مطابقة الصورة', 'en': 'Visual match'},
  'diagnostics.rowUserDiagnostics': {'ar': 'تشخيص المستخدم', 'en': 'User diagnostics'},
  'diagnostics.rowSuggestedSteps': {'ar': 'الخطوات المقترحة', 'en': 'Suggested steps'},
  'diagnostics.rowIdentityCheck': {'ar': 'فحص الهوية', 'en': 'Identity check'},
  'diagnostics.summaryProtocol': {
    'ar': 'البروتوكول الذي اختاره التشغيل.',
    'en': 'Primary protocol selected by runtime',
  },
  'diagnostics.summaryVisualMatch': {
    'ar': 'طريقة مطابقة الكتالوج.',
    'en': 'Catalog matching strategy',
  },
  // The printer reported no cause. The app says what it does not know instead of printing "Unknown".
  'diagnostics.causeUnknown': {
    'ar': 'لم تُبلّغ الطابعة عن سبب.',
    'en': 'The printer did not report a cause.',
  },
  // The diagnostics card's opening line, from the printer's reported state.
  'diagnostics.offline': {
    'ar': 'الطابعة تبدو غير متصلة. تحقق من الطاقة وكابل الشبكة أو Wi-Fi ومن صلاحية العنوان.',
    'en': 'Printer appears offline. Check power, network cable/Wi-Fi, and endpoint availability.',
  },
  'diagnostics.busy': {
    'ar': 'الطابعة مشغولة الآن. انتظر انتهاء المهمة الحالية ثم أعد المحاولة.',
    'en': 'Printer is currently busy. Wait until the active task completes, then retry.',
  },
  'diagnostics.noIssue': {
    'ar': 'لا توجد مشكلة حرجة مُبلَّغة. إن فشلت الطباعة، أعد الفحص وتحقّق من دعم البروتوكول.',
    'en': 'No critical runtime issue reported. If print fails, run discovery refresh and verify protocol support.',
  },
  // 50.65: the uncertain outcome is a class this app knows, and the host writes its sentence in English - so an Arabic
  // row told the reader in English that the pages may have printed, on the row where being understood matters most.
  // The Arabic is the host's own label for the class (PrintErrorClassifier.UNCERTAIN_OUTCOME.labelAr), so the two sides
  // agree on the words; the English is this screen's.
  'job.uncertainOutcome': {
    'ar': 'نتيجة الإرسال غير مؤكدة؛ قد تكون الصفحات طُبعت',
    'en': 'The send outcome is unconfirmed; the pages may have printed.',
  },

  // 51.106: the network rows the details screen draws from the printer record. The values are the host's fields; these
  // are the words around them, so the labels follow the reader's language instead of the English they were built with.
  'network.title': {'ar': 'الشبكة', 'en': 'Network'},
  'network.ip': {'ar': 'العنوان', 'en': 'Address'},
  'network.ipSummary': {'ar': 'العنوان الذي يصل إليه هذا التطبيق', 'en': 'The address this app reaches the printer on'},
  'network.connectionKind': {'ar': 'طريقة الاتصال', 'en': 'Connection'},
  'network.connectionKindSummary': {
    'ar': 'كيف عُثر على الطابعة ووُصل إليها',
    'en': 'How the printer was found and reached',
  },
  'network.protocol': {'ar': 'البروتوكول', 'en': 'Protocol'},
  'network.protocolSummary': {'ar': 'البروتوكول الذي استخدمه آخر إرسال', 'en': 'The protocol the last send used'},
  'network.lastSeen': {'ar': 'آخر ظهور', 'en': 'Last seen'},
  'network.lastSeenSummary': {
    'ar': 'آخر مرة سمع فيها هذا التطبيق من الطابعة',
    'en': 'When this app last heard from the printer',
  },
  'network.notReported': {'ar': 'لم تُبلّغ الطابعة عنه', 'en': 'Not reported'},
  // The job messages: the sentences the host writes beside a job row, each with the key the host writes in the same call
  // (core/JobMessageKeys.kt). The Arabic entries are the host's own sentences, so an Arabic screen reads exactly what it
  // read before; the English ones are the fix, because the host composes these in Arabic and an English screen used to
  // show Arabic. `{jobId}` and `{carrier}` are filled from messageParams; `carrier` is the host's neutral token (RAW,
  // LPD, IPP, USB, Bluetooth) and is never reworded into a phrase this build invents.
  'job.jobGoneFromQueue': {
    'ar': 'أفاد استعلام IPP أن الطابعة لم تعد تحتفظ بالمهمة (job-id={jobId})؛ اعتُبرت مكتملة وفق السلوك القياسي '
        'للطابعات في حذف المهام المنتهية.',
    'en': 'The printer no longer holds this job (job-id={jobId}), so it is treated as finished, which is what printers '
        'do with jobs they have already completed.',
  },
  'job.trackingStopped': {
    'ar': 'توقفت المتابعة الفعلية عبر IPP بعد فشل متكرر في الوصول للطابعة؛ تُعرض آخر حالة تم تأكيدها.',
    'en': 'Live tracking over IPP stopped after repeated failures reaching the printer; the last confirmed state is '
        'shown.',
  },
  'job.completionUnconfirmed': {
    'ar': 'لا يمكن تأكيد اكتمال المهمة تلقائيًا لهذا البروتوكول (لا يوجد تقرير من الطابعة)؛ تحقق من الطابعة أو أعد '
        'المحاولة يدويًا.',
    'en': 'This protocol cannot confirm that the job finished (the printer reports nothing); check the printer, or try '
        'again by hand.',
  },
  'job.pagesFiltered': {
    'ar': 'تم تجهيز المستند بالصفحات المحددة فقط (ترشيح محلي)؛ لن يُرسل وسم نطاق صفحات مكرر معه.',
    'en': 'The document was prepared with only the pages you chose (filtered here); no duplicate page-range is sent '
        'with it.',
  },
  'job.acceptedOverIpp': {
    'ar': 'قبلت الطابعة المهمة عبر IPP (job-id={jobId}) وجارٍ التحقق من حالتها فعليًا.',
    'en': 'The printer accepted the job over IPP (job-id={jobId}) and its state is being checked.',
  },
  // The mirror case: the host writes this one in Arabic only, so an English screen showed Arabic. No params.
  'job.acceptedWithoutHandle': {
    'ar': 'قبلت الطابعة المهمة عبر IPP دون إرجاع job-id، لذا لا يمكن التحقق التلقائي من الاكتمال.',
    'en': 'The printer accepted the job over IPP without returning a job-id, so completion cannot be checked from '
        'here.',
  },
  // The caveat is the sentence, not decoration: this line must not read as "printed". `carrier` is the host's neutral
  // token, so the English line names RAW, LPD, USB or Bluetooth rather than a phrase lifted from the Arabic.
  'job.handedToTransport': {
    'ar': 'أُرسل المستند إلى الطابعة. تأكيد التسليم عبر المسار فقط؛ {carrier} لا يوفر إشارة اكتمال من الطابعة.',
    'en': 'The document was sent to the printer. Delivery is confirmed on the transport only; {carrier} gives no '
        'completion signal from the printer.',
  },

};

/// The sentence for [key] in [lang], or null when this build has no word for that key.
String? hostMessageWord(String lang, String key) {
  if (key.trim().isEmpty) return null;
  final words = hostMessageWords[key.trim()];
  if (words == null) return null;
  return words[lang] ?? words['en'];
}

/// The sentence to draw: the keyed one when this build knows the key, the host's own text otherwise.
String hostMessageText(String lang, String key, String hostText) {
  return hostMessageWord(lang, key) ?? hostText;
}

/// The same, with the values the sentence speaks filled in from [params].
///
/// Three cases and no fourth, the same as [hostMessageText]: a key this build knows is worded and its placeholders are
/// filled; a key it does not know keeps the host's sentence exactly as sent; and a key whose sentence needs a value the
/// row did not carry keeps the host's sentence too, because a line with a `{jobId}` left in it is a template on screen
/// rather than something a person can read.
String hostMessageTextWith(
    String lang, String key, Map<String, String> params, String hostText) {
  final word = hostMessageWord(lang, key);
  if (word == null) return hostText;
  var out = word;
  params.forEach((name, value) {
    out = out.replaceAll('{$name}', value);
  });
  if (out.contains('{')) return hostText;
  return out;
}

/// The reader's own notes about a file, worded for the screen.
///
/// The host composes these in Arabic and they travel as sentences in documentFacts.notes. This build words the ones it
/// knows, keyed by the host's own text the way document_name_words keys a stored document name, and a note it does not
/// know is **not drawn**: the app does not put one language's sentence on the other language's screen. That is the same
/// rule the rest of this work follows, and adding a note here is how it becomes visible.
String? documentNoteText(String lang, String hostNote) {
  final note = hostNote.trim();
  if (note.isEmpty) return null;

  // The deck note. Its tail follows the conversion (row 8.55), so this reads the tail rather than assuming it: the
  // pictures caveat rides inside the success clause and comes off when the renderer draws them.
  final slides = RegExp(r'^عدد الشرائح:\s*(\d+)(?:، منها (\d+) مخفية)?\.').firstMatch(note);
  if (slides != null) {
    final count = slides.group(1)!;
    final hidden = slides.group(2);
    final String tailAr;
    final String tailEn;
    if (note.contains('وتعذّر تحويلها')) {
      tailAr = ' وتعذّر تحويلها إلى صور.';
      tailEn = ' It could not be converted to images.';
    } else if (note.contains('وتُطبع كصور')) {
      tailAr = ' وتُطبع كصور، كل شريحة صفحة، والصور داخل الشرائح لا تُرسم بعد.';
      tailEn = ' Each slide is printed as an image on its own page, and the pictures inside the slides are not drawn yet.';
    } else {
      tailAr = ' لا تُرسم الشرائح كصور.';
      tailEn = ' The slides are not drawn as images.';
    }
    final hiddenAr = hidden == null ? '' : '، منها $hidden مخفية';
    final hiddenEn = hidden == null ? '' : ' ($hidden hidden)';
    return lang == 'ar' ? 'عدد الشرائح: $count$hiddenAr.$tailAr' : 'Slides: $count$hiddenEn.$tailEn';
  }

  // The text route's paper sentence.
  if (note == 'يُطبع النص على ورق A4، وقد تضيف الطابعة هوامشها؛ التنسيق الأصلي غير محفوظ.') {
    return lang == 'ar'
        ? note
        : 'The text prints on A4, the printer may add its own margins, and the original layout is not kept.';
  }

  // The fonts a Word file asks for, which text-only printing does not keep.
  final fonts = RegExp(r'^الخطوط المطلوبة في الملف:\s*(.*)\.\s*الطباعة كنص لا تحفظ الخطوط\.$').firstMatch(note);
  if (fonts != null) {
    final list = fonts.group(1)!;
    return lang == 'ar' ? note : 'Fonts the file asks for: $list. Printing as text keeps none of them.';
  }

  // The preview's own limitation line for the same deck.
  if (note == 'عرض شرائح: تُرسم كل شريحة كصورة على صفحة مستقلة، والصور داخل الشرائح لا تُرسم بعد.') {
    return lang == 'ar'
        ? note
        : 'Slides: each slide is printed as an image on its own page, and the pictures inside the slides are not '
            'drawn yet.';
  }

  return null;
}
