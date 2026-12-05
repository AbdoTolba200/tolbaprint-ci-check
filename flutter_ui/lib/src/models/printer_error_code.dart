/// The printer error codes this build can explain, with the Arabic copy for
/// each one (spec 52.4). Pure Dart: no Flutter, no bridge, no I/O, so the
/// matcher that reads this table can be proven by unit tests alone.
///
/// HOW TO ADD A CODE — this file is the only file to edit
///   1. Add one block to [kPrinterErrorCodes] below, under the maker it belongs
///      to. Copy an existing block and change the fields.
///   2. `code` is the code the printer shows. A trailing `*` means "any code
///      that starts with this", so `13.*` covers 13.0, 13.10 and 13.09.13.
///      Without the `*` the code has to match exactly.
///   3. `aliases` holds other spellings of the SAME code. A different code is a
///      new block, never an alias.
///   4. Fill `titleAr`, `explanationAr` and `nextStepAr` in Arabic. Do not leave
///      one empty. If you are not sure what a code means, leave it out of this
///      table: a guess here is shown to the user as a fact, and sending them to
///      fix the wrong thing is worse than saying the code is not recognised.
///      The tests in test/printer_error_match_test.dart check that every block
///      has all three strings, that they are Arabic, and that no two blocks
///      claim the same code.
///
/// Nothing here is fetched from the network and nothing is inferred at run
/// time. A code that is not in this table produces no explanation at all; see
/// printer_error_match.dart for the rule and the reason.
library;

/// One row of the table: a code (or a code family) and what it means.
class PrinterErrorCode {
  const PrinterErrorCode({
    required this.code,
    required this.vendor,
    required this.titleAr,
    required this.explanationAr,
    required this.nextStepAr,
    this.aliases = const <String>[],
  });

  /// The code as the printer prints it, or a family ending in `*`.
  final String code;

  /// The maker and product line the code belongs to, so the user can tell
  /// whether the explanation is about their printer.
  final String vendor;

  /// Short Arabic label, for a chip or a heading.
  final String titleAr;

  /// What the code means, in Arabic. States only what the maker's own code
  /// table says.
  final String explanationAr;

  /// The single next action for the user, in Arabic.
  final String nextStepAr;

  /// Other spellings of the same code.
  final List<String> aliases;

  /// [code] followed by [aliases] — every spelling that resolves to this row.
  List<String> get spellings => <String>[code, ...aliases];
}

/// Every code this build can explain. Scanned in order; exact codes are tried
/// before families (see printer_error_match.dart), so the order of rows here
/// does not change which row wins.
const List<PrinterErrorCode> kPrinterErrorCodes = <PrinterErrorCode>[
  // HP LaserJet. The 13/41/50/51/52 messages are the ones HP's own
  // control-panel error list defines for the LaserJet range; 49.x is HP's
  // firmware/service error family.
  PrinterErrorCode(
    code: '13.*',
    vendor: 'HP LaserJet',
    titleAr: 'انحشار ورق',
    explanationAr:
        'ورقة محشورة في مسار الورق. الجزء الذي بعد النقطة يشير إلى مكان الانحشار.',
    nextStepAr: 'افتح أغطية الطابعة وأزل الورقة المحشورة من مسار الورق كله.',
  ),
  PrinterErrorCode(
    code: '41.3',
    vendor: 'HP LaserJet',
    titleAr: 'حجم ورق غير متوقع',
    explanationAr: 'الورق الموجود في الدرج لا يطابق الحجم الذي طلبه ملف الطباعة.',
    nextStepAr:
        'حمّل الدرج بالحجم الذي يطلبه الملف، ثم اضغط زر المتابعة على الطابعة.',
  ),
  PrinterErrorCode(
    code: '50.*',
    vendor: 'HP LaserJet',
    titleAr: 'خطأ في وحدة التثبيت',
    explanationAr: 'عطل في وحدة التثبيت (Fuser) التي تصهر الحبر على الورق.',
    nextStepAr: 'أطفئ الطابعة، وانتظر عشر دقائق، ثم شغّلها من جديد.',
  ),
  PrinterErrorCode(
    code: '51.*',
    vendor: 'HP LaserJet',
    titleAr: 'خطأ في شعاع الليزر',
    explanationAr: 'انقطع كشف شعاع الليزر داخل وحدة المسح الضوئي.',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها من جديد؛ وإن تكرر الخطأ فوحدة الليزر تحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: '52.*',
    vendor: 'HP LaserJet',
    titleAr: 'خطأ في ماسح الليزر',
    explanationAr:
        'سرعة ماسح الليزر غير صحيحة، فلم يبدأ الماسح أو لم يدر بالسرعة المطلوبة.',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها من جديد؛ وإن تكرر الخطأ فوحدة الماسح تحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: '49.*',
    vendor: 'HP LaserJet',
    titleAr: 'خطأ في برنامج الطابعة الداخلي',
    explanationAr:
        'عطل في برنامج التشغيل الداخلي (Firmware)، وغالباً يسببه ملف طباعة تالف أُرسل إلى الطابعة.',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها، وأعد إرسال المهمة؛ وإن تكرر الخطأ فأرسل الملف بصيغة أخرى.',
  ),

  // Canon imageRUNNER / copier. E000–E004 are Canon's fixing-unit (fuser)
  // codes; Canon appends a four-digit suffix such as E000-0001, which the
  // family match covers.
  PrinterErrorCode(
    code: 'E000*',
    vendor: 'Canon imageRUNNER',
    titleAr: 'وحدة التثبيت لم تسخن',
    explanationAr:
        'لم تصل وحدة التثبيت (Fixing Unit) إلى درجة الحرارة المطلوبة عند التشغيل.',
    nextStepAr:
        'أطفئ الطابعة، وانتظر دقائق، ثم شغّلها من جديد؛ وإن عاد الكود فوحدة التثبيت تحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: 'E001*',
    vendor: 'Canon imageRUNNER',
    titleAr: 'حرارة وحدة التثبيت مرتفعة',
    explanationAr:
        'قرأ مستشعر الحرارة درجة أعلى من الحد الآمن، فأوقفت الطابعة نفسها لحماية الوحدة.',
    nextStepAr:
        'أطفئ الطابعة واتركها تبرد، ثم شغّلها؛ وإن عاد الكود فالمستشعر أو الوحدة تحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: 'E002*',
    vendor: 'Canon imageRUNNER',
    titleAr: 'حرارة وحدة التثبيت انخفضت',
    explanationAr:
        'سخنت وحدة التثبيت جزئياً ثم انخفضت حرارتها قبل أن تصل إلى المدى المطلوب.',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها من جديد؛ وإن عاد الكود فالسخان أو المستشعر يحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: 'E003*',
    vendor: 'Canon imageRUNNER',
    titleAr: 'حرارة وحدة التثبيت انخفضت بعد التسخين',
    explanationAr: 'وصلت وحدة التثبيت إلى الحرارة المطلوبة ثم انخفضت أثناء العمل.',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها من جديد؛ وإن عاد الكود فالسخان أو المستشعر يحتاج صيانة.',
  ),
  PrinterErrorCode(
    code: 'E004*',
    vendor: 'Canon imageRUNNER',
    titleAr: 'عطل في دائرة سخان وحدة التثبيت',
    explanationAr: 'فشل فحص دائرة السخان في وحدة التثبيت.',
    nextStepAr: 'أطفئ الطابعة واطلب صيانة وحدة التثبيت؛ لا تفتح الوحدة بنفسك.',
  ),

  // Ricoh. SC codes are Ricoh's service codes; SC541 is the fusing-unit one.
  PrinterErrorCode(
    code: 'SC541*',
    vendor: 'Ricoh',
    titleAr: 'عطل وحدة التثبيت',
    explanationAr: 'أبلغت الطابعة عن عطل في وحدة التثبيت (Fusing Unit).',
    nextStepAr:
        'أطفئ الطابعة ثم شغّلها من جديد؛ وإن عاد الكود فاتصل بالصيانة.',
  ),
];
