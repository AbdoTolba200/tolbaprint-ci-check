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
///  * Route.Refused is not worded here at all. Its sentence is built per case from the format label
///    and the policy, so only the host can say it until it sends the case as data. The card keeps the
///    host's own words there, in Arabic, which is the honest ceiling of this patch.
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
