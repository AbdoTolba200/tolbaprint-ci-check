import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_extractor.dart';

String fixture(String name) =>
    File('test/fixtures/article/$name').readAsStringSync();

ArticleText asText(ArticleExtraction r) {
  expect(r, isA<ArticleText>(), reason: 'expected an article, got a failure');
  return r as ArticleText;
}

void main() {
  group('article extractor', () {
    test('clean article keeps title and every paragraph', () {
      final a = asText(extractArticle(fixture('clean_article.html')));
      expect(a.title, 'Why Tides Keep Time');
      expect(a.paragraphs.length, 5); // 4 paragraphs + 1 subheading
      expect(a.paragraphs.first, startsWith('Coastal towns'));
      expect(a.toPlainText(), contains('Springs and neaps'));
      expect(a.toPlainText(), contains('narrow bay'));
    });

    test('ad-heavy page: article survives, ads and boilerplate do not', () {
      final a = asText(extractArticle(fixture('ad_heavy.html')));
      final text = a.toPlainText();
      expect(a.title, 'Rail Delays Explained');
      expect(text, contains('signal failures cause the longest disruptions'));
      expect(text, contains('refund tickets automatically'));
      for (final junk in [
        'Buy now',
        'Sponsored',
        'premium credit card',
        'newsletter',
        'cookies',
        'Share this article',
        'Related:',
        'Copyright',
        'Weather forecast',
        'SCRIPT-JUNK-TEXT',
      ]) {
        expect(text, isNot(contains(junk)), reason: 'leaked: $junk');
      }
      expect(a.paragraphs.length, 3);
    });

    test('paywalled page is refused, not turned into an empty document', () {
      final r = extractArticle(fixture('paywalled.html'));
      expect(r, isA<ArticleFailure>());
      expect((r as ArticleFailure).reason, ArticleFailureReason.protectedPage);
    });

    test('paywalled fixture has enough text that only the refusal stops it',
        () {
      // Same markup with the protection markers removed must extract. If the
      // refusal check is deleted this test and the one above both fail by name.
      final stripped = fixture('paywalled.html')
          .replaceAll('"isAccessibleForFree":false', '"x":1')
          .replaceAll('paywall-overlay', 'plain')
          .replaceAll('Subscribe to continue reading. Subscribers only',
              'The story goes on past this point in the next section of the');
      expect(extractArticle(stripped), isA<ArticleText>());
    });

    test('unparseable or empty input fails loudly, never blank', () {
      for (final html in ['', '   ', '<html><body></body></html>', '<p>Hi</p>']) {
        final r = extractArticle(html);
        expect(r, isA<ArticleFailure>(), reason: 'input: "$html"');
        expect((r as ArticleFailure).reason, ArticleFailureReason.unreadable);
      }
    });
  });
}
