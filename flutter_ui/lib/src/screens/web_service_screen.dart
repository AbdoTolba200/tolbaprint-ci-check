import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../models/app_models.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/banner.dart';
import '../widgets/info_tile.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/status_badge.dart';
import 's1_strings.dart';

/// Local web service — real control, not a mockup:
///  * status badge from the live WebServiceVm (running / stopped / disabled);
///  * start/stop through the real `setWebServiceEnabled` bridge call;
///  * URL + port in copyable InfoTiles, pairing hint from the arb `web*` keys;
///  * state refresh through `getWebServiceState`;
///  * graceful degradation when the installed host predates the V2 methods
///    (honest "unavailable" banner, screen keeps rendering known state).
class WebServiceScreen extends StatefulWidget {
  const WebServiceScreen({super.key, required this.bridge});
  final TolbaBridge bridge;

  @override
  State<WebServiceScreen> createState() => _WebServiceScreenState();
}

class _WebServiceScreenState extends State<WebServiceScreen> {
  bool _busy = false;
  bool _refreshing = false;
  /// Last structured op result — null when only the ambient VM was read.
  WebServiceOpResult? _lastResult;

  /// The translated sentence for the last failed operation. The banner and the snackbar both show this, so the host's
  /// own error text never reaches either of them.
  String? _lastFailedText;

  /// Channel calls that gate a button (start/stop, refresh) must never
  /// outlive this budget — a wedged native call otherwise keeps the toggle
  /// or the refresh spinner disabled forever.
  static const Duration _opTimeout = Duration(seconds: 20);

  @override
  void initState() {
    super.initState();
    // Hydrate real state once on open; every failure degrades to a banner.
    _refresh();
  }

  Future<void> _refresh() async {
    if (_refreshing) return;
    setState(() => _refreshing = true);
    WebServiceOpResult result;
    try {
      result = await widget.bridge
          .getWebServiceState()
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('getWebServiceState timed out'));
    } catch (_) {
      // The refresh control resets and the failure is surfaced honestly
      // instead of a spinner that never stops. (The localization lookup must
      // stay after the await: initState is a legal first caller here.)
      if (!mounted) return;
      result = WebServiceOpResult(
        available: true,
        ok: false,
        message: s1(AppLocalizations.of(context).localeName, 'opTimeout'),
      );
    }
    if (!mounted) return;
    final l10n = AppLocalizations.of(context);
    setState(() {
      _refreshing = false;
      _lastResult = result;
      // A failed refresh is not a failed start: it gets its own sentence.
      _lastFailedText = result.available && !result.ok ? l10n.webRefreshFailed : null;
    });
  }

  Future<void> _toggle() async {
    if (_busy) return;
    setState(() => _busy = true);
    final lang = AppLocalizations.of(context).localeName;
    final web = widget.bridge.webService;
    final enable = !web.running;
    WebServiceOpResult result;
    try {
      result = await widget.bridge
          .setWebServiceEnabled(enable)
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('setWebServiceEnabled timed out'));
    } catch (_) {
      // try/catch (not just the success path) guarantees `_busy` resets on
      // EVERY path — a hung start/stop must not kill the control forever.
      if (!mounted) return;
      result = WebServiceOpResult(available: true, ok: false, message: s1(lang, 'opTimeout'));
    }
    if (!mounted) return;
    final l10n = AppLocalizations.of(context);
    setState(() {
      _busy = false;
      _lastResult = result;
      _lastFailedText = result.available && !result.ok
          ? (enable ? l10n.webStartFailed : l10n.webStopFailed)
          : null;
    });
    if (!result.available) {
      _showSnack(l10n.bridgeFeatureUnavailable);
    } else if (!result.ok) {
      _showSnack(enable ? l10n.webStartFailed : l10n.webStopFailed);
    } else {
      _showSnack(enable ? l10n.webRunning : l10n.webStopped);
    }
  }

  void _showSnack(String message) {
    // Defensive: the screen renders inside the shell Scaffold in production,
    // but must not crash when embedded without one.
    final messenger = ScaffoldMessenger.maybeOf(context);
    if (messenger == null) return;
    messenger
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _copyUrl() async {
    final l10n = AppLocalizations.of(context);
    await Clipboard.setData(ClipboardData(text: widget.bridge.webService.url));
    if (!mounted) return;
    _showSnack(l10n.webUrlCopied);
  }

  (String, StatusBadgeVariant) _stateVisual(AppLocalizations l10n, WebServiceVm web) {
    if (web.running) return (l10n.webStateRunning, StatusBadgeVariant.online);
    if (web.enabled) return (l10n.webStateStopped, StatusBadgeVariant.warning);
    return (s1(l10n.localeName, 'webDisabled'), StatusBadgeVariant.unknown);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final web = widget.bridge.webService;
    final (stateLabel, stateVariant) = _stateVisual(l10n, web);

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  l10n.webServiceTitle,
                  style: Theme.of(context).textTheme.titleLarge?.copyWith(
                        fontWeight: FontWeight.w900,
                        letterSpacing: -0.5,
                      ),
                ),
              ),
              IconButton.outlined(
                key: const Key('web-refresh'),
                onPressed: _refreshing ? null : _refresh,
                tooltip: l10n.genericRefresh,
                icon: _refreshing
                    ? const SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.refresh_rounded, size: TolbaSizes.iconMd),
              ),
            ],
          ),
          const SizedBox(height: 4),
          Text(
            l10n.webServiceSubtitle,
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
          ),
          const SizedBox(height: 16),
          // Status + control.
          StaggeredEntrance(
            index: 0,
            child: SectionCard(
              title: web.running ? l10n.webRunning : l10n.webStopped,
              accentHairline: true,
              trailing: StatusBadge(label: stateLabel, variant: stateVariant),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  // The service is plain HTTP: said next to the switch that turns it on.
                  InlineBanner(
                    key: const Key('web-http-warning'),
                    variant: InlineBannerVariant.warning,
                    message: l10n.webHttpWarning,
                  ),
                  const SizedBox(height: 10),
                  PremiumButton(
                    key: const Key('web-toggle'),
                    onPressed: _busy ? null : _toggle,
                    label: _busy
                        ? l10n.genericLoading
                        : (web.running ? l10n.webStop : l10n.webStart),
                    icon: web.running
                        ? Icons.stop_circle_outlined
                        : Icons.play_circle_outline_rounded,
                  ),
                  const SizedBox(height: 10),
                  Text(
                    s1(l10n.localeName, 'webControlHint'),
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                ],
              ),
            ),
          ),
          // Honest degradation: this build cannot reach the V2 web methods.
          if (_lastResult != null && !_lastResult!.available) ...[
            const SizedBox(height: 12),
            InlineBanner(
              variant: InlineBannerVariant.warning,
              message: l10n.bridgeFeatureUnavailable,
            ),
          ] else if (_lastFailedText != null) ...[
            const SizedBox(height: 12),
            InlineBanner(
              variant: InlineBannerVariant.critical,
              message: _lastFailedText!,
            ),
          ],
          const SizedBox(height: 16),
          // Connection details — real values only; unknown port stays unknown.
          StaggeredEntrance(
            index: 1,
            child: SectionCard(
              title: l10n.webUrlLabel,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  InfoTile(
                    key: const Key('web-url-tile'),
                    label: l10n.webUrlLabel,
                    value: web.url.isEmpty ? l10n.genericUnknown : web.url,
                    mono: true,
                    onCopy: web.url.isEmpty ? null : _copyUrl,
                    copyTooltip: l10n.webCopyUrl,
                  ),
                  InfoTile(
                    label: l10n.webPortLabel,
                    value: web.port != null ? '${web.port}' : l10n.genericUnknown,
                    mono: true,
                  ),
                  InfoTile(
                    label: l10n.webClients(web.connectedClients).split(':').first.trim(),
                    value: '${web.connectedClients}',
                    mono: true,
                  ),
                  InfoTile(
                    label: l10n.webLastFile(web.lastInboundFile.isNotEmpty
                            ? web.lastInboundFile
                            : l10n.webLastFileNone)
                        .split(':')
                        .first
                        .trim(),
                    value: web.lastInboundFile.isNotEmpty
                        ? web.lastInboundFile
                        : l10n.webLastFileNone,
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          // Pairing hint from the arb.
          InlineBanner(
            variant: InlineBannerVariant.info,
            message: l10n.webPairingHint,
          ),
        ],
      ),
    );
  }
}
