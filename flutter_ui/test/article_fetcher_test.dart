import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';

http.Response html(String body, {int status = 200}) => http.Response(body, status,
    headers: {'content-type': 'text/html; charset=utf-8'});

ArticleFetchProblem problemOf(ArticleFetchResult r) {
  expect(r, isA<ArticleFetchFailed>(), reason: 'expected a failure');
  return (r as ArticleFetchFailed).problem;
}

void main() {
  group('isBlockedArticleHost', () {
    test('blocks this device, private ranges and intranet names', () {
      for (final h in [
        'localhost', '127.0.0.1', '10.1.2.3', '192.168.1.5', '172.16.0.1',
        '172.31.255.255', '169.254.1.1', '0.0.0.0', '::1', 'fd00::1',
        'fe80::1', 'printer.local', 'router', '100.64.0.1',
      ]) {
        expect(isBlockedArticleHost(h), isTrue, reason: h);
      }
    });
    test('allows ordinary public hosts', () {
      for (final h in ['example.com', 'news.example.co.uk', '8.8.8.8', '172.32.0.1']) {
        expect(isBlockedArticleHost(h), isFalse, reason: h);
      }
    });
  });

  group('fetchArticleHtml', () {
    test('returns the page body for a plain https article', () async {
      final c = MockClient((r) async => html('<p>hello</p>'));
      final r = await fetchArticleHtml('https://example.com/a', client: c);
      expect(r, isA<ArticleFetched>());
      expect((r as ArticleFetched).html, '<p>hello</p>');
    });

    test('refuses plain http and never calls the network', () async {
      var calls = 0;
      final c = MockClient((r) async { calls++; return html('x'); });
      final r = await fetchArticleHtml('http://example.com/a', client: c);
      expect(problemOf(r), ArticleFetchProblem.notHttps);
      expect(calls, 0);
    });

    test('refuses a private host before any request', () async {
      var calls = 0;
      final c = MockClient((r) async { calls++; return html('x'); });
      final r = await fetchArticleHtml('https://192.168.1.1/a', client: c);
      expect(problemOf(r), ArticleFetchProblem.hostNotAllowed);
      expect(calls, 0);
    });

    test('refuses a redirect that lands on a private host', () async {
      final c = MockClient((r) async => r.url.host == 'example.com'
          ? http.Response('', 302, headers: {'location': 'https://10.0.0.1/x'})
          : html('secret'));
      final r = await fetchArticleHtml('https://example.com/a', client: c);
      expect(problemOf(r), ArticleFetchProblem.hostNotAllowed);
    });

    test('refuses a redirect down to http', () async {
      final c = MockClient((r) async =>
          http.Response('', 301, headers: {'location': 'http://example.com/a'}));
      final r = await fetchArticleHtml('https://example.com/a', client: c);
      expect(problemOf(r), ArticleFetchProblem.notHttps);
    });

    test('gives up on a redirect loop', () async {
      final c = MockClient((r) async =>
          http.Response('', 302, headers: {'location': 'https://example.com/b'}));
      final r = await fetchArticleHtml('https://example.com/a', client: c);
      expect(problemOf(r), ArticleFetchProblem.tooManyRedirects);
    });

    test('401/402/403 are access refused with the status kept', () async {
      for (final s in [401, 402, 403]) {
        final c = MockClient((r) async => html('no', status: s));
        final r = await fetchArticleHtml('https://example.com/a', client: c);
        expect(problemOf(r), ArticleFetchProblem.accessRefused);
        expect((r as ArticleFetchFailed).status, s);
      }
    });

    test('404 and 500 are http errors, not empty pages', () async {
      for (final s in [404, 500]) {
        final c = MockClient((r) async => html('no', status: s));
        final r = await fetchArticleHtml('https://example.com/a', client: c);
        expect(problemOf(r), ArticleFetchProblem.httpError);
      }
    });

    test('a PDF or JSON answer is not html', () async {
      final c = MockClient((r) async =>
          http.Response('%PDF', 200, headers: {'content-type': 'application/pdf'}));
      expect(problemOf(await fetchArticleHtml('https://example.com/a', client: c)),
          ArticleFetchProblem.notHtml);
    });

    test('a page over 2 MB is refused', () async {
      final big = 'a' * (articleMaxBytes + 1);
      final c = MockClient((r) async => html(big));
      expect(problemOf(await fetchArticleHtml('https://example.com/a', client: c)),
          ArticleFetchProblem.tooLarge);
    });

    test('a network error is named, not swallowed into an empty page', () async {
      final c = MockClient((r) async => throw http.ClientException('down'));
      expect(problemOf(await fetchArticleHtml('https://example.com/a', client: c)),
          ArticleFetchProblem.network);
    });

    test('a link with credentials is refused', () async {
      final c = MockClient((r) async => html('x'));
      expect(problemOf(await fetchArticleHtml('https://u:p@example.com/a', client: c)),
          ArticleFetchProblem.invalidLink);
    });
  });
}
