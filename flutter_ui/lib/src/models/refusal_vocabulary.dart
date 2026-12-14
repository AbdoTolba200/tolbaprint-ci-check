import '../widgets/bidi_text.dart';

/// Rows 50.85, 50.94, 50.95: the words for a refusal the host reports as a key plus params.
///
/// The host never sends a sentence. It sends a key (COPIES_ABOVE_MAX) and the values that sentence
/// needs (max: 9), and this table turns the pair into a sentence in the language on screen. One table
/// serves every screen that shows a refusal, so one key has one wording.
///
/// To add a key: add one entry to [kRefusalWording] with an `ar` and an `en` sentence. A `{name}`
/// takes the param of that name. Text inside `[[ ... ]]` is dropped when a param named inside it is
/// absent, so a host that sends the key without its params still gets a true sentence, not a hole.
/// tools/check-refusal-wording.py fails the build by key name when a key the host can emit has no
/// entry here, or an entry has no `ar` or no `en`.
///
/// The Arabic follows the convention of brain_strings.dart: Egyptian-friendly Modern Standard Arabic,
/// MARKED FOR NATIVE REVIEW. It is not final copy.
const bool kRefusalWordingNeedsNativeReview = true;

const Map<String, Map<String, String>> kRefusalWording = {
  // 51.69: a plan the host refused before sending. One key for the refusal rather than a table per finding
  // code: the sentence says the plan cannot be printed and names the codes the refusal already names, and
  // the per-finding wording is its own row. The [[ ]] clause drops when the refusal named no code.
  'PLAN_INCOMPATIBLE': {
    'ar': 'لا يمكن طباعة هذه الخطة[[ بسبب: {codes}]].',
    'en': 'This plan cannot be printed[[ because of: {codes}].',
  },
  // Row 50.97: the decision engine's five keys that used to be built by interpolation. A composed key
  // could not be worded here at all - this table is keyed by literal names, and the old keys arrived as
  // STATE_MEDIA-JAM and SUPPLY_LOW_K, which are not even the shape this table accepts. The engine now
  // sends the literal key plus the values its sentence speaks, and the frames below are the engine's own
  // sentences, so nothing a person reads changes.
  'PRINTER_REJECTED': {
    'ar': '{printer}: {reasonsAr}',
    'en': '{printer}: {reasonsEn}',
  },
  'STATE_BLOCKS_PRINTING': {
    'ar': 'حالة تمنع الطباعة الآن: {state}.',
    'en': 'A state that stops printing now: {state}.',
  },
  'CAPABILITY_TRUST': {
    'ar': 'ثقة القدرات من {source}[[، {noteAr}]]',
    'en': 'Capability confidence from {source}[[; {noteEn}]]',
  },
  'SUPPLY_UNKNOWN': {
    'ar': 'مستوى {channel} غير معلن من الطابعة.',
    'en': 'The {channel} level is not declared by the printer.',
  },
  'SUPPLY_LOW': {
    'ar': '{channel}: {level}% فقط. قد لا تكفي هذه المهمة.',
    'en': '{channel}: only {level}%. This job may not have enough.',
  },
  // Copies.
  'COPIES_AT_LEAST_ONE': {
    'ar': 'يجب أن يكون عدد النسخ نسخة واحدة على الأقل.',
    'en': 'Copies must be at least 1.',
  },
  'COPIES_BELOW_MIN': {
    'ar': 'عدد النسخ أقل مما تقبله الطابعة[[، وأقل عدد هو {min}]].',
    'en': 'That is fewer copies than the printer accepts[[; the least it takes is {min}]].',
  },
  'COPIES_ABOVE_MAX': {
    'ar': 'عدد النسخ أكبر مما تقبله الطابعة[[، وأقصى عدد هو {max}]].',
    'en': 'That is more copies than the printer accepts[[; the most it takes is {max}]].',
  },
  // Paper.
  'PAPER_SIZE_UNSUPPORTED': {
    'ar': 'الطابعة لا تقبل مقاس الورق المختار[[ ({paperSize})]].',
    'en': 'The printer does not accept the chosen paper size[[ ({paperSize})]].',
  },
  'PAPER_SOURCE_UNSUPPORTED': {
    'ar': 'لا يوجد في الطابعة درج الورق المختار[[ ({paperSource})]].',
    'en': 'The printer does not have the chosen paper tray[[ ({paperSource})]].',
  },
  'OUTPUT_BIN_UNSUPPORTED': {
    'ar': 'لا يوجد في الطابعة درج الإخراج المختار[[ ({outputBin})]].',
    'en': 'The printer does not have the chosen output tray[[ ({outputBin})]].',
  },
  'MEDIA_TYPE_UNSUPPORTED': {
    'ar': 'الطابعة لا تقبل نوع الورق المختار[[ ({mediaType})]].',
    'en': 'The printer does not accept the chosen paper type[[ ({mediaType})]].',
  },
  'ORIENTATION_UNKNOWN': {
    'ar': 'اتجاه الصفحة المختار[[ ({orientation})]] غير معروف للتطبيق.',
    'en': 'The app does not know the chosen page orientation[[ ({orientation})]].',
  },
  'BORDERLESS_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم الطباعة بلا حواف.',
    'en': 'The printer does not support borderless printing.',
  },
  'MARGIN_OUT_OF_RANGE': {
    'ar': 'الهامش المطلوب خارج المسموح[[ (من 0 إلى {maxMarginMm} مم)]].',
    'en': 'The requested margin is outside the allowed range[[ (0 to {maxMarginMm} mm)]].',
  },
  // Colour, sides, quality.
  'COLOR_MODE_UNKNOWN': {
    'ar': 'وضع الألوان المختار[[ ({colorMode})]] غير معروف للتطبيق.',
    'en': 'The app does not know the chosen colour mode[[ ({colorMode})]].',
  },
  'COLOR_MODE_UNSUPPORTED': {
    'ar': 'الطابعة لا تطبع بوضع الألوان المختار[[ ({colorMode})]].',
    'en': 'The printer cannot print in the chosen colour mode[[ ({colorMode})]].',
  },
  'DUPLEX_UNKNOWN': {
    'ar': 'خيار الطباعة على الوجهين المختار[[ ({duplex})]] غير معروف للتطبيق.',
    'en': 'The app does not know the chosen two-sided option[[ ({duplex})]].',
  },
  // One entry for both lanes that name it: the settings check sends `duplex`, the submit refusal
  // sends no params at all, and without params the sentence is still true for both.
  'DUPLEX_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم الطباعة على الوجهين[[ بالخيار المختار ({duplex})]].',
    'en': 'The printer does not support two-sided printing[[ with the chosen option ({duplex})]].',
  },
  'DUPLEX_EDGE_UNKNOWN': {
    'ar': 'حافة القلب المختارة[[ ({duplexEdge})]] غير معروفة للتطبيق.',
    'en': 'The app does not know the chosen binding edge[[ ({duplexEdge})]].',
  },
  'DUPLEX_EDGE_WITHOUT_DUPLEX': {
    'ar': 'اخترت حافة للقلب دون اختيار الطباعة على الوجهين.',
    'en': 'A binding edge is set but two-sided printing is not.',
  },
  'QUALITY_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم جودة الطباعة المختارة[[ ({quality})]].',
    'en': 'The printer does not support the chosen print quality[[ ({quality})]].',
  },
  'RESOLUTION_MALFORMED': {
    'ar': 'صيغة الدقة المطلوبة[[ ({resolution})]] غير مفهومة.',
    'en': 'The requested resolution[[ ({resolution})]] is not in a form the app can read.',
  },
  'RESOLUTION_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم الدقة المختارة[[ ({resolution})]].',
    'en': 'The printer does not support the chosen resolution[[ ({resolution})]].',
  },
  'FINISHING_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم خيار التشطيب المختار[[ ({finishing})]].',
    'en': 'The printer does not support the chosen finishing option[[ ({finishing})]].',
  },
  // Scale and layout.
  'CUSTOM_SCALE_PERCENT_REFUSED': {
    'ar': 'الطابعة لا تدعم نسبة تكبير مخصصة[[ ({percent}%)]]. استخدم الحجم الأصلي (100%).',
    'en': 'The printer does not support a custom scale[[ ({percent}%)]]. Use actual size (100%).',
  },
  'SCALING_MODE_UNSUPPORTED': {
    'ar': 'الطابعة لم تعلن أنها تدعم وضع التحجيم المختار[[ ({scaling})]].',
    'en': 'The printer did not report support for the chosen scaling mode[[ ({scaling})]].',
  },
  // The same refusal as above, as the print path states it. One wording, two keys: the print path
  // names the mode `mode`, the settings check names it `scaling`.
  'SCALING_UNSUPPORTED': {
    'ar': 'التحجيم المطلوب[[ ({mode})]] غير مدعوم في هذه الطابعة.',
    'en': 'The requested scaling[[ ({mode})]] is not supported on this printer.',
  },
  'PAGES_PER_SHEET_UNSUPPORTED': {
    'ar': 'الطابعة لا تدعم هذا العدد من الصفحات في الورقة الواحدة[[ ({pagesPerSheet})]].',
    'en': 'The printer does not support that many pages per sheet[[ ({pagesPerSheet})]].',
  },
  // Page range.
  'PAGE_RANGE_EMPTY_PART': {
    'ar': 'في نطاق الصفحات جزء فارغ[[: {range}]].',
    'en': 'The page range has an empty part[[: {range}]].',
  },
  'PAGE_RANGE_NOT_A_NUMBER': {
    'ar': 'في نطاق الصفحات جزء ليس رقم صفحة[[: {part}]].',
    'en': 'The page range has a part that is not a number[[: {part}]].',
  },
  'PAGE_RANGE_BELOW_ONE': {
    'ar': 'أرقام الصفحات تبدأ من 1[[، و{part} أقل من ذلك]].',
    'en': 'Page numbers start at 1[[, and {part} is lower]].',
  },
  'PAGE_RANGE_MALFORMED': {
    'ar': 'صيغة نطاق الصفحات غير صحيحة[[ عند {part}]].',
    'en': 'The page range is not written correctly[[ at {part}]].',
  },
  'PAGE_RANGE_ENDS_BEFORE_START': {
    'ar': 'نهاية نطاق الصفحات قبل بدايته[[ في {part}]].',
    'en': 'A page range ends before it starts[[ at {part}]].',
  },
  'PAGE_RANGE_NOT_ASCENDING': {
    'ar': 'يجب أن تأتي نطاقات الصفحات مرتبة تصاعديا[[ ({part} يرجع إلى الوراء)]].',
    'en': 'Page ranges must go in increasing order[[ ({part} goes back)]].',
  },
  'PAGE_RANGE_BEYOND_DOCUMENT': {
    'ar': 'رقم الصفحة[[ {page}]] أكبر من عدد صفحات المستند[[ ({pageCount})]].',
    'en': 'Page[[ {page}]] is past the end of the document[[ ({pageCount} pages)]].',
  },
  // Presets.
  'PRESET_NOT_SAVED': {
    'ar': 'لا يوجد إعداد مخصص محفوظ لهذه الطابعة.',
    'en': 'There is no saved custom preset for this printer.',
  },
  // 50.95: the host used to throw this refusal as an Arabic sentence, so it could only ever speak Arabic.
  'PRESET_NAME_EMPTY': {
    'ar': 'لا يمكن حفظ إعداد باسم فارغ.',
    'en': 'A preset cannot be saved with an empty name.',
  },
  'PRESET_CAPABILITIES_CHANGED': {
    'ar': 'تغيرت إمكانيات الطابعة منذ حفظ هذا الإعداد.',
    'en': 'The printer\'s capabilities changed since this preset was saved.',
  },
  'PRESET_MISSING_PAPER_SOURCE': {
    'ar': 'الإعداد المحفوظ ناقص: لا يحمل درج الورق.',
    'en': 'The saved preset is incomplete: it has no paper tray.',
  },
  'PRESET_MISSING_PAPER_SIZE': {
    'ar': 'الإعداد المحفوظ ناقص: لا يحمل مقاس الورق.',
    'en': 'The saved preset is incomplete: it has no paper size.',
  },
  'PRESET_MISSING_COLOR_MODE': {
    'ar': 'الإعداد المحفوظ ناقص: لا يحمل وضع الألوان.',
    'en': 'The saved preset is incomplete: it has no colour mode.',
  },
  'PRESET_MISSING_DUPLEX_MODE': {
    'ar': 'الإعداد المحفوظ ناقص: لا يحمل خيار الوجهين.',
    'en': 'The saved preset is incomplete: it has no two-sided option.',
  },
  // Why a saved preset was changed to fit the printer (shown after "from to").
  'PRESET_ADJUSTED_PAPER_SIZE': {
    'ar': 'الطابعة لا تقبل المقاس المحفوظ',
    'en': 'the printer does not accept the saved paper size',
  },
  'PRESET_ADJUSTED_PAPER_SOURCE': {
    'ar': 'لا يوجد في الطابعة درج الورق المحفوظ',
    'en': 'the printer does not have the saved paper tray',
  },
  'PRESET_ADJUSTED_TO_MONO': {
    'ar': 'الطابعة لا تطبع بالألوان',
    'en': 'the printer does not print in colour',
  },
  'PRESET_ADJUSTED_TO_SIMPLEX': {
    'ar': 'الطابعة لا تطبع على الوجهين',
    'en': 'the printer does not print two-sided',
  },
  // The submit refusal (SubmitRefusalVocabulary): the codes a refused send carries. The host sends
  // these params in camel with a capital first letter (MediaSize, MaxCopies). This table keys them in
  // lowercase, so until the host is renamed a value goes missing and the sentence reads short and true
  // rather than with a hole in it.
  'MEDIA_SIZE_UNSUPPORTED': {
    'ar': 'الطابعة لا تطبع على المقاس المطلوب[[ ({mediaSize})]][[؛ تقبل: {supportedMediaSizes}]].',
    'en': 'The printer cannot print on the requested paper size[[ ({mediaSize})]][[; it takes: {supportedMediaSizes}]].',
  },
  'TRAY_UNKNOWN': {
    'ar': 'الطابعة لا تعرف الدرج المطلوب[[ ({tray})]][[؛ الدرجات التي ذكرتها: {supportedTrays}]].',
    'en': 'The printer does not know the requested tray[[ ({tray})]][[; the trays it reported: {supportedTrays}]].',
  },
  'COLOUR_UNSUPPORTED': {
    'ar': 'الطابعة لا تطبع بالألوان.',
    'en': 'The printer cannot print in colour.',
  },
  'COPIES_ABOVE_LIMIT': {
    'ar': 'عدد النسخ أكبر من الحد الذي تقبله الطابعة[[ ({requested})]][[؛ الحد {max}]].',
    'en': 'That is more copies than the printer allows[[ ({requested})]][[; the limit is {max}]].',
  },
  'COLOUR_CONTENT_TO_MONO': {
    'ar': 'المستند فيه صفحات ملونة[[ ({colourPages})]] وستطبع بالأبيض والأسود.',
    'en': 'The document has colour pages[[ ({colourPages})]] and will print in black and white.',
  },
  'FILE_SIZE_DIFFERS_FROM_PAPER': {
    'ar': 'مقاس المستند يختلف عن مقاس الورق المختار[[ ({filePageSizes})]][[ مقابل {paperSize}]].',
    'en': 'The document is a different size from the chosen paper[[ ({filePageSizes})]][[ against {paperSize}]].',
  },
  // The screen's own refusal, composed in Dart: a draft value the printer's own list does not offer.
  // tools/check-refusal-wording.py counts it as a Dart-only key, so it is listed there on purpose.
  // The setting's name sits inside an optional clause, because refusalFieldName renders an unknown
  // field as nothing: inline, an unknown setting read "The chosen  is not one this printer offers",
  // two spaces where a name should be. Wrapped, the same case reads "The chosen value is not one
  // this printer offers", which is a sentence, and a known setting is still named.
  'SETUP_VALUE_NOT_OFFERED': {
    'ar': 'القيمة المختارة[[ لـ{field}]] غير متاحة في هذه الطابعة[[ ({value})]].',
    'en': 'The chosen value[[ for {field}]] is not one this printer offers[[ ({value})]].',
  },
  // 50.85: the host's own refusals, keys the app can word instead of sentences it cannot.
  'ROTATION_NOT_A_QUARTER_TURN': {
    'ar': 'زاوية التدوير يجب أن تكون ربع دورة كاملة.',
    'en': 'The page rotation must be a quarter turn.',
  },
  // C2: the submit door's page-range refusal. It names the page that was asked for and the pages the
  // document has, so the person reads why rather than that the app could not confirm the job was sent.
  'PAGE_RANGE_OUT_OF_DOCUMENT': {
    'ar': 'طلب النطاق الصفحة {requested}، والمستند فيه {pages} صفحات.',
    'en': 'The range asks for page {requested}, and the document has {pages} pages.',
  },
  // C3: the same door, two facts the parse can come back with and no sentence of its own. The first is
  // not the person's mistake - the app never read the page count - and it must not read as one.
  'PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN': {
    'ar': 'عدد صفحات هذا المستند غير معروف، فتعذّر تحديد الصفحات المطلوب طباعتها.',
    'en': 'The page count of this document is not known, so the pages to print could not be worked out.',
  },
  'PAGE_RANGE_NAMES_NO_PAGE': {
    'ar': 'النطاق لا يسمّي أي صفحة من هذا المستند، وفيه {pages} صفحات.',
    'en': 'The range names no page of this document, which has {pages} pages.',
  },
  // The two the parse could not word before: a range it cannot read, and a part of it that is not a number.
  'PAGE_RANGE_FORMAT_INVALID': {
    'ar': 'تعذّر قراءة النطاق. اكتب الصفحات مثل 1-3 أو 1,4,7.',
    'en': 'The range could not be read. Write pages like 1-3 or 1,4,7.',
  },
  'PAGE_RANGE_PAGE_NOT_A_NUMBER': {
    'ar': 'في النطاق جزء ليس رقم صفحة: {value}.',
    'en': 'The range has a part that is not a page number: {value}.',
  },
  'SOURCE_FORMAT_NOT_CONVERTIBLE': {
    'ar': 'تعذّر تحويل هذا الملف على هذا الجهاز.',
    'en': 'This file could not be converted on this device.',
  },
  'SCAN_RESULTS_NOT_SHOWN': {
    'ar': 'تعذّر عرض نتائج الفحص.',
    'en': 'The scan results could not be shown.',
  },
  'IMPORT_FILE_UNREADABLE': {
    'ar': 'تعذّر قراءة الملف.',
    'en': 'The file could not be read.',
  },
  'DISCOVERY_NEEDS_LOCATION_SERVICES': {
    'ar': 'اكتشاف الواي فاي المباشر يتطلب تفعيل خدمات الموقع في الجهاز.',
    'en': 'Wi-Fi Direct discovery needs location services turned on.',
  },
  'DISCOVERY_NEEDS_BLUETOOTH': {
    'ar': 'اكتشاف البلوتوث مفعّل لكن البلوتوث مغلق. قم بتشغيله ثم أعد المحاولة.',
    'en': 'Bluetooth discovery is on but Bluetooth is off. Turn it on and scan again.',
  },
  'DISCOVERY_NEEDS_PERMISSIONS': {
    'ar': 'بعض أذونات الاكتشاف ما زالت مرفوضة.',
    'en': 'Some discovery permissions are still denied.',
  },
  // 50.85's ninth site: the extractor's own failure codes. They travelled beside its Arabic log
  // sentence and no screen could word them; the adapter now carries the code, not the sentence.
  'EMPTY_FILE': {
    'ar': 'الملف فارغ.',
    'en': 'The file is empty.',
  },
  'DOCX_CONTAINER_UNREADABLE': {
    'ar': 'تعذّر فتح ملف Word.',
    'en': 'The Word file could not be opened.',
  },
  'DOCX_NO_DOCUMENT_XML': {
    'ar': 'ملف Word هذا لا يحتوي على مستند.',
    'en': 'This Word file holds no document.',
  },
  'DOCX_BODY_UNREADABLE': {
    'ar': 'تعذّرت قراءة محتوى ملف Word.',
    'en': 'The content of the Word file could not be read.',
  },
  'DOCX_NO_PRINTABLE_TEXT': {
    'ar': 'لا يوجد نص قابل للطباعة في ملف Word.',
    'en': 'There is no printable text in the Word file.',
  },
  'WORD_TEXT_UNREADABLE': {
    'ar': 'نص هذا الملف من نوع Word غير مدعوم.',
    'en': 'This Word file is a kind whose text the app does not read.',
  },
  'SHEET_NO_TEXT': {
    'ar': 'لا يوجد نص في هذا الجدول.',
    'en': 'There is no text in this sheet.',
  },
  'SLIDES_NO_TEXT': {
    'ar': 'لا يوجد نص في هذا العرض.',
    'en': 'There is no text in this deck.',
  },
  'OPENDOCUMENT_NO_TEXT': {
    'ar': 'لا يوجد نص في هذا المستند.',
    'en': 'There is no text in this document.',
  },
  'EPUB_NO_TEXT': {
    'ar': 'لا يوجد نص مقروء في هذا الكتاب.',
    'en': 'There is no readable text in this book.',
  },
  'RTF_NO_TEXT': {
    'ar': 'لا يوجد نص في هذا الملف.',
    'en': 'There is no text in this file.',
  },
  'PAGE_NO_TEXT': {
    'ar': 'لا يوجد نص في هذه الصفحة.',
    'en': 'There is no text on this page.',
  },
  'SVG_NO_TEXT': {
    'ar': 'لا يوجد نص في هذا الرسم.',
    'en': 'There is no text in this drawing.',
  },
  'ARCHIVE_EMPTY': {
    'ar': 'هذا الملف المضغوط فارغ.',
    'en': 'This archive is empty.',
  },
  'NO_PRINTABLE_TEXT': {
    'ar': 'لا يوجد نص قابل للطباعة في هذا الملف.',
    'en': 'There is no printable text in this file.',
  },
  'PDF_TEXT_UNAVAILABLE': {
    'ar': 'لا يمكن قراءة نص هذا الـ PDF على هذا الجهاز.',
    'en': 'The text of this PDF cannot be read on this device.',
  },
  'IMAGE_TEXT_UNAVAILABLE': {
    'ar': 'لا يمكن قراءة نص هذه الصورة على هذا الجهاز.',
    'en': 'The text of this image cannot be read on this device.',
  },
  'SOURCE_UNREADABLE': {
    'ar': 'تعذّر فتح ملف المصدر.',
    'en': 'The source file could not be opened.',
  },
  'SOURCE_TOO_LARGE_FOR_TEXT': {
    'ar': 'الملف أكبر من أن يُقرأ نصه على هذا الجهاز.',
    'en': 'The file is too large to read its text on this device.',
  },
  // The bridge already sent these eight as keys, and the table had no words for any of them, so a
  // person saw the fallback line instead. Same class, same patch.
  'PRINTER_NOT_FOUND': {
    'ar': 'الطابعة لم تعد في القائمة.',
    'en': 'The printer is no longer in the list.',
  },
  'JOB_NOT_FOUND': {
    'ar': 'المهمة لم تعد في القائمة.',
    'en': 'The job is no longer in the list.',
  },
  'PRINTER_SAVE_FAILED': {
    'ar': 'تعذّر حفظ الطابعة.',
    'en': 'The printer could not be saved.',
  },
  'IMPORT_ALREADY_IN_PROGRESS': {
    'ar': 'هناك استيراد قيد التنفيذ.',
    'en': 'An import is already running.',
  },
  'IMPORT_READ_FAILED': {
    'ar': 'تعذّرت قراءة الملف للاستيراد.',
    'en': 'The file could not be read for the import.',
  },
  'IMPORT_READ_TIMEOUT': {
    'ar': 'استغرق قراءة الملف وقتًا أطول من المسموح.',
    'en': 'Reading the file took longer than allowed.',
  },
  'UNKNOWN_EXPORT_KIND': {
    'ar': 'نوع التصدير غير معروف.',
    'en': 'That export type is not known.',
  },
  'UNKNOWN_IMPORT_KIND': {
    'ar': 'نوع الاستيراد غير معروف.',
    'en': 'That import type is not known.',
  },
};

/// The screen's own refusal key: a draft value the printer's own option list does not offer.
/// Composed in Dart, never sent by the host.
const String kSetupValueNotOfferedKey = 'SETUP_VALUE_NOT_OFFERED';

/// The words for a setting's machine name, for the sentences that name the setting itself. A field
/// the host names and this map does not know is left as the host wrote it.
const Map<String, Map<String, String>> kRefusalFieldNames = {
  'paperSize': {'ar': 'مقاس الورق', 'en': 'paper size'},
  'paperSource': {'ar': 'درج الورق', 'en': 'paper tray'},
  'inputTray': {'ar': 'درج الورق', 'en': 'paper tray'},
  'outputBin': {'ar': 'درج الإخراج', 'en': 'output tray'},
  'mediaType': {'ar': 'نوع الورق', 'en': 'paper type'},
  'quality': {'ar': 'جودة الطباعة', 'en': 'print quality'},
  'colorMode': {'ar': 'وضع الألوان', 'en': 'colour mode'},
  'duplex': {'ar': 'الطباعة على الوجهين', 'en': 'two-sided option'},
  'duplexMode': {'ar': 'الطباعة على الوجهين', 'en': 'two-sided option'},
  'duplexEdge': {'ar': 'حافة القلب', 'en': 'binding edge'},
  'orientation': {'ar': 'اتجاه الصفحة', 'en': 'page orientation'},
  'copies': {'ar': 'عدد النسخ', 'en': 'number of copies'},
  'scaling': {'ar': 'التحجيم', 'en': 'scaling'},
  'pagesPerSheet': {'ar': 'الصفحات في الورقة', 'en': 'pages per sheet'},
  'resolution': {'ar': 'الدقة', 'en': 'resolution'},
  'margins': {'ar': 'الهوامش', 'en': 'margins'},
  'borderless': {'ar': 'الطباعة بلا حواف', 'en': 'borderless printing'},
  'finishing': {'ar': 'التشطيب', 'en': 'finishing'},
  'preset': {'ar': 'الإعداد المحفوظ', 'en': 'saved preset'},
  // The one field print_field_names.dart carried that this table did not have. One table, not two:
  // the rest of that file's list is already here, and it stays in this table's own wording -
  // lowercase English, because every one of these reads after a colon and not as a heading.
  'pageRange': {'ar': 'نطاق الصفحات', 'en': 'page range'},
};

/// The words for one setting's machine name, or an EMPTY string when this build has no words for it.
///
/// Empty, not the identifier: a person reading "paperSize: COPIES_ABOVE_MAX" is reading the app's
/// internals, and an unknown field printed raw looks like a bug in the app rather than a refusal
/// from the printer. An empty label costs the setting's name and nothing else - the sentence still
/// says what was refused - so an unknown field is silent and a known one is worded.
///
/// The machine form is still available where it belongs: [RefusalItem.toString] keeps
/// `field: key` for logs and tests, which is the only place an identifier should be read.
String refusalFieldName(String lang, String field) =>
    kRefusalFieldNames[field]?[lang == 'en' ? 'en' : 'ar'] ?? '';

/// One refusal as the host sent it: the setting it is about, the key, and the values for its sentence.
class RefusalItem {
  const RefusalItem({required this.field, required this.key, this.params = const <String, String>{}});
  final String field;
  final String key;
  final Map<String, String> params;

  /// The machine form, for logs and tests. It is never shown to a person.
  @override
  String toString() => field.isEmpty ? key : '$field: $key';
}

/// Params as the host sends them, read into strings. Anything that is not a map is "no params".
Map<String, String> refusalParamsOf(Object? raw) => raw is Map
    ? {for (final e in raw.entries) if (e.value != null) '${e.key}': '${e.value}'}
    : const <String, String>{};

final RegExp _keyShape = RegExp(r'^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*$');
final RegExp _leadingKey = RegExp(r'^([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*)(?=$|[\s:.,;])');

/// True when [key] has wording in the table.
bool hasRefusalWording(String key) => kRefusalWording.containsKey(key);

/// The leading key of a host message that is a key, or a key followed by a legacy sentence
/// ("SCALING_UNSUPPORTED: the printer did not ..."). Null for any other text.
String? refusalKeyIn(String message) => _leadingKey.firstMatch(message.trim())?.group(1);

/// What is said when the host names a refusal this build has no words for. It says that a setting was
/// not accepted, in the app's language. It never prints the key or the host's text.
String refusalFallback(String lang) =>
    lang == 'en' ? 'The printer did not accept one of the job settings.' : 'الطابعة لم تقبل أحد إعدادات المهمة.';

/// The sentence for one refusal, in [lang] ('ar' or 'en'; anything else reads as 'ar', like the rest of
/// the app).
///
/// A key in the table becomes its sentence. A key this build has no words for becomes
/// [refusalFallback], so a raw token such as COPIES_ABOVE_MAX never reaches a person. Text that is not
/// a key at all - a host that predates keys sending its own sentence - is shown as it was sent, because
/// dropping it would lose the reason and inventing wording would change what the host said.
String refusalText(String lang, String key, {Map<String, String> params = const <String, String>{}}) {
  final l = lang == 'en' ? 'en' : 'ar';
  if (!_keyShape.hasMatch(key)) return key.trim();
  final template = kRefusalWording[key]?[l] ?? '';
  if (template.isEmpty) return refusalFallback(l);
  // What a placeholder becomes. `{field}` is a setting's machine name, so it is worded and may come
  // out empty; every other placeholder is a value the host reported and goes in as one isolated run.
  String rendered(String name) {
    final raw = params[name] ?? '';
    if (raw.isEmpty) return '';
    return name == 'field' ? refusalFieldName(l, raw) : isolateValue(raw);
  }

  final optional = RegExp(r'\[\[(.*?)\]\]', dotAll: true);
  // An optional clause is kept only when every placeholder in it renders to something. The test has
  // to read the RENDERED value, not the raw parameter: a field the host named but this build has no
  // words for arrives as a non-empty parameter and renders as nothing, so a group guarded on the
  // parameter stayed in the sentence and left "The chosen value for  is not one this printer
  // offers" - the double space the clause was added to remove.
  final withOptionals = template.replaceAllMapped(optional, (m) {
    final inner = m.group(1)!;
    final needs = RegExp(r'\{(\w+)\}').allMatches(inner).map((x) => x.group(1)!);
    return needs.every((n) => rendered(n).isNotEmpty) ? inner : '';
  });
  return withOptionals.replaceAllMapped(RegExp(r'\{(\w+)\}'), (m) => rendered(m.group(1)!));
}

/// The sentences for [items], one after another, as a person reads them.
String refusalSentences(String lang, Iterable<RefusalItem> items) =>
    items.map((i) => refusalText(lang, i.key, params: i.params)).join(' ');
