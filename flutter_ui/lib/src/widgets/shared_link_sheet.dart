import 'package:flutter/material.dart';

import 'link_print_strings.dart';
import 'shared_link_strings.dart';

/// "Print this link?" — asked before anything is fetched. Nothing leaves the
/// device until the user taps Download and print.
/// Returns true only on that tap.
Future<bool> showSharedLinkSheet(
  BuildContext context, {
  required String url,
  bool replacesDraft = false,
}) async {
  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (_) => _SharedLinkSheet(url: url, replacesDraft: replacesDraft),
  );
  return ok == true;
}

/// Localized text for a fetch failure reason, with the HTTP status appended when
/// the code carries one. Shared with the paste-a-link card so both say the same.
String linkReasonText(String lang, String reason) {
  final base = linkPrintText(lang, linkReasonKey(reason));
  final http = linkHttpStatus(reason);
  return http == null ? base : '$base ($http)';
}

/// Failure after the user asked to fetch: says what happened and that nothing
/// was printed. [reason] is the engine's code; it is never shown raw.
Future<void> showSharedLinkFailure(
  BuildContext context,
  String? reason, {
  bool usePhase = false,
  String? message,
}) async {
  final lang = Localizations.localeOf(context).languageCode;
  final text = message ??
      (reason == null || reason.isEmpty
          ? sharedLinkText(lang, usePhase ? 'useFailed' : 'fetchFailed')
          : linkReasonText(lang, reason));
  await showDialog<void>(
    context: context,
    builder: (ctx) => AlertDialog(
      key: const ValueKey('shared-link-failure'),
      content: Text(text),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(ctx).pop(),
          child: Text(sharedLinkText(lang, 'close')),
        ),
      ],
    ),
  );
}

class _SharedLinkSheet extends StatelessWidget {
  const _SharedLinkSheet({required this.url, this.replacesDraft = false});
  final String url;
  final bool replacesDraft;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => sharedLinkText(lang, k);
    final cs = Theme.of(context).colorScheme;
    final host = sharedLinkHost(url);
    final encrypted = sharedLinkIsEncrypted(url);
    final local = sharedLinkIsLocalHost(url);
    return AlertDialog(
      key: const ValueKey('shared-link-sheet'),
      title: Text(t('title')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(t('hostLabel'), style: TextStyle(fontSize: 11, color: cs.outline)),
            Text(
              host,
              key: const ValueKey('shared-link-host'),
              // Forced LTR: inside an Arabic dialog the bidi algorithm can
              // reorder a URL, and this is the string the user is verifying.
              textDirection: TextDirection.ltr,
              textAlign: TextAlign.start,
              style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
            ),
            const SizedBox(height: 8),
            Text(t('urlLabel'), style: TextStyle(fontSize: 11, color: cs.outline)),
            Text(
              url,
              key: const ValueKey('shared-link-url'),
              textDirection: TextDirection.ltr,
              textAlign: TextAlign.start,
              style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
            ),
            // The warning is an icon plus words, not colour alone, and it is
            // shown every time, including for an address on the local network.
            if (!encrypted) ...[
              const SizedBox(height: 12),
              Row(
                key: const ValueKey('shared-link-insecure'),
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.lock_open_rounded, size: 18),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      t('insecure'),
                      style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 12),
                    ),
                  ),
                ],
              ),
            ],
            if (local) ...[
              const SizedBox(height: 8),
              Row(
                key: const ValueKey('shared-link-local'),
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.lan_outlined, size: 18),
                  const SizedBox(width: 8),
                  Expanded(child: Text(t('lan'), style: const TextStyle(fontSize: 12))),
                ],
              ),
            ],
            if (replacesDraft) ...[
              const SizedBox(height: 10),
              Row(
                key: const ValueKey('shared-link-replaces'),
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.swap_horiz_rounded, size: 18),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      t('replacesDraft'),
                      style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 12),
                    ),
                  ),
                ],
              ),
            ],
            const SizedBox(height: 10),
            Text(t('onlyFirst'), style: TextStyle(fontSize: 11, color: cs.outline)),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('shared-link-cancel'),
          onPressed: () => Navigator.of(context).pop(false),
          child: Text(t('cancel')),
        ),
        FilledButton(
          key: const ValueKey('shared-link-print'),
          onPressed: () => Navigator.of(context).pop(true),
          child: Text(t('print')),
        ),
      ],
    );
  }
}
