/// Row 50.85, office half: the Office route note in the language the app is speaking.
///
/// OfficePrintPlan.noteFor builds these sentences in Arabic and the host sends them as prose, so an
/// English card read an Arabic paragraph above its own English sentence. The host already names the
/// route on the bridge ('NOT_OFFICE' | 'NATIVE' | 'TEXT' | 'REFUSED', OfficePrintPlan.routeName) and
/// says whether a text route still needs the user's yes, so the three fixed sentences can be worded
/// from what the app already holds, with no new field crossing the bridge.
///
/// Three rules, each of them a way to avoid showing a person something that is not their language
/// and not quite the truth either:
///  * a route this table does not know falls back to the host's own note, verbatim. An unknown route
///    is not permission to invent a sentence.
///  * a host that did not say whether it still wants the user's yes (null) is not a host that said
///    no. The two TEXT sentences differ in whether they ask, so a silent host falls back to its own
///    note; guessing "no" would drop a question the host still wanted asked.
///  * a refusal is worded too, once the host names the case. The host sends a key and the values its
///    sentence speaks (noteKey / noteParams), and [forNote] words all four refusal cases from that key,
///    naming the format through the {ext} parameter instead of the host's Arabic label. A refusal the
///    host names no key for keeps the host's own words: the ceiling moved, it did not disappear.
///
/// Which sentence a screen shows is decided once, in [resolve]: the host's key first, then the route
/// (for a host that names no key), then the host's own sentence. Every screen calls that one function so
/// the order cannot drift between them.
///
/// The Arabic below is the host's own, byte for byte. row50_85_office_note_text_test.dart reads
/// OfficePrintPlan.kt and fails the day the two disagree, which is the failure nobody would notice
/// on a screen. The English is ours: plain and factual, and not approved product copy.
class OfficeNoteText {
  const OfficeNoteText._();

  /// OfficePrintPlan.NATIVE_NOTE.
  static const String nativeAr =
      'أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة.';

  static const String nativeEn =
      'The original file was sent as it is and the printer handles it. The printer said it takes '
      'this kind, but we cannot promise how it will look on paper.';

  /// OfficePrintPlan.TEXT_NOTE.
  static const String textAr =
      'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.';

  static const String textEn =
      'The printer did not say it takes this kind, so the text was pulled out of the file and that '
      'is what prints, not the file itself.';

  /// OfficePrintPlan.TEXT_ASK_NOTE, shown beside [textAr]/[textEn] while the policy is ASK.
  static const String askAr =
      'طباعة النص ليست طباعة الملف؛ لن أطبعها بدلًا منه قبل موافقتك: اطبع النص، أو احفظ الملف بصيغة PDF.';

  static const String askEn = 'Nothing goes ahead without your answer.';

  /// The route names the host uses on the bridge (OfficePrintPlan.routeName).
  static const Set<String> routes = {'NATIVE', 'TEXT'};

  // The four refusals, as the host names them (OfficePrintPlan.refusalKey / Route.Refused.noteKey).
  // Each speaks {ext} - the extension of the file that was refused, upper case - so the sentence names
  // the format the person has in front of them without the host's Arabic label travelling with it.
  static const String noExtractorAr =
      'ملف {ext} غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله - أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).';
  static const String noExtractorEn =
      'A {ext} file cannot be printed inside the app, and the printer did not say it accepts it - send '
      'the file as PDF or save it in a modern format (DOCX/XLSX/PPTX).';

  static const String policyRefusesAr =
      'ملف {ext}: الطابعة لم تعلن أنها تقبل هذا النوع، وسياستك لا تسمح بطباعة النص بدلًا من الملف - أرسل الملف بصيغة PDF أو احفظه بصيغة تقبلها الطابعة.';
  static const String policyRefusesEn =
      'A {ext} file: the printer did not say it accepts this type, and your policy does not allow '
      'printing the text instead of the file - send the file as PDF or save it in a format the printer '
      'accepts.';

  static const String notApprovedAr =
      'لم يوافق المستخدم على طباعة نص الملف بدلًا من الملف نفسه، فلن يُطبع شيء. افتح شاشة التأكيد واختر طباعة النص أو احفظ الملف بصيغة PDF.';
  static const String notApprovedEn =
      'The user did not agree to print the file text instead of the file itself, so nothing will print. '
      'Open the confirm screen and choose to print the text, or save the file as PDF.';

  // 8.53: the refusal names the format and the reason, both as parameters. The host sends the reason as
  // a code (ExtractFailureCodes) and this table words it, so the clause a person reads is theirs - the
  // host's own sentence for the same failure was Arabic and sat in the middle of an English card.
  static const String noTextAr =
      'تعذّر استخراج نص من ملف {ext} للطباعة: {why}؛ فلن يُطبع شيء.';
  static const String noTextEn =
      'No text could be extracted from the {ext} file: {why}, so nothing will print.';

  /// OfficePrintPlan.Route.Converted - the file was rendered to PDF on this device because the
  /// printer did not advertise the file's own format and did advertise PDF.
  static const String convertedAr =
      'الطابعة لا تقبل هذا النوع من الملفات، فحُوّل الملف إلى PDF على هذا الجهاز، وهذا الـPDF هو ما يُطبع.';
  static const String convertedEn =
      'The printer does not take this kind of file, so it was turned into a PDF on this device and '
      'that PDF is what prints.';

  /// OfficePrintPlan's OFFICE_NOTE_CONVERSION_FAILED - the conversion itself did not produce a
  /// usable PDF, so nothing was sent.
  static const String conversionFailedAr =
      'تعذّر تحويل الملف إلى PDF على هذا الجهاز، فلم يُرسل شيء إلى الطابعة.';
  static const String conversionFailedEn =
      'This file could not be turned into a PDF on this device, so nothing was sent to the printer.';

  /// The reason clause for each code the host can send with OFFICE_NOTE_NO_TEXT (ExtractFailureCodes.kt).
  ///
  /// The codes are identifiers, so they are never printed: a code this table does not know - a newer host,
  /// a failure added without a sentence here - falls back to [whyUnknown], which says the true thing (the
  /// reader did not say why) instead of showing a token to someone who cannot act on it.
  static const Map<String, Map<String, String>> whyClauses = {
    'EMPTY_FILE': {'ar': 'الملف فارغ', 'en': 'the file is empty'},
    'DOCX_CONTAINER_UNREADABLE': {
      'ar': 'تعذّرت قراءة حاوية الملف',
      'en': 'the file container could not be read',
    },
    'DOCX_NO_DOCUMENT_XML': {
      'ar': 'الملف لا يحتوي على متن مستند Word',
      'en': 'the file holds no Word document body',
    },
    'DOCX_BODY_UNREADABLE': {
      'ar': 'تعذّرت قراءة متن المستند',
      'en': 'the document body could not be read',
    },
    'DOCX_NO_PRINTABLE_TEXT': {
      'ar': 'المستند لا يحتوي على نص قابل للطباعة',
      'en': 'the document holds no printable text',
    },
    // 8.56: not "legacy". This clause is reached by a .docm and a .dotx too, and calling a macro-enabled
    // document or a template an old Word file names a format the app never read for it. The format the
    // person chose travels as the ext parameter, so the clause says only what failed.
    'WORD_TEXT_UNREADABLE': {
      'ar': 'تعذّرت قراءة نص مستند Word هذا داخل التطبيق',
      'en': 'the text of this Word document could not be read inside the app',
    },
    'SHEET_NO_TEXT': {'ar': 'الجدول لا يحتوي على نص', 'en': 'the sheet holds no text'},
    'SLIDES_NO_TEXT': {'ar': 'العرض لا يحتوي على نص', 'en': 'the deck holds no text'},
    'OPENDOCUMENT_NO_TEXT': {
      'ar': 'المستند لا يحتوي على نص',
      'en': 'the document holds no text',
    },
    'EPUB_NO_TEXT': {'ar': 'الكتاب لا يحتوي على نص', 'en': 'the book holds no text'},
    'RTF_NO_TEXT': {'ar': 'ملف RTF لا يحتوي على نص', 'en': 'the RTF file holds no text'},
    'PAGE_NO_TEXT': {'ar': 'الصفحة لا تحتوي على نص', 'en': 'the page holds no text'},
    'SVG_NO_TEXT': {'ar': 'صورة SVG لا تحتوي على نص', 'en': 'the SVG holds no text'},
    'ARCHIVE_EMPTY': {'ar': 'الملف المضغوط فارغ', 'en': 'the archive is empty'},
    'NO_PRINTABLE_TEXT': {
      'ar': 'لا يوجد نص قابل للطباعة في هذا الملف',
      'en': 'there is no printable text in this file',
    },
    'PDF_TEXT_UNAVAILABLE': {
      'ar': 'التطبيق لا يقرأ نصًا من ملفات PDF',
      'en': 'the app does not read text out of PDF files',
    },
    'IMAGE_TEXT_UNAVAILABLE': {
      'ar': 'الصورة لا تحتوي على نص يمكن قراءته',
      'en': 'a picture holds no text this app can read',
    },
    // The two the source never reached. They are raised by TolbaPrintDocumentAdapter before any format
    // reader sees the file (SOURCE_UNREADABLE, and SOURCE_TOO_LARGE_FOR_TEXT at the size cap), so a person
    // whose file was too large to read was told "the reader did not say why" about a reason the host had
    // named. The host's own two codes are worded here as clauses, not sentences, because that is the place
    // in the refusal they fill.
    'SOURCE_UNREADABLE': {
      'ar': 'تعذّر فتح الملف',
      'en': 'the file could not be opened',
    },
    'SOURCE_TOO_LARGE_FOR_TEXT': {
      'ar': 'الملف أكبر من أن يُقرأ نصه',
      'en': 'the file is too large to read its text',
    },
  };

  /// Every reason code this table words. A code outside this set is not printed; [whyClause] answers
  /// [whyUnknown] for it.
  static Set<String> get whyCodes => whyClauses.keys.toSet();

  static const String whyUnknownAr = 'ولم يقل القارئ السبب';
  static const String whyUnknownEn = 'the reader did not say why';

  /// The clause for [code] in the reader's language, never the code itself.
  static String whyClause(String localeName, String code) {
    final clause = whyClauses[code];
    if (clause == null) return localeName == 'ar' ? whyUnknownAr : whyUnknownEn;
    return clause[localeName] ?? clause['ar'] ?? (localeName == 'ar' ? whyUnknownAr : whyUnknownEn);
  }

  /// Every key this table words. A key outside this set is the host naming a case this build has not
  /// been taught, and [forNote] answers null for it rather than printing the token.
  static const Set<String> keys = {
    'OFFICE_NOTE_NATIVE',
    'OFFICE_NOTE_TEXT',
    'OFFICE_NOTE_TEXT_ASK',
    'OFFICE_NOTE_NO_EXTRACTOR',
    'OFFICE_NOTE_POLICY_REFUSES_TEXT',
    'OFFICE_NOTE_TEXT_NOT_APPROVED',
    'OFFICE_NOTE_NO_TEXT',
    'OFFICE_NOTE_CONVERTED',
    'OFFICE_NOTE_CONVERSION_FAILED',
  };

  /// The sentence for the key the host named, or null when this table has no sentence for it. The
  /// parameters it speaks are interpolated; a parameter the sentence does not use is simply ignored.
  static String? forNote(String localeName, String key, [Map<String, String> params = const {}]) {
    final ar = localeName == 'ar';
    final String template;
    switch (key) {
      case 'OFFICE_NOTE_NATIVE':
        return ar ? nativeAr : nativeEn;
      case 'OFFICE_NOTE_TEXT':
        return ar ? textAr : textEn;
      case 'OFFICE_NOTE_TEXT_ASK':
        return ar ? '$textAr $askAr' : '$textEn $askEn';
      case 'OFFICE_NOTE_NO_EXTRACTOR':
        template = ar ? noExtractorAr : noExtractorEn;
        break;
      case 'OFFICE_NOTE_POLICY_REFUSES_TEXT':
        template = ar ? policyRefusesAr : policyRefusesEn;
        break;
      case 'OFFICE_NOTE_TEXT_NOT_APPROVED':
        template = ar ? notApprovedAr : notApprovedEn;
        break;
      case 'OFFICE_NOTE_NO_TEXT':
        template = ar ? noTextAr : noTextEn;
        break;
      case 'OFFICE_NOTE_CONVERTED':
        return ar ? convertedAr : convertedEn;
      case 'OFFICE_NOTE_CONVERSION_FAILED':
        return ar ? conversionFailedAr : conversionFailedEn;
      default:
        return null;
    }
    var out = template;
    params.forEach((name, value) {
      // 8.53: {why} is a code, not a value to print. It is worded below, in the reader's language.
      if (name == 'why') return;
      out = out.replaceAll('{$name}', value);
    });
    out = out.replaceAll('{why}', whyClause(localeName, params['why'] ?? ''));
    return out;
  }

  /// The one place the order is decided, for every screen: the key the host named, then the route it
  /// named, then the host's own sentence. A missing key is not a licence to invent one, and an unknown
  /// route is not either - the fallback is always the host's own words.
  static String resolve(
    String localeName, {
    required String key,
    required Map<String, String> params,
    required String route,
    required bool? needsUserApproval,
    required String hostNote,
  }) {
    final fromKey = forNote(localeName, key, params);
    if (fromKey != null) return fromKey;
    final fromRoute = forRoute(localeName, route, needsUserApproval: needsUserApproval);
    if (fromRoute != null) return fromRoute;
    return hostNote;
  }

  /// The app's own sentence for the route the host named, or null when the host's own note is all
  /// the app has: an unknown or empty route, Route.Refused, or a TEXT route whose approval answer
  /// the host did not send.
  static String? forRoute(
    String localeName,
    String route, {
    bool? needsUserApproval,
  }) {
    final ar = localeName == 'ar';
    switch (route) {
      case 'NATIVE':
        return ar ? nativeAr : nativeEn;
      case 'TEXT':
        if (needsUserApproval == null) return null;
        final base = ar ? textAr : textEn;
        if (!needsUserApproval) return base;
        return '$base ${ar ? askAr : askEn}';
    }
    return null;
  }
}
