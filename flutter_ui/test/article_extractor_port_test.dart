// Port of the Kotlin ArticleExtractorTests cases that the Dart extractor and
// fetcher can actually carry. Each case names the Kotlin assertion it replaces,
// so deleting the Kotlin file and its suite does not quietly drop coverage.
//
// Cases the Dart model cannot express are NOT here on purpose: images only when
// asked (the Dart extractor has no images), ReaderLayout validity (no layout
// model), and the page-count estimate (no estimator). The paywall-length rule
// is also absent because the two implementations disagree about it: Kotlin
// accepted a long article that carries a paywall class, Dart refuses any page
// carrying a protection marker whatever its length. That difference is
// deliberate - a silently truncated article is the worse failure on paper - and
// the Dart rule is already pinned by the existing suite's "paywalled fixture has
// enough text that only the refusal stops it" case.
//
// State: run, green (11/11) on the Flutter 3.47.7 toolchain, analyzer clean.

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_extractor.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';

const String _long =
    'هذه فقرة طويلة من المقال تحتوي على نص حقيقي يكفي ليكون محتوى مقروءًا للقارئ في الصفحة. '
    'هذه فقرة طويلة من المقال تحتوي على نص حقيقي يكفي ليكون محتوى مقروءًا للقارئ في الصفحة. '
    'هذه فقرة طويلة من المقال تحتوي على نص حقيقي يكفي ليكون محتوى مقروءًا للقارئ في الصفحة. ';

/// Two more paragraphs, deliberately DIFFERENT text from [_long] and from each
/// other. The extractor drops repeated identical paragraphs, so three copies of
/// one sentence collapse to one and the page falls under [minArticleWords] - the
/// fixture then tests the word floor instead of the case it names. Together the
/// three paragraphs sit comfortably above the floor, so a future change to that
/// constant fails this suite because the behaviour changed, not because the
/// fixture was balanced on the threshold.
const String _long2 =
    'تشرح هذه الفقرة ما يحدث داخل الطابعة عندما يصل أمر الطباعة من التطبيق، فيقوم المعالج '
    'بتحويل الصفحة إلى شكل نقطي ثم يرسلها إلى الرأس الحراري سطرًا بعد سطر حتى تكتمل '
    'الصفحة وتخرج من الجهاز إلى درج الإخراج.';

const String _long3 =
    'وفي نهاية المهمة يعيد الجهاز تقريرًا بحالة الطباعة إلى الواجهة، فإن تعذر الاتصال '
    'بالشبكة أو نفد ورق الطابعة ظهرت رسالة واضحة للمستخدم بدلًا من بقاء الطلب معلقًا '
    'في قائمة الانتظار دون تفسير.';

/// The Kotlin suite's ARTICLE page. The <title> and the <h1> carry the same
/// words on purpose: the Kotlin test asserts the h1 becomes the title, and the
/// Dart extractor may take either, so both say the same thing and the case
/// stays about "body and title only" rather than about which tag won.
String _page(String body, {String head = ''}) =>
    '<html><head><title>عنوان المقال</title>$head</head><body>$body</body></html>';

String _article() => _page('''
    <header><nav><a href="/">Home</a><a href="/x">Menu item</a></nav></header>
    <div class="ad-banner">BUY NOW ads</div>
    <aside class="sidebar">Related links sidebar</aside>
    <article>
      <h1>عنوان المقال</h1>
      <p>$_long</p>
      <img src="https://x.test/a.jpg" alt="صورة">
      <p>$_long2</p>
      <p>$_long3</p>
    </article>
    <div id="cookie-consent">Accept cookies</div>
    <footer>Copyright footer text</footer>
    <script>var x = '<p>script text</p>';</script>
    ''');

ArticleText _asText(ArticleExtraction r) {
  expect(r, isA<ArticleText>(), reason: 'expected an article, got a failure');
  return r as ArticleText;
}

ArticleFetchProblem _problemOf(ArticleFetchResult r) {
  expect(r, isA<ArticleFetchFailed>(), reason: 'expected a failure');
  return (r as ArticleFetchFailed).problem;
}

void main() {
  group('article extractor, ported from ArticleExtractorTests.kt', () {
    test('replaces Row52_17: ads, menus, sidebars, cookies, footers and scripts stay out',
        () {
      final text = _asText(extractArticle(_article())).toPlainText();
      for (final noise in <String>[
        'BUY NOW',
        'Menu item',
        'sidebar',
        'Accept cookies',
        'Copyright',
        'script text',
      ]) {
        expect(text, isNot(contains(noise)), reason: 'leaked: $noise');
      }
    });

    test('replaces Row52_18: only the article body and its title remain', () {
      final a = _asText(extractArticle(_article()));
      expect(a.title, 'عنوان المقال');
      expect(a.paragraphs, isNotEmpty);
      // The Dart model flattens to paragraphs, so the Kotlin block-level
      // assertions (heading level 1 first, exactly three paragraphs) become:
      // the body text is there, and nothing that was outside the article is.
      expect(a.toPlainText(), contains('هذه فقرة طويلة من المقال'));
      expect(a.toPlainText(), isNot(contains('Related links')));
    });

    test('replaces Row52_18 (no article tag): menu-like lines are still dropped',
        () {
      final html = _page('<div><p>Home</p><p>About</p><p>$_long</p><p>$_long2</p></div>');
      final a = _asText(extractArticle(html));
      final text = a.toPlainText();
      expect(text, contains('هذه فقرة طويلة من المقال'));
      expect(text, isNot(contains('Home')), reason: 'a menu line survived');
      expect(text, isNot(contains('About')), reason: 'a menu line survived');
    });

    test('replaces Row52_19: header and footer text never reach the output', () {
      final text = _asText(extractArticle(_article())).toPlainText();
      expect(text, isNot(contains('Home')));
      expect(text, isNot(contains('footer')));
    });

    test('replaces Row52_19 (images): no image reaches the article text, and an image-only page is a refusal',
        () {
      final a = _asText(extractArticle(_article()));
      // Kotlin asserted an image is included only when asked. Dart has no image
      // model at all, so what can be pinned is the other half, which is the half
      // that would hurt on paper: no image URL or alt text ever leaks into the
      // text that gets printed, and a page that is nothing but an image is a
      // refusal rather than a blank sheet.
      expect(a.toPlainText(), isNot(contains('a.jpg')));
      expect(a.toPlainText(), isNot(contains('صورة')));

      final r = extractArticle(
          _page('<article><img src="https://x.test/a.jpg" alt="صورة"></article>'));
      expect(r, isA<ArticleFailure>());
      expect((r as ArticleFailure).reason, ArticleFailureReason.unreadable);
    });

    test('replaces Row52_22: broken markup never throws', () {
      expect(() => extractArticle('<p>unclosed <b>tag <<< >> & &#xyz; <article>'),
          returnsNormally);
      expect(extractArticle('<p>unclosed <b>tag <<< >> & &#xyz; <article>'), isNotNull);
    });

    test('replaces Row52_23: a realistic article clears the word floor', () {
      final a = _asText(extractArticle(_article()));
      expect(a.wordCount, greaterThanOrEqualTo(minArticleWords));
    });

    test('replaces Row52_22: a page with no readable text is a failure, never a blank page',
        () {
      final r = extractArticle(_page('<div><img src="a.jpg"></div><script>app()</script>'));
      expect(r, isA<ArticleFailure>());
      expect((r as ArticleFailure).reason, ArticleFailureReason.unreadable);
    });
  });

  group('the refusal sentences the user reads', () {
    testWidgets('replaces Row52_23: the protected-page sentence says sign in',
        (t) async {
      late AppLocalizations l10n;
      await t.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Builder(builder: (BuildContext c) {
          l10n = AppLocalizations.of(c);
          return const SizedBox.shrink();
        }),
      ));
      // The Kotlin suite asserted the refusal carried "تسجيل الدخول". The Dart
      // model carries no text by design, so the same guarantee is asserted where
      // the sentence actually lives.
      expect(l10n.articleErrProtected, contains('تسجيل الدخول'));
    });
  });

  group('article fetcher, ported from Row52_21', () {
    test('replaces Row52_21: 401, 402 and 403 are refused as access before any html is read',
        () {
      for (final status in <int>[401, 402, 403]) {
        final r = articleResultFromHost(
          ArticleHostReply(ok: false, reason: 'ARTICLE_ACCESS_REFUSED', status: status),
          'https://example.com/a',
        );
        expect(_problemOf(r), ArticleFetchProblem.accessRefused, reason: 'status $status');
        expect((r as ArticleFetchFailed).status, status,
            reason: 'the status the host saw must survive');
      }
    });

    test('replaces Row52_21: an ordinary 200 answer is not refused', () {
      final r = articleResultFromHost(
        const ArticleHostReply(ok: true, reason: 'ARTICLE_OK', html: '<p>hi</p>'),
        'https://example.com/a',
      );
      expect(r, isA<ArticleFetched>());
    });
  });
}
