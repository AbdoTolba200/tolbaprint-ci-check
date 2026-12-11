import '../widgets/bidi_text.dart';

/// The document-identity codes the host can report, worded in the language on screen.
///
/// The host checks the file it rendered against the document it was asked for (DocumentIdentity.kt) and
/// reports a code when they differ. Three of the four codes are warnings: the job printed. One,
/// DOCUMENT_PAGES_MISSING, is a refusal and the send does not happen - its sentence says so, because a
/// person who sees it needs to know that nothing came out, not that something came out wrong.
///
/// These are not refusals of a setting, so they are not in kRefusalWording: that table's fallback tells a
/// person the printer did not accept a setting, which is false for a document that printed.
///
/// The Arabic below follows the convention of brain_strings.dart: Egyptian-friendly Modern Standard Arabic,
/// MARKED FOR NATIVE REVIEW. It is not final copy.
const bool kDocumentIdentityWordingNeedsNativeReview = true;

const Map<String, Map<String, String>> kDocumentIdentityWording = {
  // The refusal. The clause in [[ ]] is dropped when the host sent no counts, so a code without params
  // still says the true thing - nothing printed - instead of showing a hole where the numbers were.
  'DOCUMENT_PAGES_MISSING': {
    'ar': '[[جُهّزت {found} من {expected} صفحات. ]]لم تُطبع هذه المهمة.',
    'en': '[[{found} of {expected} pages were rendered. ]]This job did not print.',
  },
  'DOCUMENT_PAGE_SIZE_CHANGED': {
    'ar': '[[الصفحة {page} ]]طُبعت على ورق مختلف عن المقاس الذي طلبه المستند، وطُبعت المهمة على أي حال.',
    'en': '[[Page {page} ]]was rendered on different paper than the document asked for, and the job '
        'printed anyway.',
  },
  'DOCUMENT_BYTES_CHANGED': {
    'ar': 'الملف الذي أُرسل إلى الطابعة ليس الملف الذي جُهّز، وطُبعت المهمة على أي حال.',
    'en': 'The file that was sent is not the file that was rendered, and the job printed anyway.',
  },
  // Recorded by the inbound print-service gate when the framework did not say which pages the person
  // chose, so the app could not compare the file to the document at all. It had only the fallback
  // sentence; this says the same true thing as a sentence for a known code - the job printed, and the
  // app could not verify what was in it.
  'DOCUMENT_NOT_CHECKED': {
    'ar': 'لم يعرف التطبيق أي صفحات اختارها المستخدم، فلم يستطع التحقق مما طبعته هذه المهمة، وقد طُبعت.',
    'en': 'The app could not tell which pages were chosen, so it could not check what this job printed, '
        'and the job printed.',
  },
  // The one sentence that must never read as an all-clear. "It printed anyway" is the point: the app did
  // not confirm the document, and the paper is already spent.
  'DOCUMENT_UNREADABLE': {
    'ar': 'لم نتمكن من قراءة ملف PDF بما يكفي لعدّ صفحاته، وطُبعت المهمة على أي حال.',
    'en': 'This PDF could not be read well enough to count its pages, and it printed anyway.',
  },
};

/// What is said for a code this build has no words for. It says the app could not check the document, which
/// is true of every code in this family and claims nothing about whether the job printed - the row it sits on
/// already says what the job did. It never prints the code.
String documentIdentityFallback(String lang) => lang == 'en'
    ? 'The app could not check the document this job printed.'
    : 'لم يتمكن التطبيق من التحقق من المستند الذي طبعته هذه المهمة.';

/// True when [code] has wording in the table.
bool hasDocumentIdentityWording(String code) => kDocumentIdentityWording.containsKey(code);

/// The warning line for [code] in [lang] ('en' anything else reads as 'ar', like the rest of the app), or
/// null when [code] is not a code at all - an empty string, or a host sentence this build has no business
/// rewording.
///
/// A code with no entry here answers [documentIdentityFallback] rather than null, so a host that learned a
/// fifth outcome still puts a true sentence on the row instead of a token or a blank.
String? documentIdentityWarning(
  String lang,
  String code, {
  Map<String, String> params = const <String, String>{},
}) {
  final l = lang == 'en' ? 'en' : 'ar';
  final trimmed = code.trim();
  if (trimmed.isEmpty || !_keyShape.hasMatch(trimmed)) return null;
  final template = kDocumentIdentityWording[trimmed]?[l];
  if (template == null || template.isEmpty) return documentIdentityFallback(l);
  // Text inside [[ ]] is dropped when a param named inside it is absent: a host that sends the code without
  // its numbers still gets a sentence a person can read.
  final optional = RegExp(r'\[\[(.*?)\]\]', dotAll: true);
  final withOptionals = template.replaceAllMapped(optional, (match) {
    final inner = match.group(1)!;
    final needs = RegExp(r'\{(\w+)\}').allMatches(inner).map((m) => m.group(1)!);
    return needs.every((name) => (params[name] ?? '').isNotEmpty) ? inner : '';
  });
  return withOptionals.replaceAllMapped(RegExp(r'\{(\w+)\}'), (match) {
    final value = params[match.group(1)!] ?? '';
    // A number inside an Arabic line needs its own direction, or the digits paint on the wrong side of the
    // sentence. The same isolation the refusal table uses for host values.
    return value.isEmpty ? '' : isolateValue(value);
  }).trim();
}

final RegExp _keyShape = RegExp(r'^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*$');
