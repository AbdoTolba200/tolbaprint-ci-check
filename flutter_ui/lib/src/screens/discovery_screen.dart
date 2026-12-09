import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/numeral_style.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/banner.dart';
import '../widgets/gradient_hero.dart';
import '../widgets/motion.dart';
import '../widgets/network_trust_gate.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/printer_card.dart';
import '../widgets/section_card.dart';
import '../widgets/timeline_card.dart';
import 's1_strings.dart';

/// Advanced discovery — a live, honest view of the real scan pipeline:
/// per-stage tracker (bridge `discovery.stages`, rendered only when the host
/// actually sends them), truthful counters, stop control while a scan is
/// logically running, and the real failure text when the core reports one.
class DiscoveryScreen extends StatefulWidget {
  const DiscoveryScreen({super.key, required this.bridge, required this.setSection});
  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<DiscoveryScreen> createState() => _DiscoveryScreenState();
}

class _DiscoveryScreenState extends State<DiscoveryScreen> {
  bool _stopInFlight = false;
  bool _startInFlight = false;
  bool _scanRequestedHere = false;

  /// Channel calls that gate a button must never outlive this budget — a
  /// wedged native call otherwise disables the control forever.
  static const Duration _opTimeout = Duration(seconds: 20);

  @override
  void initState() {
    super.initState();
    widget.bridge.addListener(_onBridgeChanged);
  }

  @override
  void didUpdateWidget(covariant DiscoveryScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.bridge != widget.bridge) {
      oldWidget.bridge.removeListener(_onBridgeChanged);
      widget.bridge.addListener(_onBridgeChanged);
    }
  }

  @override
  void dispose() {
    widget.bridge.removeListener(_onBridgeChanged);
    super.dispose();
  }

  void _onBridgeChanged() {
    if (mounted) setState(() {});
  }

  DiscoveryProgressVm get _progress => widget.bridge.discovery;

  bool get _scanning => _progress.phase == 'scanning';

  /// A phase is a settled terminal failure only when the core says so — the
  /// message text is always the REAL one from the bridge, never rewritten.
  bool get _phaseFailed {
    final phase = _progress.phase.toLowerCase();
    return phase == 'failed' || phase == 'error';
  }

  bool get _phaseDisconnected => _progress.phase.toLowerCase() == 'disconnected';

  Future<void> _startScan() async {
    // Double-tap guard: the button disables itself only on the next rebuild,
    // so two taps inside that window must not fire two channel calls.
    if (_startInFlight || _scanning) return;
    setState(() {
      _startInFlight = true;
      _scanRequestedHere = true;
    });
    try {
      // Rows 42.3/42.4: ask about the network first. No answer from the host never blocks here.
      final trusted = await ensureNetworkTrusted(context, widget.bridge, AppLocalizations.of(context).localeName);
      if (!trusted) return;
      await widget.bridge
          .startDiscovery()
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('startDiscovery timed out'));
    } catch (_) {
      // The bridge surfaces its own failure state on the next tick; here we
      // only tell the user the request was cancelled locally so the button
      // never looks dead.
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(s1(AppLocalizations.of(context).localeName, 'opTimeout'))),
        );
      }
    } finally {
      if (mounted) setState(() => _startInFlight = false);
    }
    // Outside the try: the sweep's own answer must not be mistaken for a failed
    // request, and a timeout already spoke for itself.
    _reportSweepOutcome();
  }

  /// Spec 42.4/H9: a sweep that was refused, or that stopped before the end of
  /// the range, is not an empty network. The host says which one it was; this
  /// only gives it the user's language.
  void _reportSweepOutcome() {
    final outcome = widget.bridge.lastScanOutcome;
    if (!mounted || outcome == null || outcome.isQuiet) return;
    final lang = AppLocalizations.of(context).localeName;
    final text = outcome.truncated
        ? s1SweepTruncated(lang, outcome.notReached, outcome.hostsInRange)
        : s1ScanRefusal(lang, outcome.refusalCode);
    if (text.isEmpty) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> _stopScan() async {
    if (_stopInFlight) return;
    setState(() => _stopInFlight = true);
    BridgeOpResult? result;
    Object? failure;
    try {
      result = await widget.bridge
          .stopDiscovery()
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('stopDiscovery timed out'));
    } catch (e) {
      // try/finally guarantees the busy flag resets on EVERY path — a hung
      // stop must not leave the stop button disabled forever.
      failure = e;
    }
    if (!mounted) return;
    setState(() => _stopInFlight = false);
    final l10n = AppLocalizations.of(context);
    if (failure != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(s1(l10n.localeName, 'opTimeout'))),
      );
    } else if (!result!.available) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(l10n.bridgeFeatureUnavailable)),
      );
    } else if (result.ok) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(PrintersClusterStrings.of(context, 'scanStopRequested'))),
      );
    }
    // A failed stop keeps the honest error the next tick surfaces in
    // [DiscoveryProgressVm.message] — no invented copy here.
  }

  String _stageLabel(AppLocalizations l10n, DiscoveryStageVm stage) {
    final id = stage.id.toLowerCase().replaceAll(RegExp(r'[^a-z]'), '');
    if (id.contains('subnet')) return l10n.stageSubnet;
    if (id.contains('mdns')) return l10n.stageMdns;
    if (id.contains('wifi')) return l10n.stageWifiDirect;
    if (id.contains('bluetooth') || id == 'bt') return l10n.stageBluetooth;
    if (id.contains('usb')) return l10n.stageUsb;
    if (id.contains('hard')) return l10n.stageHardening;
    if (id.contains('enrich') || id.contains('identity')) return l10n.stageEnrichment;
    return stage.label.isNotEmpty ? stage.label : stage.id;
  }

  static final RegExp _arabicLetters = RegExp(r'[\u0600-\u06FF]');

  bool _showsHostMessage(AppLocalizations l10n, String message) {
    if (message.trim().isEmpty) return false;
    return l10n.localeName == 'ar' || !_arabicLetters.hasMatch(message);
  }

  /// The localized line for the host's messageKey. An unknown or absent key gives null: nothing is guessed.
  String? _keyedMessage(AppLocalizations l10n, DiscoveryProgressVm p) {
    switch (p.messageKey) {
      case 'idle_no_printers':
        return l10n.discMsgIdleNoPrinters;
      case 'idle_has_printers':
        return l10n.discMsgIdleHasPrinters;
      case 'connected':
        return l10n.discMsgConnected;
      case 'scan_done':
        return l10n.discMsgScanDone;
      case 'scan_failed':
        return l10n.discMsgScanFailed;
      case 'disconnected':
        return l10n.discMsgDisconnected;
    }
    return null;
  }

  /// Banner text: the keyed sentence and nothing else. The host's failure text is never pasted
  /// after it, because that text is a `PlatformException(...)` string, not a sentence. See
  /// [_timelineItems] for where it goes.
  String _bannerText(AppLocalizations l10n, DiscoveryProgressVm p) {
    final keyed = _keyedMessage(l10n, p);
    if (keyed != null) return keyed;
    final detail = p.messageDetail;
    return _showsHostMessage(l10n, p.message) ? p.message : (detail ?? '');
  }

  /// The timeline card's items: the host's own progress timeline, plus the raw failure text when a
  /// keyed line took its place in the banner. Nothing is deleted; it moves to the surface built for
  /// it, where the user reads it only if they open the timeline.
  List<String> _timelineItems(AppLocalizations l10n, DiscoveryProgressVm p) {
    final detail = p.messageDetail;
    if (_keyedMessage(l10n, p) == null) return p.timeline;
    if (detail == null || detail.trim().isEmpty) return p.timeline;
    return [...p.timeline, detail];
  }

  String _stageStateLabel(AppLocalizations l10n, String state) => switch (state) {
        'running' => l10n.stageStateRunning,
        'completed' => l10n.stageStateCompleted,
        'failed' => l10n.stageStateFailed,
        'skipped' => l10n.stageStateSkipped,
        _ => l10n.stageStatePending,
      };

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final progress = _progress;
    final stages = progress.stages; // null on hosts without stage payloads
    final failedStages = stages?.where((s) => s.state == 'failed').toList(growable: false);
    final failedStage = (failedStages == null || failedStages.isEmpty) ? null : failedStages.first;
    final scanSettled = _scanRequestedHere && !_scanning;
    final timelineItems = _timelineItems(l10n, progress);

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          // Hero: real phase + real message + current target (or honest
          // "unavailable" when the core reports none).
          GradientHeroCard(
            leadingIcon: Icons.radar_rounded,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  l10n.discTitle,
                  style: const TextStyle(
                    color: Colors.white,
                    fontWeight: FontWeight.w900,
                    fontSize: 19,
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  l10n.discSubtitle,
                  style: TextStyle(
                    color: Colors.white.withValues(alpha: 0.85),
                    fontSize: 12.5,
                  ),
                ),
                const SizedBox(height: 14),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: Colors.white.withValues(alpha: 0.18),
                    borderRadius: BorderRadius.circular(100),
                  ),
                  child: Text(
                    l10n.discCurrentPhase(isolateValue(progress.phase)),
                    style: const TextStyle(color: Colors.white, fontSize: 11.5, fontWeight: FontWeight.w800),
                  ),
                ),
                const SizedBox(height: 10),
                // The host's own message. A message in a script the app is not showing (an Arabic
                // line under the English locale) is left out, not translated or guessed at.
                if ((_keyedMessage(l10n, progress) ?? (_showsHostMessage(l10n, progress.message) ? progress.message : '')).isNotEmpty)
                  Text(
                    _keyedMessage(l10n, progress) ?? progress.message,
                    key: const ValueKey('disc-host-message'),
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.95),
                      fontSize: 13,
                      height: 1.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                if (progress.currentTarget.isNotEmpty) ...[
                  const SizedBox(height: 6),
                  Text(
                    l10n.discCurrentTarget(isolateValue(progress.currentTarget)),
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.75),
                      fontSize: 12,
                    ),
                  ),
                ] else ...[
                  const SizedBox(height: 6),
                  Text(
                    l10n.discCurrentTarget(l10n.discTargetUnavailable),
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.6),
                      fontSize: 12,
                    ),
                  ),
                ],
                if (_scanning) ...[
                  const SizedBox(height: 14),
                  LinearProgressIndicator(
                    semanticsLabel: l10n.discCurrentPhase(progress.phase),
                    minHeight: 4,
                    color: Colors.white,
                    backgroundColor: Colors.white24,
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 20),

          // Truthful counters — animated count-up, no fabricated progress.
          _CountTiles(
            numerals: widget.bridge.numerals.value,
            tiles: [
              (label: l10n.discScanned, value: progress.scannedCount, icon: Icons.lan_outlined, emphasized: false),
              (label: l10n.discCandidates, value: progress.candidateCount, icon: Icons.device_hub_outlined, emphasized: false),
              (label: l10n.discConfirmed, value: progress.confirmedCount, icon: Icons.print, emphasized: true),
            ],
          ),
          const SizedBox(height: 20),

          // Controls: start / real stop while the scan is logically running.
          // Stacked full-width (never side-by-side) so the long Arabic labels
          // always fit the premium button.
          PremiumButton(
            onPressed: _scanning ? null : _startScan,
            label: l10n.discStartScan,
            icon: Icons.radar_rounded,
          ),
          if (_scanning) ...[
            const SizedBox(height: 12),
            SizedBox(
              width: double.infinity,
              child: OutlinedButton.icon(
                style: OutlinedButton.styleFrom(
                  foregroundColor: TolbaColors.error,
                  side: const BorderSide(color: TolbaColors.error),
                ),
                onPressed: _stopInFlight ? null : _stopScan,
                icon: _stopInFlight
                    ? const SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.stop_rounded),
                label: Text(PrintersClusterStrings.of(context, 'stopScan')),
              ),
            ),
          ],
          const SizedBox(height: 10),

          // Existing navigation behavior to the results list (kept).
          OutlinedButton.icon(
            onPressed: () => widget.setSection(AppSection.discoveryResults),
            icon: const Icon(Icons.view_agenda_outlined),
            label: Text(l10n.discOpenResults),
          ),
          const SizedBox(height: 20),

          // Honest failure banners: the localized sentence for the host's messageKey, and nothing
          // else. The host's own failure text (a bridge exception, a Kotlin class name) is not a
          // sentence for a person to read; it goes to the timeline card below instead.
          if (_phaseFailed)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: InlineBanner(
                variant: InlineBannerVariant.critical,
                message: _bannerText(l10n, progress),
              ),
            )
          else if (_phaseDisconnected)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: InlineBanner(
                variant: InlineBannerVariant.critical,
                message: _bannerText(l10n, progress),
              ),
            ),
          if (failedStage != null)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: InlineBanner(
                variant: InlineBannerVariant.warning,
                message: [
                  _stageLabel(l10n, failedStage),
                  if (failedStage.detail.isNotEmpty) failedStage.detail,
                ].join(': '),
              ),
            ),
          if (scanSettled && !_phaseFailed && !_phaseDisconnected)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: InlineBanner(
                variant: InlineBannerVariant.info,
                icon: Icons.task_alt_rounded,
                message: PrintersClusterStrings.of(context, 'scanComplete'),
              ),
            ),

          // Stage tracker — rendered ONLY when the host carries stages (M3).
          // No synthetic tracker for hosts without them.
          if (stages != null && stages.isNotEmpty) ...[
            SectionCard(
              title: PrintersClusterStrings.of(context, 'stageTrackerTitle'),
              subtitle: l10n.discCurrentPhase(isolateValue(progress.phase)),
              accentHairline: true,
              child: Column(
                children: [
                  for (var i = 0; i < stages.length; i++)
                    StaggeredEntrance(
                      index: i,
                      child: _StageRow(
                        stage: stages[i],
                        label: _stageLabel(l10n, stages[i]),
                        stateLabel: _stageStateLabel(l10n, stages[i].state),
                        devicesLabel: (count) => l10n.stageDevicesFound(count),
                      ),
                    ),
                ],
              ),
            ),
            const SizedBox(height: 16),
          ],

          TimelineCard(
            title: l10n.discTimelineTitle,
            items: timelineItems.isEmpty
                ? const ['No discovery timeline events yet.']
                : timelineItems,
          ),
          const SizedBox(height: 24),
        ],
      ),
    );
  }
}

/// One pipeline stage row: state icon (pending dim / running spinner /
/// completed check + device chip / failed error tint / skipped dim check),
/// localized label, real detail text and the REAL device count chip.
class _StageRow extends StatelessWidget {
  const _StageRow({
    required this.stage,
    required this.label,
    required this.stateLabel,
    required this.devicesLabel,
  });

  final DiscoveryStageVm stage;
  final String label;
  final String stateLabel;
  final String Function(int count) devicesLabel;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final muted = scheme.onSurfaceVariant;

    final Widget icon;
    Color stateColor = muted;
    switch (stage.state) {
      case 'running':
        icon = const SizedBox(
          width: 18,
          height: 18,
          child: CircularProgressIndicator(strokeWidth: 2.2),
        );
        stateColor = TolbaColors.primary;
        break;
      case 'completed':
        icon = const Icon(Icons.check_circle_rounded, size: 20, color: TolbaColors.success);
        stateColor = TolbaColors.success;
        break;
      case 'failed':
        icon = Container(
          width: 22,
          height: 22,
          decoration: BoxDecoration(
            color: TolbaColors.error.withValues(alpha: 0.14),
            shape: BoxShape.circle,
          ),
          child: const Icon(Icons.error_outline_rounded, size: 16, color: TolbaColors.error),
        );
        stateColor = TolbaColors.error;
        break;
      case 'skipped':
        icon = Icon(Icons.check_rounded, size: 20, color: muted.withValues(alpha: 0.55));
        break;
      default: // pending
        icon = Icon(Icons.radio_button_unchecked_rounded, size: 20, color: muted.withValues(alpha: 0.5));
    }

    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 7),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.only(top: 2),
            child: AnimatedSwitcher(
              duration: TolbaMotion.of(context, TolbaMotion.fast),
              child: KeyedSubtree(key: ValueKey(stage.state), child: icon),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        label,
                        style: Theme.of(context).textTheme.titleSmall?.copyWith(
                              fontWeight: FontWeight.w800,
                            ),
                      ),
                    ),
                    Text(
                      stateLabel,
                      style: Theme.of(context).textTheme.labelSmall?.copyWith(color: stateColor),
                    ),
                  ],
                ),
                if (stage.detail.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 2),
                    child: Text(
                      stage.detail,
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ),
              ],
            ),
          ),
          if (stage.state == 'completed' && stage.deviceCount > 0) ...[
            const SizedBox(width: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              decoration: BoxDecoration(
                color: TolbaColors.success.withValues(alpha: 0.12),
                borderRadius: BorderRadius.circular(100),
              ),
              child: Text(
                devicesLabel(stage.deviceCount),
                style: TextStyle(
                  fontSize: 10.5,
                  fontWeight: FontWeight.w800,
                  color: TolbaColors.positiveTextOf(context),
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

/// Truthful count tile — the number comes straight from the bridge VM and
/// counts up to it; nothing is synthesized while the value is 0.
/// The three counters. Side by side when every label's longest word fits its tile at the current width and
/// text size; otherwise stacked full width, so a word is never broken in the middle ("Confirme" / "d").
class _CountTiles extends StatelessWidget {
  const _CountTiles({required this.tiles, required this.numerals});

  final List<({String label, int value, IconData icon, bool emphasized})> tiles;
  final NumeralStyle numerals;

  static const double _gap = 12;
  // _CountTile padding (14 each side) plus its 1 dp border each side.
  static const double _tileChrome = 14 * 2 + 2;

  bool _fitsSideBySide(BuildContext context, double width) {
    final style = Theme.of(context).textTheme.bodySmall;
    final inner = (width - _gap * (tiles.length - 1)) / tiles.length - _tileChrome;
    for (final t in tiles) {
      for (final word in t.label.split(RegExp(r'\s+'))) {
        if (word.isEmpty) continue;
        final painter = TextPainter(
          text: TextSpan(text: word, style: style),
          textDirection: Directionality.of(context),
          textScaler: MediaQuery.textScalerOf(context),
        )..layout();
        if (painter.width > inner) return false;
      }
    }
    return true;
  }

  @override
  Widget build(BuildContext context) {
    Widget tile(({String label, int value, IconData icon, bool emphasized}) t) =>
        _CountTile(label: t.label, value: t.value, icon: t.icon, emphasized: t.emphasized, numerals: numerals);
    return LayoutBuilder(
      builder: (context, constraints) {
        if (_fitsSideBySide(context, constraints.maxWidth)) {
          return Row(
            children: [
              for (var i = 0; i < tiles.length; i++) ...[
                if (i > 0) const SizedBox(width: _gap),
                Expanded(child: tile(tiles[i])),
              ],
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            for (var i = 0; i < tiles.length; i++) ...[
              if (i > 0) const SizedBox(height: _gap),
              tile(tiles[i]),
            ],
          ],
        );
      },
    );
  }
}

class _CountTile extends StatelessWidget {
  const _CountTile({
    required this.label,
    required this.value,
    required this.icon,
    this.emphasized = false,
    this.numerals = NumeralStyle.western,
  });

  final String label;
  final int value;
  final IconData icon;
  final bool emphasized;
  final NumeralStyle numerals;

  @override
  Widget build(BuildContext context) {
    final color = emphasized ? TolbaColors.success : TolbaColors.primary;
    // One spoken item, label then value, instead of a bare number and a separate label.
    return Semantics(
      label: label,
      value: applyNumerals('$value', numerals),
      excludeSemantics: true,
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.45),
          borderRadius: BorderRadius.circular(TolbaRadius.lg),
          border: Border.all(
            color: Theme.of(context).colorScheme.outlineVariant.withValues(alpha: 0.4),
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(icon, size: 20, color: color),
            const SizedBox(height: 8),
            CountUpText(
              value: value,
              numerals: numerals,
              style: Theme.of(context).textTheme.titleLarge?.copyWith(
                    fontWeight: FontWeight.w900,
                    letterSpacing: -0.5,
                  ),
            ),
            const SizedBox(height: 2),
            // Wraps: the full label shows at 320 dp and at large text sizes (it used to end in an ellipsis).
            Text(
              label,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
        ),
      ),
    );
  }
}
