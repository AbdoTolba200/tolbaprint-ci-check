import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../article/article_extractor.dart';
import '../models/reader_layout.dart';
import '../article/article_fetcher.dart';
import 'link_print_strings.dart' show linkLocalProblem;
import 'field_label.dart';

typedef ArticleFetch = Future<ArticleFetchResult> Function(String url);

/// Turns the article into a PDF on the host. Returns `{ok, outputPath, pages}`
/// or `{ok: false, reason}`.
typedef ArticleRender = Future<Map<String, dynamic>> Function(
    String title, List<String> paragraphs);
typedef ArticleUseFile = Future<Map<String, dynamic>?> Function(String outputPath);

/// Row 52.20: the host's page estimate for the extracted article. Null means the
/// host could not be asked, which the card shows as no estimate at all.
typedef ArticleEstimate = Future<ArticlePageEstimate?> Function(String text);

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
    this.estimate,
    this.layout,
  });

  final ArticleFetch fetch;
  final ArticleRender render;
  final ArticleUseFile useFile;
  final VoidCallback onReady;

  /// Null when the caller has no estimator: the card then shows no estimate and
  /// keeps working, because a guess would be worse than silence.
  final ArticleEstimate? estimate;

  /// 52.19c: the page the estimate is asked about. When it changes, a count already on screen is asked for
  /// again, because a number taken for the old page next to a file laid out on the new one is the same defect
  /// as the estimate and the render disagreeing, only with a smaller window.
  final ReaderLayout? layout;

  @override
  State<ArticlePrintCard> createState() => _ArticlePrintCardState();
}

class _ArticlePrintCardState extends State<ArticlePrintCard> {
  final _controller = TextEditingController();
  bool _busy = false;

  /// The extracted article, held between extraction and the render the person
  /// asked for, so the estimate is on screen before anything is rendered.
  ArticleText? _ready;
  ArticlePageEstimate? _estimate;
  String? _status; // progress line while busy
  String? _error; // already localized

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  /// 52.19c: the page changed after a count was taken. Ask again for the same article, so the number on the
  /// card is the number for the page in force. Nothing is cleared while the question is out: the old count
  /// stays until the host answers, and a host that cannot answer leaves no count rather than a stale one.
  @override
  void didUpdateWidget(ArticlePrintCard old) {
    super.didUpdateWidget(old);
    if (widget.layout == old.layout) return;
    final article = _ready;
    final ask = widget.estimate;
    if (article == null || ask == null) return;
    _reask(ask, article);
  }

  Future<void> _reask(ArticleEstimate ask, ArticleText article) async {
    ArticlePageEstimate? estimate;
    try {
      estimate = await ask(article.toPlainText());
    } catch (_) {
      estimate = null;
    }
    if (!mounted) return;
    // A second change while this was in flight means this answer is for a page that is no longer in force.
    setState(() => _estimate = estimate);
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
      // Row 52.20: ask the engine how long this is before rendering anything, and
      // hold the article here so the person sees the estimate first.
      ArticlePageEstimate? estimate;
      try {
        estimate = await widget.estimate?.call(article.toPlainText());
      } catch (_) {
        estimate = null;
      }
      if (!mounted) return;
      setState(() {
        _ready = article;
        _estimate = estimate;
      });
      return;
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _status = null;
        });
      }
    }
  }

  /// The render the person asked for, after seeing the estimate. Same steps the
  /// card always ran, now behind its own action.
  Future<void> _render() async {
    final article = _ready;
    if (article == null) return;
    final l = AppLocalizations.of(context);
    setState(() {
      _busy = true;
      _error = null;
      _status = l.articleCardRendering;
    });
    try {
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

  /// The estimate, with its own qualifier beside it. Two widgets rather than one
  /// string: a card that shows a number without saying it is an estimate is the
  /// failure this row is about, so the qualifier has to be able to go missing on
  /// its own for a test to catch it.
  Widget _estimateLine(AppLocalizations l, ColorScheme cs) {
    final est = _estimate;
    if (est == null || !est.hasNumber) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 12),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(Icons.schedule_outlined, size: 16, color: cs.outline),
          const SizedBox(width: 6),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  est.estimated ? l.articleEstimateAbout(est.pages) : l.articleEstimateExact(est.pages),
                  key: const ValueKey('article-estimate'),
                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
                ),
                if (est.estimated)
                  Text(
                    l.articleEstimateLabel,
                    key: const ValueKey('article-estimate-label'),
                    style: TextStyle(fontSize: 12, color: cs.outline),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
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
                onSubmitted: (_) => _busy ? null : (_ready == null ? _go() : _render()),
                onChanged: (_) {
                  if (_ready != null) {
                    setState(() {
                      _ready = null;
                      _estimate = null;
                    });
                  }
                },
                decoration: InputDecoration(
                  label: fieldLabel(l.articleCardLabel),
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
            if (_ready != null)
              KeyedSubtree(key: const ValueKey('article-ready'), child: _estimateLine(l, cs)),
            const SizedBox(height: 12),
            FilledButton.icon(
              key: const ValueKey('article-go'),
              onPressed: _busy ? null : (_ready == null ? _go : _render),
              icon: _busy
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.article_rounded),
              label: Text(_busy
                  ? (_status ?? l.articleCardWorking)
                  : (_ready == null ? l.articleCardButton : l.articleCardContinue)),
            ),
          ],
        ),
      ),
    );
  }
}
