import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'link_cache.dart';
import 'link_print_strings.dart';
import 'field_label.dart';

typedef LinkFetch = Future<Map<String, dynamic>> Function(String url);
typedef LinkUseFile = Future<Map<String, dynamic>?> Function(String outputPath);
typedef LinkDiscard = Future<bool> Function(String path);

/// Paste-a-link intake for printing a PDF/JPEG/PNG from a URL. Downloads the
/// file only. A plain-http result is never used until the user confirms.
class LinkPrintCard extends StatefulWidget {
  const LinkPrintCard({
    super.key,
    required this.fetch,
    required this.useFile,
    required this.onReady,
    this.discard,
  });

  final LinkFetch fetch;
  final LinkUseFile useFile;

  /// How a discarded download is deleted. Defaults to [discardCachedFile];
  /// injectable so a test can exercise the refusal path.
  final LinkDiscard? discard;

  /// Called after the file was handed to the print flow.
  final VoidCallback onReady;

  @override
  State<LinkPrintCard> createState() => _LinkPrintCardState();
}

class _LinkPrintCardState extends State<LinkPrintCard> {
  final _controller = TextEditingController();
  bool _busy = false;
  String? _message; // already localized

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  String get _lang => Localizations.localeOf(context).languageCode;

  String _reasonText(String? reason) {
    final text = linkPrintText(_lang, linkReasonKey(reason));
    final http = linkHttpStatus(reason);
    return http == null ? text : '$text ($http)';
  }

  Future<void> _paste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final text = data?.text?.trim() ?? '';
    if (text.isNotEmpty && mounted) setState(() => _controller.text = text);
  }

  Future<void> _go() async {
    final local = linkLocalProblem(_controller.text);
    if (local != null) {
      setState(() => _message = _reasonText(local));
      return;
    }
    final url = _controller.text.trim();
    setState(() => _message = null);
    try {
      // An unencrypted link is warned about BEFORE anything is fetched, so a
      // cancel here means nothing was downloaded at all. Nothing is busy yet:
      // no download has started, and the button must not say one has.
      var warned = false;
      if (!url.toLowerCase().startsWith('https://')) {
        warned = true;
        if (!await _askInsecure(url: url, beforeFetch: true)) return;
        if (!mounted) return;
      }
      setState(() => _busy = true);
      final result = await widget.fetch(url);
      if (!mounted) return;
      // The download is over the moment the fetch answers: from here the card
      // is only asking a question or handing the file over, so it must not keep
      // saying "Downloading".
      setState(() => _busy = false);
      if (result['ok'] != true) {
        setState(() => _message = _reasonText('${result['reason'] ?? ''}'));
        return;
      }
      // A redirect can still land on http: warn again when the user has not seen
      // that warning for this link yet. By now the file exists, so declining
      // deletes it instead of leaving it in the cache.
      if (!warned && result['insecure'] == true) {
        final keep = await _askInsecure(url: url, beforeFetch: false);
        if (!keep) {
          // The message has to match what actually happened: a delete that failed
          // must not tell the user the file is gone.
          final removed =
              await (widget.discard ?? discardCachedFile)('${result['outputPath'] ?? ''}');
          if (!mounted) return;
          setState(() => _message =
              linkPrintText(_lang, removed ? 'insecureDiscarded' : 'insecureDiscardFailed'));
          return;
        }
        if (!mounted) return;
      }
      final used = await widget.useFile('${result['outputPath'] ?? ''}');
      if (!mounted) return;
      if (used == null) {
        setState(() => _message = linkPrintText(_lang, 'useFailed'));
        return;
      }
      widget.onReady();
    } finally {
      // A throw must not leave the card stuck in its busy state.
      if (mounted) setState(() => _busy = false);
    }
  }

  /// The unencrypted-link warning. [beforeFetch] picks the wording: before the
  /// fetch nothing has happened yet ("would be downloaded, nothing happens until
  /// you agree"), after it the file exists and may already have been altered.
  Future<bool> _askInsecure({required String url, required bool beforeFetch}) async {
    // Only before the fetch is the site knowable: it is the one the user typed.
    // After a redirect the result gives one final URL, not the hops, so a chained
    // redirect can be unencrypted on a host that never appears there. Naming a
    // site that was not the insecure one is worse than naming none, so the line
    // is dropped for this case.
    final host = beforeFetch ? _hostOf(url) : '';
    final use = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => AlertDialog(
        key: const ValueKey('link-insecure-dialog'),
        title: Text(linkPrintText(_lang,
            beforeFetch ? 'insecureTitleBefore' : 'insecureTitleRedirect')),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (host.isNotEmpty) ...[
              Text(linkPrintText(_lang, 'insecureHost'), style: const TextStyle(fontSize: 11)),
              Text(
                host,
                key: const ValueKey('link-insecure-host'),
                textDirection: TextDirection.ltr,
                textAlign: TextAlign.start,
                style: const TextStyle(fontWeight: FontWeight.w800),
              ),
              const SizedBox(height: 8),
            ],
            Text(linkPrintText(_lang, beforeFetch ? 'insecureBodyBefore' : 'insecureBody')),
          ],
        ),
        actions: [
          TextButton(
            key: const ValueKey('link-insecure-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(linkPrintText(
                _lang, beforeFetch ? 'insecureDiscard' : 'insecureDiscardFile')),
          ),
          FilledButton(
            key: const ValueKey('link-insecure-use'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(linkPrintText(_lang, beforeFetch ? 'insecureDownloadAnyway' : 'insecureUse')),
          ),
        ],
      ),
    );
    return mounted && use == true;
  }

  /// The host of [value], or '' when there is nothing usable to show.
  static String _hostOf(String value) {
    final trimmed = value.trim();
    if (trimmed.isEmpty) return '';
    try {
      return Uri.parse(trimmed).host;
    } catch (_) {
      return '';
    }
  }

  @override
  Widget build(BuildContext context) {
    String t(String k) => linkPrintText(_lang, k);
    final cs = Theme.of(context).colorScheme;
    return Card(
      key: const ValueKey('link-print-card'),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(children: [
              const Icon(Icons.link_rounded),
              const SizedBox(width: 10),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(t('title'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 16)),
                ),
              ),
            ]),
            const SizedBox(height: 6),
            Text(t('sub'), style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 12),
            // URLs are always left-to-right, even in Arabic.
            Directionality(
              textDirection: TextDirection.ltr,
              child: TextField(
                key: const ValueKey('link-field'),
                controller: _controller,
                enabled: !_busy,
                // A URL in an Arabic layout must not be bidi-reordered while the
                // user is checking it.
                textDirection: TextDirection.ltr,
                textAlign: TextAlign.start,
                keyboardType: TextInputType.url,
                autocorrect: false,
                enableSuggestions: false,
                textInputAction: TextInputAction.go,
                onSubmitted: (_) => _busy ? null : _go(),
                decoration: InputDecoration(
                  label: fieldLabel(t('label')),
                  border: const OutlineInputBorder(),
                  suffixIcon: IconButton(
                    key: const ValueKey('link-paste'),
                    tooltip: t('paste'),
                    onPressed: _busy ? null : _paste,
                    icon: const Icon(Icons.content_paste_rounded),
                  ),
                ),
              ),
            ),
            if (_message != null) ...[
              const SizedBox(height: 10),
              Semantics(
                liveRegion: true,
                child: Text(_message!, key: const ValueKey('link-message'), style: TextStyle(color: cs.error)),
              ),
            ],
            const SizedBox(height: 12),
            FilledButton.icon(
              key: const ValueKey('link-download'),
              onPressed: _busy ? null : _go,
              icon: _busy
                  ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.download_rounded),
              label: Text(_busy ? t('downloading') : t('download')),
            ),
          ],
        ),
      ),
    );
  }
}
