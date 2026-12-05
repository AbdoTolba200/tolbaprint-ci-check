import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../article/article_extractor.dart';
import '../article/article_fetcher.dart';
import 'link_print_strings.dart' show linkLocalProblem;

typedef ArticleFetch = Future<ArticleFetchResult> Function(String url);

/// Turns the article into a PDF on the host. Returns `{ok, outputPath, pages}`
/// or `{ok: false, reason}`.
typedef ArticleRender = Future<Map<String, dynamic>> Function(
    String title, List<String> paragraphs);
typedef ArticleUseFile = Future<Map<String, dynamic>?> Function(String outputPath);

/// Localized text for a failed extraction. Exhaustive: a new reason will not
/// compile until it has a message.
String articleFailureText(AppLocalizations l, ArticleFailureReason r) =>
    switch (r) {
      ArticleFailureReason.protectedPage => l.articleErrProtected,
      ArticleFailureReason.unreadable => l.articleErrUnreadable,
    };

/// Localized text for a failed fetch. Exhaustive.
String articleFetchText(AppLocalizations l, ArticleFetchProblem p) => switch (p) {
      ArticleFetchProblem.invalidLink => l.articleErrInvalid,
      ArticleFetchProblem.notHttps => l.articleErrNotHttps,
      ArticleFetchProblem.hostNotAllowed => l.articleErrHost,
      ArticleFetchProblem.accessRefused => l.articleErrAccess,
      ArticleFetchProblem.httpError => l.articleErrHttp,
      ArticleFetchProblem.notHtml => l.articleErrNotHtml,
      ArticleFetchProblem.tooLarge => l.articleErrTooLarge,
      ArticleFetchProblem.network => l.articleErrNetwork,
      ArticleFetchProblem.tooManyRedirects => l.articleErrRedirects,
    };

/// Paste an article link: fetch, strip ads and menus, turn the article into a
/// PDF, and hand it to the print flow. A protected, unreadable or unreachable
/// page shows its reason here and nothing is handed on.
class ArticlePrintCard extends StatefulWidget {
  const ArticlePrintCard({
    super.key,
    required this.render,
    required this.useFile,
    required this.onReady,
    this.fetch = fetchArticleHtml,
  });

  final ArticleFetch fetch;
  final ArticleRender render;
  final ArticleUseFile useFile;
  final VoidCallback onReady;

  @override
  State<ArticlePrintCard> createState() => _ArticlePrintCardState();
}

class _ArticlePrintCardState extends State<ArticlePrintCard> {
  final _controller = TextEditingController();
  bool _busy = false;
  String? _status; // progress line while busy
  String? _error; // already localized

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  Future<void> _go() async {
    final l = AppLocalizations.of(context);
    if (linkLocalProblem(_controller.text) != null) {
      setState(() => _error = l.articleErrInvalid);
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
      _status = l.articleCardWorking;
    });
    try {
      final fetched = await widget.fetch(_controller.text.trim());
      if (!mounted) return;
      if (fetched is ArticleFetchFailed) {
        setState(() => _error = articleFetchText(l, fetched.problem));
        return;
      }
      final html = (fetched as ArticleFetched).html;
      final extracted = extractArticle(html);
      if (extracted is ArticleFailure) {
        setState(() => _error = articleFailureText(l, extracted.reason));
        return;
      }
      final article = extracted as ArticleText;
      setState(() => _status = l.articleCardRendering);
      final r = await widget.render(article.title, article.paragraphs);
      if (!mounted) return;
      final path = '${r['outputPath'] ?? ''}';
      if (r['ok'] != true || path.isEmpty) {
        setState(() => _error = l.articleErrRender);
        return;
      }
      final used = await widget.useFile(path);
      if (!mounted) return;
      if (used == null) {
        setState(() => _error = l.articleErrUse);
        return;
      }
      widget.onReady();
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _status = null;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final cs = Theme.of(context).colorScheme;
    return Card(
      key: const ValueKey('article-print-card'),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(children: [
              const Icon(Icons.article_outlined),
              const SizedBox(width: 10),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(l.articleCardTitle,
                      style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 16)),
                ),
              ),
            ]),
            const SizedBox(height: 6),
            Text(l.articleCardSub, style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 12),
            Directionality(
              textDirection: TextDirection.ltr,
              child: TextField(
                key: const ValueKey('article-field'),
                controller: _controller,
                enabled: !_busy,
                textDirection: TextDirection.ltr,
                textAlign: TextAlign.start,
                keyboardType: TextInputType.url,
                autocorrect: false,
                enableSuggestions: false,
                textInputAction: TextInputAction.go,
                onSubmitted: (_) => _busy ? null : _go(),
                decoration: InputDecoration(
                  labelText: l.articleCardLabel,
                  border: const OutlineInputBorder(),
                ),
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 10),
              Semantics(
                liveRegion: true,
                child: Text(_error!,
                    key: const ValueKey('article-message'),
                    style: TextStyle(color: cs.error)),
              ),
            ],
            const SizedBox(height: 12),
            FilledButton.icon(
              key: const ValueKey('article-go'),
              onPressed: _busy ? null : _go,
              icon: _busy
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.article_rounded),
              label: Text(_busy ? (_status ?? l.articleCardWorking) : l.articleCardButton),
            ),
          ],
        ),
      ),
    );
  }
}
