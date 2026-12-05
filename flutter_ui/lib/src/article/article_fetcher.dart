// Fetches the HTML of an article page for the readability pass (row 52.23).
//
// Network lives below the Dart layer (row2.7), so the rules that decide
// whether a link may be fetched, and what comes back, live in Kotlin:
// UrlPrintFetcher.fetchHtml. Kotlin owns https only, no credentials in the
// link, refusal of loopback / private / link-local / CGNAT hosts re-checked on
// every redirect hop, the 5-hop limit, the 2 MB cap and text/html only.
//
// Dart owns the call and the mapping: every stable reason code the host
// returns maps onto one [ArticleFetchProblem]. A code this file does not know
// is a named [ArticleFetchProblem.network] failure, never an empty success.
//
// Limits (stated, not hidden): the host is checked as text and then resolved,
// and a name that resolves to loopback, link-local, any-local or multicast is
// refused. A public name that resolves into a private range (10/8, 192.168/16,
// 172.16/12, CGNAT) is not caught - the same gap the print path in that file
// has. The charset comes from the response header only; a page that declares
// its charset only inside the HTML is decoded as UTF-8.

import '../bridge/tolba_bridge.dart';

enum ArticleFetchProblem {
  invalidLink,
  notHttps,
  hostNotAllowed,
  accessRefused,
  httpError,
  notHtml,
  tooLarge,
  network,
  tooManyRedirects,
}

sealed class ArticleFetchResult {
  const ArticleFetchResult();
}

class ArticleFetched extends ArticleFetchResult {
  const ArticleFetched({required this.html, required this.finalUrl});
  final String html;
  final String finalUrl;
}

class ArticleFetchFailed extends ArticleFetchResult {
  const ArticleFetchFailed(this.problem, {this.status});
  final ArticleFetchProblem problem;

  /// The HTTP status for [ArticleFetchProblem.accessRefused] and
  /// [ArticleFetchProblem.httpError]; null otherwise.
  final int? status;
}

/// The host's answer, as the bridge returns it. `reason` is a stable code
/// (`ARTICLE_OK`, `ARTICLE_NOT_HTTPS`, `ARTICLE_HTTP_404`, ...).
class ArticleHostReply {
  const ArticleHostReply({
    required this.ok,
    this.reason = '',
    this.html = '',
    this.finalUrl = '',
    this.status = 0,
  });
  final bool ok;
  final String reason;
  final String html;
  final String finalUrl;
  final int status;

  factory ArticleHostReply.fromMap(Map<dynamic, dynamic> map) => ArticleHostReply(
        ok: map['ok'] == true,
        reason: '${map['reason'] ?? ''}',
        html: '${map['html'] ?? ''}',
        finalUrl: '${map['finalUrl'] ?? ''}',
        status: map['status'] is int ? map['status'] as int : 0,
      );
}

/// The one seam the tests replace: the host call. Defaults to the bridge.
typedef ArticleHostFetch = Future<ArticleHostReply> Function(String url);

Future<ArticleHostReply> bridgeArticleFetch(String url) async {
  final bridge = TolbaBridge.current;
  if (bridge == null) return const ArticleHostReply(ok: false, reason: 'ARTICLE_NETWORK');
  return ArticleHostReply.fromMap(await bridge.fetchArticleHtml(url));
}

const String _httpPrefix = 'ARTICLE_HTTP_';

/// Maps one host answer onto the reader's result. Exhaustive over the codes the
/// host can return; anything else fails as [ArticleFetchProblem.network].
ArticleFetchResult articleResultFromHost(ArticleHostReply reply, String requestedUrl) {
  if (reply.ok) {
    return ArticleFetched(
      html: reply.html,
      finalUrl: reply.finalUrl.isEmpty ? requestedUrl : reply.finalUrl,
    );
  }
  if (reply.reason.startsWith(_httpPrefix)) {
    final code = int.tryParse(reply.reason.substring(_httpPrefix.length));
    return ArticleFetchFailed(
      ArticleFetchProblem.httpError,
      status: code ?? (reply.status > 0 ? reply.status : null),
    );
  }
  final problem = const <String, ArticleFetchProblem>{
    'ARTICLE_INVALID_LINK': ArticleFetchProblem.invalidLink,
    'ARTICLE_NOT_HTTPS': ArticleFetchProblem.notHttps,
    'ARTICLE_HOST_NOT_ALLOWED': ArticleFetchProblem.hostNotAllowed,
    'ARTICLE_ACCESS_REFUSED': ArticleFetchProblem.accessRefused,
    'ARTICLE_NOT_HTML': ArticleFetchProblem.notHtml,
    'ARTICLE_TOO_LARGE': ArticleFetchProblem.tooLarge,
    'ARTICLE_NETWORK': ArticleFetchProblem.network,
    'ARTICLE_TOO_MANY_REDIRECTS': ArticleFetchProblem.tooManyRedirects,
  }[reply.reason];
  if (problem == null) return const ArticleFetchFailed(ArticleFetchProblem.network);
  final keepsStatus = problem == ArticleFetchProblem.accessRefused ||
      problem == ArticleFetchProblem.httpError;
  return ArticleFetchFailed(problem, status: keepsStatus && reply.status > 0 ? reply.status : null);
}

/// Fetches [rawUrl] through the host. [host] is injectable so tests run offline.
Future<ArticleFetchResult> fetchArticleHtml(
  String rawUrl, {
  ArticleHostFetch? host,
}) async {
  try {
    final reply = await (host ?? bridgeArticleFetch)(rawUrl);
    return articleResultFromHost(reply, rawUrl);
  } catch (_) {
    // A bridge that cannot answer is a named failure, never an empty page.
    return const ArticleFetchFailed(ArticleFetchProblem.network);
  }
}
