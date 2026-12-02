import '../dialect/arabic_dialect.dart';
import '../dialect/guide_dialects.dart';
import 'guide_strings_more.dart';

/// Text for the troubleshooting guides. Kept in its own file, away from the
/// ARB files, so it can be reviewed alone.
///
/// The Arabic is Egyptian-friendly everyday Arabic and is MARKED FOR NATIVE
/// REVIEW: do not treat it as final copy.
const bool kGuideStringsNeedNativeReview = true;

/// Buttons and labels of the guide screen. They never take a dialect: the
/// same buttons show whatever wording the user prefers for sentences.
const Set<String> kGuideControlKeys = <String>{
  'guide.open',
  'guide.next',
  'guide.back',
  'guide.done',
  'guide.step',
  'guide.of',
  'guide.check.yes',
  'guide.check.no',
  'guide.check.title',
  'guide.warn',
  'guide.fb.title',
};

String gs(String languageCode, String key) {
  final entry = _guideStrings[key] ?? kGuideStringsMore[key];
  if (entry == null) return '';
  if (languageCode == 'ar' && !kGuideControlKeys.contains(key)) {
    final d = DialectState.effective;
    if (d != ArabicDialect.cairene) {
      final v = (d == ArabicDialect.alexandrian
          ? kGuideAlexandrian
          : kGuideSaidi)[key];
      if (v != null) return v;
    }
  }
  return entry[languageCode == 'ar' ? 'ar' : 'en'] ?? entry['en'] ?? '';
}

/// Every key defined below, for the parity test.
Iterable<String> get guideStringKeys =>
    <String>[..._guideStrings.keys, ...kGuideStringsMore.keys];

const Map<String, Map<String, String>> _guideStrings = {
  'guide.open': {'en': 'Step-by-step help', 'ar': 'اتبع الخطوات'},
  'guide.next': {'en': 'Next', 'ar': 'التالي'},
  'guide.back': {'en': 'Back', 'ar': 'السابق'},
  'guide.done': {'en': 'Done', 'ar': 'خلصت'},
  'guide.step': {'en': 'Step', 'ar': 'الخطوة'},
  'guide.of': {'en': 'of', 'ar': 'من'},

  'guide.jam.title': {'en': 'Fix a paper jam', 'ar': 'إصلاح الورقة المحشورة'},
  'guide.jam.s1': {
    'en':
        'Turn the printer off and unplug it. You should see the lights go out.',
    'ar': 'اطفي الطابعة وافصلها من الكهربا. المفروض الأنوار كلها تطفي.',
  },
  'guide.jam.s2': {
    'en':
        'Open the cover or the back door of the printer. You should see the paper through the opening.',
    'ar': 'افتح الغطا أو الباب الخلفي للطابعة. الورقة المفروض تبان من الفتحة.',
  },
  'guide.jam.s3': {
    'en':
        'Hold the stuck paper with both hands and pull it out slowly and straight. Keep going until the whole sheet is out.',
    'ar':
        'امسك الورقة المحشورة بإيديك الاتنين واسحبها براحة وعلى استقامتها. اسحب لحد ما الورقة تطلع كاملة.',
  },
  'guide.jam.s4': {
    'en': 'Look inside for torn pieces. If you find small scraps, take them all out.',
    'ar': 'بص جوه الطابعة وشوف لو فيه قصاصات ورق مقطوعة. لو لقيت، شيلها كلها.',
  },
  'guide.jam.s5': {
    'en': 'Close the cover, plug the printer in, turn it on, and print again.',
    'ar': 'اقفل الغطا ووصّل الطابعة وشغّلها وجرب تطبع تاني.',
  },
};
