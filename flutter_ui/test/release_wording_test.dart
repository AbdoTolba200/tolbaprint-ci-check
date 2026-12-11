import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/release_words.dart';

/// Row 51.72: the release description arrives as a reason key and the screen words it.
///
/// The two assertions that matter are here and not in a rendering test: every key has both languages, and a key
/// this build knows wins over whatever sentence the host sent. The second one is what stops English prose creeping
/// back onto an Arabic screen, which is the defect this table exists to end.
void main() {
  const keys = <String>[
    'RELEASE_NO_HELD_RELEASE_SUPPORT',
    'RELEASE_NEEDS_FIELDS',
    'RELEASE_PIN_UNSTATED',
    'RELEASE_PRINTER_SAYS_NO_HOLD',
    'RELEASE_WILL_HOLD',
    'RELEASE_NOT_HELD',
  ];

  test('every reason key the host can send has a sentence in both languages', () {
    for (final key in keys) {
      final row = kReleaseWording[key];
      expect(row, isNotNull, reason: 'no row for $key');
      expect((row!['ar'] ?? '').trim(), isNotEmpty, reason: 'no Arabic for $key');
      expect((row['en'] ?? '').trim(), isNotEmpty, reason: 'no English for $key');
    }
    expect(kReleaseWording.length, keys.length,
        reason: 'a row here that the host cannot send is a sentence nobody can reach');
  });

  test('the third answer is worded in each language, and differently', () {
    final ar = releaseWording('ar', 'RELEASE_PIN_UNSTATED');
    final en = releaseWording('en', 'RELEASE_PIN_UNSTATED');
    expect(ar, isNotNull);
    expect(en, isNotNull);
    expect(ar, isNot(equals(en)));
    // It says the two things the row is about: the app cannot say, and nothing was sent.
    expect(ar, contains('لم'));
    expect(en!.toLowerCase(), contains('did not say'));
  });

  test('a known key wins over the host sentence', () {
    // The host sending prose must not put it on the screen when this build can word the key itself.
    final rendered = releaseText(
      'ar',
      'RELEASE_NOT_HELD',
      hostMessage: 'Not held at the printer: it prints when the send is accepted.',
    );
    expect(rendered, kReleaseWording['RELEASE_NOT_HELD']!['ar']);
  });

  test('an unknown key falls back to the host sentence, then to a line that is not a token', () {
    expect(releaseText('ar', 'RELEASE_SOMETHING_NEW', hostMessage: 'جملة من المضيف'),
        'جملة من المضيف');
    final bare = releaseText('en', 'RELEASE_SOMETHING_NEW');
    expect(bare, isNotEmpty);
    expect(bare, isNot(contains('RELEASE_')));
  });

  test('the fields the host names are worded, and an unknown field keeps its own name', () {
    expect(releaseText('ar', 'RELEASE_NEEDS_FIELDS', fields: const ['PIN']),
        'المطلوب: رمز المهمة');
    expect(releaseText('en', 'RELEASE_NEEDS_FIELDS', fields: const ['PIN', 'ACCOUNT_ID']),
        'Needs: PIN, Account ID');
    expect(releaseText('en', 'RELEASE_NEEDS_FIELDS', fields: const ['SOMETHING_NEW']),
        'Needs: SOMETHING_NEW');
  });

  test('the Arabic is marked for native review, like the rest of the app', () {
    expect(kReleaseWordingNeedsNativeReview, isTrue);
  });
}
