import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/catalog_info.dart';

/// Which catalog this phone is matching against: how many models it holds,
/// the day the copy landed, whether the last update failed, and when the app
/// will try again.
///
/// Reads `getCatalogInfo` once per mount and again on every `catalog_refresh`
/// event, so a late or missed event can never leave stale numbers on screen.
/// Shows nothing at all when the host cannot answer, when `inUse` is `none`,
/// or when a sentence's own placeholder is missing: a sentence with a blank
/// count or a blank date is worse than silence. No spinner, no error text.
class CatalogProvenanceCard extends StatefulWidget {
  const CatalogProvenanceCard({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<CatalogProvenanceCard> createState() => _CatalogProvenanceCardState();
}

class _CatalogProvenanceCardState extends State<CatalogProvenanceCard> {
  CatalogInfoVm? _info;

  @override
  void initState() {
    super.initState();
    widget.bridge.catalogRefreshTick.addListener(_onRefresh);
    _read();
  }

  @override
  void dispose() {
    widget.bridge.catalogRefreshTick.removeListener(_onRefresh);
    super.dispose();
  }

  /// The event says only that a check landed or failed. The facts are re-read
  /// rather than taken from the payload, which carries no numbers.
  void _onRefresh() => _read();

  Future<void> _read() async {
    Map<String, dynamic>? raw;
    try {
      raw = await widget.bridge.getCatalogInfo();
    } catch (_) {
      // No host support, a timeout or a malformed reply: nothing to say.
      raw = null;
    }
    if (!mounted) return;
    setState(() => _info = raw == null ? null : CatalogInfoVm.fromMap(raw));
  }

  @override
  Widget build(BuildContext context) {
    final info = _info;
    if (info == null) return const SizedBox.shrink();
    // Built now, not cached: an app left open past midnight must not keep
    // saying "tomorrow" about a day that is today.
    final p = catalogProvenanceOf(info, now: DateTime.now());
    if (p.isEmpty) return const SizedBox.shrink();

    final l10n = AppLocalizations.of(context);
    final arabic = Localizations.localeOf(context).languageCode == 'ar';
    final count = formatCatalogCount(p.count!);
    final installedOn = p.installedAt == null
        ? ''
        : formatCatalogDate(p.installedAt!, arabic: arabic);

    final lines = <String>[
      if (p.provenanceKey == kCatalogProvenanceInstalled)
        l10n.catalogProvenanceInstalled(count, installedOn)
      else if (p.provenanceKey == kCatalogProvenanceBundled)
        l10n.catalogProvenanceBundled(count),
      if (p.failureKey == kCatalogUpdateFailedInstalled)
        l10n.catalogUpdateFailedInstalled(count, installedOn)
      else if (p.failureKey == kCatalogUpdateFailedBundled)
        l10n.catalogUpdateFailedBundled(count),
      if (p.retryKey == kCatalogRetryTomorrow)
        l10n.catalogRetryTomorrow
      else if (p.retryKey == kCatalogRetryOnDate && p.retryDate != null)
        l10n.catalogRetryOnDate(formatCatalogDate(p.retryDate!, arabic: arabic)),
    ];
    if (lines.isEmpty) return const SizedBox.shrink();

    final scheme = Theme.of(context).colorScheme;
    final style = Theme.of(context).textTheme.bodySmall?.copyWith(
          color: scheme.onSurfaceVariant,
        );
    const keys = <String>[
      'catalog-provenance-line',
      'catalog-failure-line',
      'catalog-retry-line',
    ];
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      // The text changes without a tap when a check lands: say so to a
      // screen reader.
      child: Semantics(
        container: true,
        liveRegion: true,
        child: Column(
          key: const Key('catalog-provenance'),
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            for (var i = 0; i < lines.length; i++)
              Padding(
                padding: EdgeInsets.only(top: i == 0 ? 0 : 4),
                child: Text(lines[i], key: Key(keys[i]), style: style),
              ),
          ],
        ),
      ),
    );
  }
}
