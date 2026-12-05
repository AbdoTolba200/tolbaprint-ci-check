// Row 52.23 after the move: the rules (https only, host checks on every hop, redirect limit,
// 2 MB cap, text/html) now live in Kotlin (UrlPrintFetcher.fetchHtml, tested by
// UrlPrintFetcherHtmlTest). What is left in Dart is the call and the mapping, and that is what
// this file tests: every reason code the host can return lands on exactly one problem, an
// unknown code fails as a named network error, and a host that cannot answer is never an
// empty success.

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';

ArticleFetchProblem problemOf(ArticleFetchResult r) {
  expect(r, isA<ArticleFetchFailed>(), reason: 'expected a failure');
  return (r as ArticleFetchFailed).problem;
}

ArticleHostReply failed(String reason, {int status = 0}) =>
    ArticleHostReply(ok: false, reason: reason, status: status);

void main() {
  group('articleResultFromHost', () {
    test('an ok answer carries the body and the final url', () {
      final r = articleResultFromHost(
        const ArticleHostReply(
            ok: true, reason: 'ARTICLE_OK', html: '<p>hi</p>', finalUrl: 'https://example.com/final'),
        'https://example.com/a',
      );
      expect(r, isA<ArticleFetched>());
      expect((r as ArticleFetched).html, '<p>hi</p>');
      expect(r.finalUrl, 'https://example.com/final');
    });

    test('an ok answer with no final url falls back to the requested link', () {
      final r = articleResultFromHost(
        const ArticleHostReply(ok: true, reason: 'ARTICLE_OK', html: 'x'),
        'https://example.com/a',
      );
      expect((r as ArticleFetched).finalUrl, 'https://example.com/a');
    });

    test('every refusal code the host returns has its own problem', () {
      const codes = {
        'ARTICLE_INVALID_LINK': ArticleFetchProblem.invalidLink,
        'ARTICLE_NOT_HTTPS': ArticleFetchProblem.notHttps,
        'ARTICLE_HOST_NOT_ALLOWED': ArticleFetchProblem.hostNotAllowed,
        'ARTICLE_ACCESS_REFUSED': ArticleFetchProblem.accessRefused,
        'ARTICLE_NOT_HTML': ArticleFetchProblem.notHtml,
        'ARTICLE_TOO_LARGE': ArticleFetchProblem.tooLarge,
        'ARTICLE_NETWORK': ArticleFetchProblem.network,
        'ARTICLE_TOO_MANY_REDIRECTS': ArticleFetchProblem.tooManyRedirects,
      };
      codes.forEach((code, problem) {
        expect(problemOf(articleResultFromHost(failed(code), 'https://example.com/a')), problem,
            reason: code);
      });
      // Nothing is collapsed: with the http-prefix family that is all nine members.
      expect(
        {...codes.values, ArticleFetchProblem.httpError},
        ArticleFetchProblem.values.toSet(),
        reason: 'a code was collapsed onto another problem, or a problem lost its code',
      );
    });

    test('an http status code is an http error carrying the status', () {
      for (final s in [404, 500, 418]) {
        final r = articleResultFromHost(failed('ARTICLE_HTTP_$s'), 'https://example.com/a');
        expect(problemOf(r), ArticleFetchProblem.httpError);
        expect((r as ArticleFetchFailed).status, s);
      }
    });

    test('access refused keeps the status the host saw', () {
      final r = articleResultFromHost(failed('ARTICLE_ACCESS_REFUSED', status: 403), 'https://example.com/a');
      expect(problemOf(r), ArticleFetchProblem.accessRefused);
      expect((r as ArticleFetchFailed).status, 403);
    });

    test('a problem that carries no status does not invent one', () {
      final r = articleResultFromHost(failed('ARTICLE_TOO_LARGE', status: 200), 'https://example.com/a');
      expect((r as ArticleFetchFailed).status, isNull);
    });

    test('a code this file does not know fails as network, never as an empty page', () {
      final r = articleResultFromHost(failed('SOMETHING_NEW'), 'https://example.com/a');
      expect(problemOf(r), ArticleFetchProblem.network);
    });
  });

  group('fetchArticleHtml', () {
    test('hands the link to the host once and returns its answer', () async {
      final calls = <String>[];
      final r = await fetchArticleHtml(
        'https://example.com/a',
        host: (url) async {
          calls.add(url);
          return const ArticleHostReply(ok: true, reason: 'ARTICLE_OK', html: '<p>x</p>');
        },
      );
      expect(calls, ['https://example.com/a']);
      expect((r as ArticleFetched).html, '<p>x</p>');
    });

    test('a host that throws is a named network failure', () async {
      final r = await fetchArticleHtml('https://example.com/a', host: (url) async {
        throw StateError('bridge gone');
      });
      expect(problemOf(r), ArticleFetchProblem.network);
    });
  });
}
