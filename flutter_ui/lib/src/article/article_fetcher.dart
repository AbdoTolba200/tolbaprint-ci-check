// Fetches the HTML of an article page for the readability pass (row 52.23).
//
// Dart-side on purpose: the host fetcher (UrlPrintFetcher) only accepts PDF,
// JPEG and PNG. Rules here: https only, no credentials in the link, no
// loopback or private addresses, redirects followed by hand (max 5) and each
// hop checked again, 2 MB cap, text/html only. Every refusal is a named
// [ArticleFetchProblem]; nothing returns an empty page as a success.
//
// Limits (stated, not hidden): the address check looks at the host text only.
// A public name that resolves to a private address is NOT caught here (no DNS
// lookup is made). The charset comes from the response header only; a page
// that declares its charset only inside the HTML is decoded as UTF-8.

import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;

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

const int articleMaxBytes = 2 * 1024 * 1024;
const int articleMaxRedirects = 5;

/// True when [host] must never be fetched: this device, a private or
/// link-local range, or a name that cannot be a public site.
bool isBlockedArticleHost(String host) {
  final h = host.toLowerCase();
  if (h.isEmpty) return true;
  if (h == 'localhost' ||
      h.endsWith('.localhost') ||
      h.endsWith('.local') ||
      h.endsWith('.internal') ||
      h.endsWith('.lan')) {
    return true;
  }
  if (h.contains(':')) {
    // IPv6 literal (Uri.host drops the brackets).
    if (h == '::' || h == '::1') return true;
    if (h.startsWith('::ffff:')) return true; // v4-mapped: not checked, refuse
    if (h.startsWith('fc') || h.startsWith('fd')) return true; // fc00::/7
    if (RegExp(r'^fe[89ab]').hasMatch(h)) return true; // fe80::/10
    return false;
  }
  final v4 = RegExp(r'^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$').firstMatch(h);
  if (v4 != null) {
    final o = [for (var i = 1; i <= 4; i++) int.parse(v4.group(i)!)];
    if (o.any((n) => n > 255)) return true;
    if (o[0] == 0 || o[0] == 10 || o[0] == 127 || o[0] >= 224) return true;
    if (o[0] == 169 && o[1] == 254) return true;
    if (o[0] == 172 && o[1] >= 16 && o[1] <= 31) return true;
    if (o[0] == 192 && o[1] == 168) return true;
    if (o[0] == 100 && o[1] >= 64 && o[1] <= 127) return true; // CGNAT
    return false;
  }
  // A single-label name (no dot) is an intranet host, not a public site.
  return !h.contains('.');
}

/// Fetches [rawUrl]. [client] is injectable so tests run offline.
Future<ArticleFetchResult> fetchArticleHtml(
  String rawUrl, {
  http.Client? client,
  Duration timeout = const Duration(seconds: 20),
}) async {
  final own = client == null;
  final c = client ?? http.Client();
  try {
    var uri = Uri.tryParse(rawUrl.trim());
    for (var hop = 0; hop <= articleMaxRedirects; hop++) {
      if (uri == null || uri.host.isEmpty || uri.userInfo.isNotEmpty) {
        return const ArticleFetchFailed(ArticleFetchProblem.invalidLink);
      }
      final scheme = uri.scheme.toLowerCase();
      if (scheme == 'http') {
        return const ArticleFetchFailed(ArticleFetchProblem.notHttps);
      }
      if (scheme != 'https') {
        return const ArticleFetchFailed(ArticleFetchProblem.invalidLink);
      }
      if (isBlockedArticleHost(uri.host)) {
        return const ArticleFetchFailed(ArticleFetchProblem.hostNotAllowed);
      }

      final req = http.Request('GET', uri)
        ..followRedirects = false
        ..headers['accept'] = 'text/html,application/xhtml+xml'
        ..headers['user-agent'] = 'TolbaPrint/1.0 (article print)';
      final res = await c.send(req).timeout(timeout);

      final code = res.statusCode;
      if (const {301, 302, 303, 307, 308}.contains(code)) {
        await res.stream.drain<void>();
        final loc = res.headers['location'];
        if (loc == null || loc.isEmpty) {
          return ArticleFetchFailed(ArticleFetchProblem.httpError, status: code);
        }
        uri = uri.resolve(loc);
        continue;
      }
      if (code == 401 || code == 402 || code == 403 || code == 407) {
        await res.stream.drain<void>();
        return ArticleFetchFailed(ArticleFetchProblem.accessRefused, status: code);
      }
      if (code < 200 || code >= 300) {
        await res.stream.drain<void>();
        return ArticleFetchFailed(ArticleFetchProblem.httpError, status: code);
      }

      final type = (res.headers['content-type'] ?? '').toLowerCase();
      if (!type.contains('text/html') && !type.contains('application/xhtml')) {
        await res.stream.drain<void>();
        return const ArticleFetchFailed(ArticleFetchProblem.notHtml);
      }

      final bytes = <int>[];
      await for (final chunk in res.stream.timeout(timeout)) {
        bytes.addAll(chunk);
        if (bytes.length > articleMaxBytes) {
          return const ArticleFetchFailed(ArticleFetchProblem.tooLarge);
        }
      }
      final latin = RegExp(r'charset\s*=\s*"?(iso-8859-1|latin1|windows-1252)')
          .hasMatch(type);
      final html = latin
          ? latin1.decode(bytes)
          : utf8.decode(bytes, allowMalformed: true);
      return ArticleFetched(html: html, finalUrl: uri.toString());
    }
    return const ArticleFetchFailed(ArticleFetchProblem.tooManyRedirects);
  } on Exception {
    // Timeouts and socket/TLS failures. Named, never an empty success.
    return const ArticleFetchFailed(ArticleFetchProblem.network);
  } finally {
    if (own) c.close();
  }
}
