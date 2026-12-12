import '../models/document_name_words.dart';
import '../models/numeral_style.dart';
import 'dart:async';
import 'dart:io' show File;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../widgets/printer_distance_card.dart';
import '../widgets/printer_location_widgets.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/diagnostic_row.dart';
import '../widgets/empty_state.dart';
import '../widgets/photo_source_label.dart';
import '../widgets/live_status_line.dart';
import '../widgets/printer_card.dart'
    show PrinterVisual, kPrinterImageAspect;
import '../widgets/printer_credentials_card.dart';
import '../widgets/printer_visual_panel.dart';
import 'camera_error_flow_screen.dart';
import 'model_from_photo_screen.dart';
import '../models/model_match.dart';
import 'capabilities_screen.dart';
import '../widgets/skeleton.dart';
import '../widgets/status_badge.dart';
import '../widgets/status_chip.dart';
import '../widgets/catalog_profile_card.dart';
import '../widgets/classification_why_card.dart';
import '../widgets/catalog_provenance_card.dart';
import '../widgets/derived_identity_card.dart';
import '../widgets/print_refusal.dart';
import '../widgets/supplies_panel.dart';
import '../widgets/held_jobs_section.dart';
import '../widgets/tls_pin_card.dart';
import '../models/host_message_words.dart';
import 'live_job_screen.dart';
import 'preview_screen.dart';
import 'print_confirm_screen.dart';
import 'print_setup_screen.dart';
import 'print_source_screen.dart';
import 'test_page_screen.dart';
import '../widgets/empty_hints.dart';
import '../widgets/bidi_text.dart';
import '../widgets/field_label.dart';

/// SCREEN 06/07 — Printer Details. The flagship console: identity hero with
/// real actions (refresh / print / test page / favorite / default), then five
/// tabs — Overview (visual intelligence canvas), Supplies, Capabilities
/// (real getPrinterCapabilities), Diagnostics (domains[7] + suggested steps)
/// and Jobs (this printer's history, tap → live job).
///
/// Defect fixed: async loads are MEMOIZED per printer id (profile +
/// capabilities + diagnostics + details fetched once), so rebuilds (tab
/// switches, bridge ticks, theme changes) never re-fetch. Explicit refresh
/// invalidates the memo.
class PrinterDetailsScreen extends StatefulWidget {
  const PrinterDetailsScreen(
      {super.key,
      required this.bridge,
      this.setSection,
      this.modelMatcher});

  final TolbaBridge bridge;

  /// Matcher behind "Identify the model from a photo" (rows 52.11/52.12). Null
  /// uses the label matcher (text reader + catalog); tests inject another.
  final ModelMatcher? modelMatcher;

  /// Shell section navigation (print flow / live job). Optional so existing
  /// call sites keep compiling; when absent the flow is pushed as routes.
  final void Function(AppSection section)? setSection;

  @override
  State<PrinterDetailsScreen> createState() => _PrinterDetailsScreenState();
}

class _PrinterDetailsScreenState extends State<PrinterDetailsScreen> {
  // ---- Memoized async loads (the old FutureBuilder re-fetch defect) ----
  String? _bundleId;
  int _revision = 0;
  Future<_DetailsBundle>? _bundle;
  Future<PviImageVm?>? _heroImageFuture;

  // ---- Per-action busy state (refresh / test page) ----
  final Set<String> _busy = <String>{};
  Timer? _autoRefreshTimer;
  bool _autoRefreshInFlight = false;
  // When the last probe (manual or automatic) finished, for the hero's live
  // status line. Null until the first one completes in this visit.
  DateTime? _lastCheckedAt;

  @override
  void initState() {
    super.initState();
    // Details is a live console: refresh the fused bundle periodically while
    // visible, but keep the cadence bounded so a flaky printer cannot create
    // a request storm. Manual refresh remains available for an immediate probe.
    _autoRefreshTimer = Timer.periodic(const Duration(seconds: 30), (_) {
      _backgroundRefresh();
    });
    // 50.18: the fused bundle carries the capability rows, so a sweep that changed them makes
    // those rows stale. The 30s cadence above would catch it eventually; this catches it at the
    // moment the bridge says the facts moved.
    widget.bridge.capabilityTick.addListener(_onCapabilitiesChanged);
  }

  void _onCapabilitiesChanged() {
    if (mounted) _invalidate();
  }

  Future<void> _backgroundRefresh() async {
    if (!mounted || _autoRefreshInFlight || _busy.isNotEmpty) return;
    final printerId = widget.bridge.selectedPrinterId;
    if (printerId == null ||
        printerId.isEmpty ||
        widget.bridge.printerById(printerId) == null) {
      return;
    }
    setState(() => _autoRefreshInFlight = true);
    try {
      await widget.bridge
          .rescanPrinter(printerId)
          .timeout(const Duration(seconds: 20));
      if (mounted && widget.bridge.selectedPrinterId == printerId) {
        _lastCheckedAt = DateTime.now();
        _invalidate();
      }
    } catch (_) {
      // The snapshot remains visible with its existing timestamp; background
      // refresh must never replace it with a fabricated offline state/banner.
    } finally {
      _autoRefreshInFlight = false;
      if (mounted) setState(() {});
    }
  }

  @override
  void dispose() {
    widget.bridge.capabilityTick.removeListener(_onCapabilitiesChanged);
    _autoRefreshTimer?.cancel();
    super.dispose();
  }

  // ---- Optimistic favorite/default flags (reconciled with bridge truth) ----
  bool? _optFavorite;
  bool? _optDefault;

  Future<_DetailsBundle> _load(String printerId) {
    // Watchdog for the whole fused bundle: a wedged channel must surface as
    // the honest load-failed state (with retry), never an eternal skeleton.
    return _loadInner(printerId).timeout(const Duration(seconds: 20));
  }

  Future<_DetailsBundle> _loadInner(String printerId) async {
    final profileF = widget.bridge.getPrinterVisualProfile(printerId);
    final capabilitiesF = widget.bridge.getPrinterCapabilities(printerId);
    final diagnosticsF = widget.bridge.getPrinterDiagnostics(printerId);
    final detailsF =
        widget.bridge.detailsFor(printerId); // may throw (unknown id)
    final profile = await profileF;
    final capabilities = await capabilitiesF;
    final diagnostics = await diagnosticsF;
    final details = await detailsF;
    return _DetailsBundle(
      details: details,
      profile: profile,
      capabilities: capabilities,
      diagnostics: diagnostics,
    );
  }

  /// One memoized bundle per printer id; refreshed only via [_invalidate].
  /// The hero thumb derives from the SAME future (no second fetch).
  Future<_DetailsBundle> _ensureBundle(String printerId) {
    if (_bundle == null || _bundleId != printerId) {
      _bundleId = printerId;
      _optFavorite = null;
      _optDefault = null;
      final future = _load(printerId);
      _bundle = future;
      _heroImageFuture = future
          .then((bundle) => (bundle.profile.ok &&
                  bundle.profile.image?.source.toLowerCase() != 'none')
              ? bundle.profile.image
              : null)
          .catchError((Object _) => null);
    }
    return _bundle!;
  }

  void _invalidate() {
    final id = _bundleId;
    setState(() {
      _revision++;
      if (id != null) {
        final future = _load(id);
        _bundle = future;
        _heroImageFuture = future
            .then((bundle) => (bundle.profile.ok &&
                    bundle.profile.image?.source.toLowerCase() != 'none')
                ? bundle.profile.image
                : null)
            .catchError((Object _) => null);
      }
    });
  }

  void _snack(BuildContext context, String message) {
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  void _reportFailure(BuildContext context,
      {required bool available, String error = '', String message = ''}) {
    if (!available) {
      _snack(context, PviStrings.of(context, 'featureUnavailable'));
      return;
    }
    final detail =
        [error, message].where((e) => e.trim().isNotEmpty).join(' — ');
    _snack(
      context,
      detail.isEmpty
          ? PviStrings.of(context, 'opFailed')
          : '${PviStrings.of(context, 'opFailed')}: $detail',
    );
  }

  // -----------------------------------------------------------------------
  // Actions (real bridge methods, real results/errors in snackbars)
  // -----------------------------------------------------------------------

  /// Spec §5.1: let the user set (or remove) their own photo of the printer.
  Future<void> _photoMenu(BuildContext context, PrinterSummaryVm printer) async {
    final ar = Localizations.localeOf(context).languageCode == 'ar';
    // What the hero shows right now, so the sheet can say where it comes from.
    String currentSource = 'none';
    try {
      currentSource = (await _heroImageFuture)?.source ?? 'none';
    } catch (_) {}
    if (!context.mounted) return;
    final choice = await showModalBottomSheet<String>(
      context: context,
      builder: (ctx) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              key: const ValueKey('printer-photo-current'),
              dense: true,
              leading: const Icon(Icons.image_outlined),
              title: Text(ar ? 'الصورة الحالية' : 'Current image'),
              subtitle: Text(photoSourceLabel(ar: ar, source: currentSource)),
            ),
            const Divider(height: 1),
            ListTile(
              key: const ValueKey('printer-photo-pick'),
              leading: const Icon(Icons.photo_library_rounded),
              title: Text(ar ? 'اختيار صورة من المعرض' : 'Choose a photo from gallery'),
              subtitle: Text(ar
                  ? 'تُعرض صورتك عندما لا يجد التطبيق صورة تلقائيًا'
                  : 'Shown when the app cannot find an image automatically'),
              onTap: () => Navigator.of(ctx).pop('pick'),
            ),
            ListTile(
              key: const ValueKey('printer-photo-clear'),
              leading: const Icon(Icons.auto_fix_high_rounded),
              title: Text(ar ? 'استخدام الصورة التلقائية' : 'Use the automatic image'),
              // Only meaningful while a user photo is set.
              enabled: canClearUserPhoto(currentSource),
              onTap: canClearUserPhoto(currentSource)
                  ? () => Navigator.of(ctx).pop('clear')
                  : null,
            ),
          ],
        ),
      ),
    );
    if (choice == null || !context.mounted) return;
    if (choice == 'clear') {
      final cleared = await widget.bridge.clearPrinterImage(printer.id);
      if (mounted) _invalidate();
      if (context.mounted) {
        _snack(
          context,
          cleared
              ? (ar ? 'رجعت الصورة التلقائية' : 'The automatic image is back')
              : (ar ? 'تعذّر إزالة صورتك' : 'Could not remove your photo'),
        );
      }
      return;
    }
    final r = await widget.bridge.pickPrinterImage(printer.id);
    if (!mounted) return;
    if (r.ok) {
      _invalidate();
      if (context.mounted) {
        _snack(context, ar ? 'تم حفظ صورة الطابعة' : 'Printer photo saved');
      }
    } else if (!r.cancelled && context.mounted) {
      final msg = switch (r.error) {
        'IMAGE_TOO_LARGE' => ar ? 'الصورة كبيرة جدًا (الحد 6 ميجا)' : 'The image is too large (6 MB max)',
        'NOT_AN_IMAGE' => ar ? 'الملف المختار ليس صورة صالحة' : 'That file is not a valid image',
        _ => ar ? 'تعذّر حفظ الصورة' : 'Could not save the photo',
      };
      _snack(context, msg);
    }
  }

  /// Spec §15: rename the printer (the user's own display name).
  Future<void> _rename(BuildContext context, PrinterSummaryVm printer) async {
    final ar = Localizations.localeOf(context).languageCode == 'ar';
    // The dialog owns its controller: disposing one right after showDialog
    // returns runs while the route is still animating out.
    final name = await showDialog<String>(
      context: context,
      builder: (_) => _RenamePrinterDialog(ar: ar, initial: printer.displayName),
    );
    if (name == null || name == printer.displayName) return;
    if (name.isEmpty) {
      // Saving an empty name changes nothing: say so instead of closing silently.
      if (context.mounted) {
        _snack(context, ar ? 'لا يمكن أن يكون الاسم فارغًا' : 'The name cannot be empty');
      }
      return;
    }
    final result = await widget.bridge.renamePrinter(printer.id, name);
    if (!mounted || !context.mounted) return;
    if (result.ok) {
      _invalidate();
      _snack(context, ar ? 'تم تغيير الاسم' : 'Printer renamed');
    } else {
      _reportFailure(context,
          available: result.available,
          error: result.error,
          message: result.message);
    }
  }

  Future<void> _refresh(BuildContext context, PrinterSummaryVm printer) async {
    setState(() => _busy.add('refresh'));
    PrinterMutationResult result;
    try {
      // rescanPrinter gates the hero refresh button: bounded so a wedged
      // probe cannot leave the button disabled forever.
      result = await widget.bridge
          .rescanPrinter(printer.id)
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      result = PrinterMutationResult(
          available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    // Always re-fuse the visual profile + details after a re-probe (or its
    // failure), and ALWAYS release the busy flag.
    if (mounted) {
      if (result.ok) _lastCheckedAt = DateTime.now();
      _invalidate();
      setState(() => _busy.remove('refresh'));
    }
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context,
          available: result.available,
          error: result.error,
          message: result.message);
      return;
    }
    _snack(context, PviStrings.of(context, 'rescanSuccess'));
  }

  /// The hero "Test page" action opens the branded TestPageScreen (TolbaPrint
  /// Intelligent Printer Test & Diagnostic Report: 5 variants, real PDF
  /// preview, copies, canonical submission). The plain printTestPage text path
  /// stays on the bridge for other callers; everything else in this screen is
  /// untouched.
  void _testPage(BuildContext context, PrinterSummaryVm printer) {
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => TestPageScreen(
          bridge: widget.bridge,
          printer: printer,
          setSection: widget.setSection,
        ),
      ),
    );
  }

  Future<void> _toggleFavorite(
      BuildContext context, PrinterSummaryVm printer) async {
    if (_busy.contains('favorite')) return;
    final optimistic = !(_optFavorite ?? printer.isFavorite);
    setState(() {
      _optFavorite = optimistic;
      _busy.add('favorite');
    });
    ToggleFavoriteResult result;
    try {
      result = await widget.bridge
          .toggleFavorite(printer.id)
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      result = ToggleFavoriteResult(
          available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (mounted) {
      setState(() => _busy.remove('favorite'));
      if (result.ok) {
        _optFavorite = result.isFavorite;
      } else {
        _optFavorite = null; // revert to bridge truth
      }
      _invalidate();
    }
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context,
          available: result.available,
          error: result.error,
          message: result.message);
      return;
    }
    _snack(
      context,
      result.isFavorite
          ? PviStrings.of(context, 'favoriteAdded')
          : PviStrings.of(context, 'favoriteRemoved'),
    );
  }

  Future<void> _setDefault(
      BuildContext context, PrinterSummaryVm printer) async {
    if (_busy.contains('default')) return;
    setState(() => _busy.add('default'));
    BridgeOpResult result;
    try {
      result = await widget.bridge
          .setDefaultPrinter(printer.id)
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      result = BridgeOpResult(
          available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (mounted) {
      setState(() => _busy.remove('default'));
      if (result.ok) _optDefault = true;
      _invalidate();
    }
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context,
          available: result.available,
          error: result.error,
          message: result.message);
      return;
    }
    _snack(context, PviStrings.of(context, 'defaultPrinterSet'));
  }

  void _print(BuildContext context, PrinterSummaryVm printer) {
    widget.bridge.selectPrinter(printer.id);
    final setSection = widget.setSection;
    if (setSection != null) {
      setSection(AppSection.printSource);
      return;
    }
    // Fallback when the shell does not inject section navigation: run the
    // print flow as pushed routes (print source → preview → setup → confirm).
    final navigator = Navigator.of(context);
    navigator.push(
      MaterialPageRoute<void>(
        builder: (_) => PrintSourceScreen(
          bridge: widget.bridge,
          setSection: (section) => _forwardFlow(navigator, section),
        ),
      ),
    );
  }

  void _forwardFlow(NavigatorState navigator, AppSection section) {
    switch (section) {
      case AppSection.preview:
        navigator.pushReplacement(
          MaterialPageRoute<void>(
            builder: (_) => PreviewScreen(
              bridge: widget.bridge,
              setSection: (next) => _forwardFlow(navigator, next),
            ),
          ),
        );
        break;
      case AppSection.printSetup:
        navigator.pushReplacement(
          MaterialPageRoute<void>(
            builder: (_) => PrintSetupScreen(
              bridge: widget.bridge,
              setSection: (next) => _forwardFlow(navigator, next),
            ),
          ),
        );
        break;
      case AppSection.printConfirm:
        navigator.pushReplacement(
          MaterialPageRoute<void>(
            builder: (_) => PrintConfirmScreen(
              bridge: widget.bridge,
              setSection: (next) => _forwardFlow(navigator, next),
            ),
          ),
        );
        break;
      case AppSection.liveJob:
        navigator.pushAndRemoveUntil(
          MaterialPageRoute<void>(
            builder: (_) => LiveJobScreen(bridge: widget.bridge),
          ),
          (route) => route.isFirst,
        );
        break;
      default:
        break;
    }
  }

  void _openJob(BuildContext context, JobVm job) {
    widget.bridge.selectJob(job.id);
    final setSection = widget.setSection;
    if (setSection != null) {
      setSection(AppSection.liveJob);
      return;
    }
    Navigator.of(context).push(
      MaterialPageRoute<void>(
          builder: (_) => LiveJobScreen(bridge: widget.bridge)),
    );
  }

  // -----------------------------------------------------------------------

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: widget.bridge,
      builder: (context, _) {
        final selectedId = widget.bridge.selectedPrinterId;
        final targetId = selectedId ??
            (widget.bridge.printers.isNotEmpty
                ? widget.bridge.printers.first.id
                : '');

        if (targetId.isEmpty) {
          return Scaffold(
            body: SafeArea(
              child: EmptyState(
                icon: Icons.local_printshop_rounded,
                title: PviStrings.of(context, 'noPrinterSelected'),
                message: emptyHint(context, 'noPrinterSelected'),
              ),
            ),
          );
        }

        final printer = widget.bridge.printerById(targetId);
        if (printer == null) {
          return Scaffold(
            body: SafeArea(
              child: EmptyState(
                icon: Icons.search_off_rounded,
                title: PviStrings.of(context, 'noPrinterSelected'),
                message: 'id=$targetId',
              ),
            ),
          );
        }

        final favorite = _optFavorite ?? printer.isFavorite;
        final isDefault = _optDefault ?? printer.isDefault;

        return DefaultTabController(
          length: 5,
          child: Scaffold(
            appBar: AppBar(
              title: Text(
                printer.displayName,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              bottom: PreferredSize(
                preferredSize: const Size.fromHeight(kTextTabBarHeight),
                child: _FadeTabBar(
                tabs: [
                  Tab(text: PviStrings.of(context, 'tabOverview')),
                  Tab(text: PviStrings.of(context, 'tabSupplies')),
                  Tab(text: PviStrings.of(context, 'tabCapabilities')),
                  Tab(text: PviStrings.of(context, 'tabDiagnostics')),
                  Tab(text: PviStrings.of(context, 'tabJobs')),
                ],
                ),
              ),
            ),
            body: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                // The hero takes at most 55% of the height and scrolls inside that if it is taller (narrow
                // screen, large text), so the tab content below always keeps room and nothing overflows.
                ConstrainedBox(
                  constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.55),
                  child: SingleChildScrollView(
                    child: _buildHero(context, printer, favorite, isDefault),
                  ),
                ),
                Divider(
                  height: 1,
                  color: Theme.of(context).brightness == Brightness.dark
                      ? TolbaColors.darkBorder
                      : TolbaColors.border,
                ),
                Expanded(
                  child: FutureBuilder<_DetailsBundle>(
                    key: ValueKey('details-bundle-$targetId-$_revision'),
                    future: _ensureBundle(targetId),
                    builder: (context, snapshot) {
                      if (snapshot.connectionState == ConnectionState.waiting) {
                        return ListView(
                          padding: const EdgeInsets.all(20),
                          children: const [
                            SkeletonCard(lines: 3),
                            SizedBox(height: TolbaSpacing.md),
                            SkeletonCard(lines: 2),
                            SizedBox(height: TolbaSpacing.md),
                            SkeletonCard(lines: 2),
                          ],
                        );
                      }
                      if (snapshot.hasError || !snapshot.hasData) {
                        return EmptyState(
                          icon: Icons.cloud_off_rounded,
                          title: PviStrings.of(context, 'loadFailed'),
                          message: '${snapshot.error ?? ''}',
                          actionLabel: PviStrings.of(context, 'retry'),
                          onAction: _invalidate,
                          compact: true,
                        );
                      }
                      final bundle = snapshot.data!;
                      return TabBarView(
                        children: [
                          _OverviewTab(
                              bridge: widget.bridge,
                              printer: printer,
                              profile: bundle.profile,
                              modelMatcher: widget.modelMatcher),
                          _SuppliesTab(
                              printer: printer, profile: bundle.profile),
                          CapabilitiesPanel(
                            capabilities: bundle.capabilities,
                            legacyRows: bundle.details.capabilities,
                            onOpenStandalone: () {
                              Navigator.of(context).push(
                                MaterialPageRoute<void>(
                                  builder: (_) => CapabilitiesScreen(
                                    bridge: widget.bridge,
                                    printerId: printer.id,
                                  ),
                                ),
                              );
                            },
                          ),
                          _DiagnosticsTab(
                            bridge: widget.bridge,
                            diagnostics: bundle.diagnostics,
                            details: bundle.details,
                            numerals: widget.bridge.numerals.value,
                          ),
                          _JobsTab(
                            bridge: widget.bridge,
                            printer: printer,
                            onOpenJob: (job) => _openJob(context, job),
                          ),
                        ],
                      );
                    },
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  // -----------------------------------------------------------------------
  // Hero identity block
  // -----------------------------------------------------------------------

  Widget _buildHero(BuildContext context, PrinterSummaryVm printer,
      bool favorite, bool isDefault) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final busyRefresh = _busy.contains('refresh');
    final busyTestPage = _busy.contains('testPage');
    final busyFavorite = _busy.contains('favorite');
    final busyDefault = _busy.contains('default');
    final lastUpdate = widget.bridge.numeralText(_lastUpdateText(printer.lastSeenText));

    return Container(
      padding: const EdgeInsets.fromLTRB(20, 14, 20, 14),
      color: dark
          ? TolbaColors.darkSurface.withValues(alpha: 0.5)
          : Colors.white.withValues(alpha: 0.6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              _HeroThumb(printer: printer, imageFuture: _heroImageFuture),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      printer.catalogDisplayLabel.isNotEmpty
                          ? printer.catalogDisplayLabel
                          : printer.displayName,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context)
                          .textTheme
                          .titleMedium
                          ?.copyWith(fontWeight: FontWeight.w900),
                    ),
                    // No vendor/model line: the card title and the app bar
                    // already state the name, and a card does not repeat a name
                    // the surface above it has already given.

                    const SizedBox(height: 6),
                    Wrap(
                      spacing: 6,
                      runSpacing: 4,
                      children: [
                        StatusBadge(
                          label: _onlineLabel(printer.onlineState),
                          variant: _onlineVariant(printer.onlineState),
                          dense: true,
                        ),
                        // 51.106: the address and the protocol are rows in the network section below, drawn from the
                        // host's record with the words this screen has for them. A field the host recorded nothing for
                        // says so there instead of vanishing here.
                      ],
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          // 51.106: one network section, drawn from the host's own record, instead of a chip and a sentence built here.
          // Every fact the host recorded is shown, and every one it did not says so: a section that dropped the empty
          // lines would read as a printer with no network at all.
          Card(
            key: const Key('printer-network-section'),
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  BidiText(
                    hostMessageText(Localizations.localeOf(context).languageCode, 'network.title',
                        'Network'),
                    style: Theme.of(context)
                        .textTheme
                        .titleSmall
                        ?.copyWith(fontWeight: FontWeight.w800),
                  ),
                  const SizedBox(height: 8),
                  // One fact per block, each line wrapping on its own: at 320dp and 2x text a row of a label
                  // beside a chip is wider than the card, and the DiagnosticRow's own layout is built for a
                  // full-width tab, not for a card inside the hero.
                  for (final row in TolbaBridge.networkRowsFor(printer)) ...[
                    Column(
                      key: ValueKey('printer-network-${row.titleKey}'),
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        BidiText(
                          hostMessageText(
                              Localizations.localeOf(context).languageCode, row.titleKey, row.title),
                          style: Theme.of(context)
                              .textTheme
                              .bodyMedium
                              ?.copyWith(fontWeight: FontWeight.w800),
                        ),
                        const SizedBox(height: 2),
                        BidiText(
                          hostMessageText(Localizations.localeOf(context).languageCode,
                              row.technicalValueKey, row.technicalValue),
                          style: Theme.of(context).textTheme.bodyMedium,
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 4),
          // The refresh clock stays: it is this screen's own reading, not the printer's.
          Row(
            children: [
              Icon(Icons.schedule_rounded,
                  size: 13, color: Theme.of(context).colorScheme.outline),
              const SizedBox(width: 4),
              Expanded(
                child: BidiText(
                  '${PviStrings.of(context, 'lastUpdate')}: $lastUpdate',
                  style: Theme.of(context).textTheme.labelSmall,
                ),
              ),
            ],
          ),
          const SizedBox(height: TolbaSpacing.xs),
          LiveStatusLine(
            checking: busyRefresh || _autoRefreshInFlight,
            intervalSeconds: 30,
            lastCheckedAt: _lastCheckedAt,
          ),
          const SizedBox(height: 10),
          // Action row — real bridge ops with per-action busy states.
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              _HeroAction(
                label: PviStrings.of(context, 'actionRefresh'),
                icon: Icons.refresh_rounded,
                busy: busyRefresh,
                onPressed:
                    busyRefresh ? null : () => _refresh(context, printer),
              ),
              _HeroAction(
                label: Localizations.localeOf(context).languageCode == 'ar'
                    ? 'صورة الطابعة'
                    : 'Printer photo',
                icon: Icons.add_a_photo_rounded,
                onPressed: () => _photoMenu(context, printer),
              ),
              _HeroAction(
                label: PviStrings.of(context, 'actionPrint'),
                icon: Icons.print_rounded,
                onPressed: () => _print(context, printer),
              ),
              _HeroAction(
                label: PviStrings.of(context, 'actionTestPage'),
                icon: Icons.outbox_rounded,
                busy: busyTestPage,
                onPressed:
                    busyTestPage ? null : () => _testPage(context, printer),
              ),
              _HeroAction(
                label: PviStrings.of(context, 'actionFavorite'),
                icon: favorite ? Icons.star_rounded : Icons.star_border_rounded,
                iconColor: favorite ? TolbaColors.warning : null,
                busy: busyFavorite,
                onPressed: busyFavorite
                    ? null
                    : () => _toggleFavorite(context, printer),
              ),
              _HeroAction(
                label: Localizations.localeOf(context).languageCode == 'ar'
                    ? 'تغيير الاسم'
                    : 'Rename',
                icon: Icons.edit_rounded,
                onPressed: () => _rename(context, printer),
              ),
              if (!isDefault)
                _HeroAction(
                  label: PviStrings.of(context, 'actionDefault'),
                  icon: Icons.push_pin_outlined,
                  busy: busyDefault,
                  onPressed:
                      busyDefault ? null : () => _setDefault(context, printer),
                )
              else
                _HeroAction(
                  label: PviStrings.of(context, 'actionDefault'),
                  icon: Icons.push_pin_rounded,
                  iconColor: TolbaColors.primary,
                  onPressed: null,
                ),
            ],
          ),
        ],
      ),
    );
  }

  String _lastUpdateText(String lastSeenText) {
    final ms = parseLastSeenMillis(lastSeenText);
    if (ms != null) {
      final d = DateTime.fromMillisecondsSinceEpoch(ms);
      String two(int v) => v.toString().padLeft(2, '0');
      return '${d.year}-${two(d.month)}-${two(d.day)} ${two(d.hour)}:${two(d.minute)}';
    }
    return lastSeenText.isEmpty
        ? PviStrings.of(context, 'pviUnknown')
        : lastSeenText;
  }

  String _onlineLabel(String onlineState) => printerOnlineLabelFor(
        Localizations.localeOf(context).languageCode == 'ar',
        onlineState,
      );

  StatusBadgeVariant _onlineVariant(String onlineState) {
    final state = onlineState.toUpperCase();
    if (state == 'ONLINE' || state == 'READY') return StatusBadgeVariant.online;
    if (state.contains('OFFLINE') ||
        state.contains('UNREACHABLE') ||
        state.contains('ERROR') ||
        state.contains('FAILED')) {
      return StatusBadgeVariant.offline;
    }
    if (state.contains('BUSY') || state.contains('PRINTING'))
      return StatusBadgeVariant.warning;
    return StatusBadgeVariant.unknown;
  }
}

// ---------------------------------------------------------------------------
// Bundle + tabs
// ---------------------------------------------------------------------------

class _DetailsBundle {
  const _DetailsBundle({
    required this.details,
    required this.profile,
    this.capabilities,
    this.diagnostics,
  });

  final PrinterDetailsVm details;
  final VisualProfileVm profile;
  final Map<String, dynamic>? capabilities;
  final Map<String, dynamic>? diagnostics;
}

/// Overview = the visual intelligence canvas + component list + channel/tray
/// sections (all rendered by [PrinterVisualPanel]).
/// The five tabs do not fit a phone at 1.0, so the strip scrolls. A tab sliced
/// in half at the edge reads as a drawing fault, so the edge that still has tabs
/// behind it fades instead. Which edges fade comes from the strip's own scroll
/// metrics, so a strip that fits shows no fade at all.
class _FadeTabBar extends StatefulWidget {
  const _FadeTabBar({required this.tabs});

  final List<Widget> tabs;

  @override
  State<_FadeTabBar> createState() => _FadeTabBarState();
}

class _FadeTabBarState extends State<_FadeTabBar> {
  ScrollMetrics? _metrics;

  void _remember(ScrollMetrics metrics) {
    if (!mounted) return;
    final last = _metrics;
    if (last != null &&
        last.pixels == metrics.pixels &&
        last.maxScrollExtent == metrics.maxScrollExtent) {
      return;
    }
    // Metrics arrive during layout, so the repaint waits for the next frame.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) setState(() => _metrics = metrics);
    });
  }

  @override
  Widget build(BuildContext context) {
    final strip = TabBar(
      isScrollable: true,
      tabAlignment: TabAlignment.start,
      indicatorWeight: 3,
      labelStyle: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13),
      tabs: widget.tabs,
    );
    return NotificationListener<ScrollMetricsNotification>(
      onNotification: (n) {
        _remember(n.metrics);
        return false;
      },
      child: NotificationListener<ScrollNotification>(
        onNotification: (n) {
          _remember(n.metrics);
          return false;
        },
        child: _faded(strip),
      ),
    );
  }

  Widget _faded(Widget strip) {
    final metrics = _metrics;
    if (metrics == null || metrics.maxScrollExtent <= 0.5) return strip;
    final rtl = Directionality.of(context) == TextDirection.rtl;
    final atStart = metrics.pixels <= 0.5;
    final atEnd = metrics.pixels >= metrics.maxScrollExtent - 0.5;
    // The strip begins at the right edge in Arabic, so the side that can hide a
    // tab is not the same physical side.
    final fadeRight = rtl ? !atStart : !atEnd;
    final fadeLeft = rtl ? !atEnd : !atStart;
    if (!fadeLeft && !fadeRight) return strip;
    const clear = Color(0x00000000);
    const solid = Color(0xFF000000);
    // A fixed 24dp fade, so it reads the same at 1.0 and at 1.6 instead of
    // shrinking to a few pixels on a wide strip.
    const fadeWidth = 24.0;
    return ShaderMask(
      blendMode: BlendMode.dstIn,
      shaderCallback: (rect) {
        final edge = (fadeWidth / rect.width).clamp(0.0, 0.5);
        return LinearGradient(
          begin: Alignment.centerLeft,
          end: Alignment.centerRight,
          colors: [
            fadeLeft ? clear : solid,
            solid,
            solid,
            fadeRight ? clear : solid,
          ],
          stops: [0.0, edge, 1 - edge, 1.0],
        ).createShader(rect);
      },
      child: strip,
    );
  }
}

class _OverviewTab extends StatelessWidget {
  const _OverviewTab({required this.bridge, required this.printer, required this.profile, required this.modelMatcher});

  final ModelMatcher? modelMatcher;
  final TolbaBridge bridge;
  final PrinterSummaryVm printer;
  final VisualProfileVm profile;

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 28),
      children: [
        PrinterVisualPanel(printer: printer, profile: profile),
        // Spec 50.29: the user's own note on where this printer is, when they wrote one.
        PrinterNoteLine(
          note: printer.notes,
          localeName: Localizations.localeOf(context).languageCode,
        ),
        const SizedBox(height: 8),
        // Spec 50.26-50.31: where it stands and how far away that is. The place is saved on the host,
        // so the distance is there the next time this screen opens.
        PrinterDistanceCard(
          key: ValueKey('distance-${printer.id}'),
          printerId: printer.id,
          lang: Localizations.localeOf(context).languageCode,
          loadPlace: () async {
            final places = await bridge.getPrinterPlaces();
            for (final p in places) {
              if (p.printerId == printer.id) return p;
            }
            return null;
          },
          locate: bridge.getDeviceLocation,
          askPermission: bridge.requestLocationPermission,
          savePlace: (place) => bridge.setPrinterPlace(
            printerId: place.printerId,
            lat: place.lat,
            lon: place.lon,
            label: place.label,
          ),
        ),
        const SizedBox(height: 16),
        DerivedIdentityCard(
          key: ValueKey('identity-${printer.id}'),
          bridge: bridge,
          printerId: printer.id,
          lang: Localizations.localeOf(context).languageCode,
        ),
        const SizedBox(height: 8),
        // Row 51.22/51.3/51.17: why the core classified this device so. Hides itself when the host has no answer.
        ClassificationWhyCard(
          key: ValueKey('classification-why-${printer.id}'),
          bridge: bridge,
          printerId: printer.id,
          lang: Localizations.localeOf(context).languageCode,
        ),
        const SizedBox(height: 8),
        CatalogProfileCard(
          key: ValueKey('catalog-${printer.id}'),
          bridge: bridge,
          printerId: printer.id,
          lang: Localizations.localeOf(context).languageCode,
        ),
        const SizedBox(height: 8),
        // Rows 52.11/52.12: identify the model from a photo, confirm, bind.
        ModelFromPhotoEntry(bridge: bridge, printer: printer, matcher: modelMatcher),
        const SizedBox(height: 8),
        // The catalog's provenance, app-wide rather than per printer: one catalog is installed for the
        // whole app, so this is not keyed by printer.id and a per-printer key would rebuild the fetch
        // for every printer the user opens. Not const: bridge is a runtime field here.
        CatalogProvenanceCard(bridge: bridge),
        const SizedBox(height: 16),
        // Phase 2c: login for password-protected printers.
        PrinterCredentialsCard(
          key: ValueKey('credentials-${printer.id}-${printer.hasSavedCredentials}'),
          bridge: bridge,
          printer: printer,
        ),
        const SizedBox(height: 16),
        // Spec 22/42: explicit, user-confirmed TLS certificate trust (IPPS).
        TlsPinCard(
          key: ValueKey('tls-pin-${printer.id}'),
          load: () => bridge.getTlsPinStatus(printer.id),
          // The fingerprint is the one the user compared on screen, and it goes with the call: the
          // host refuses a blank with FINGERPRINT_REQUIRED, pins only what the printer presents at that
          // moment, and answers CERT_CHANGED_SINCE_SHOWN when it moved on after the dialog. This comment
          // used to say the op took the printer id only, which is exactly what left three call sites
          // dropping the value and every self-signed printer unpinnable.
          trust: (fingerprint) =>
              bridge.trustPrinterTlsCertificate(printer.id, fingerprint),
          clear: () => bridge.clearPrinterTlsPin(printer.id),
        ),
        const SizedBox(height: 16),
        // Row 43.2: the printer's own held queue, with a release on each job. It asks the printer
        // every time it is built, and its four states keep "could not ask" apart from "nothing held".
        HeldJobsSection(
          key: ValueKey('held-jobs-${printer.id}'),
          load: () => bridge.printerHeldJobs(printer.id),
          release: (ippJobId, pin) =>
              bridge.releasePrinterHeldJob(printerId: printer.id, ippJobId: ippJobId, pin: pin),
          lang: Localizations.localeOf(context).languageCode,
        ),
        const SizedBox(height: 16),
        // Per-printer choice to send documents unencrypted. Hides itself when the host cannot answer.
        PlaintextAllowanceTile(
          key: ValueKey('plaintext-${printer.id}'),
          bridge: bridge,
          printerId: printer.id,
          lang: Localizations.localeOf(context).languageCode,
        ),
      ],
    );
  }
}

class _SuppliesTab extends StatelessWidget {
  const _SuppliesTab({required this.printer, required this.profile});

  final PrinterSummaryVm printer;
  final VisualProfileVm profile;

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        SuppliesPanel(printer: printer, profile: profile),
      ],
    );
  }
}

/// Diagnostics — userMessage / likelyCause / suggestedSteps + the 7 domains
/// cards + technical payload in advanced mode.
class _DiagnosticsTab extends StatefulWidget {
  const _DiagnosticsTab({
    required this.bridge,
    required this.diagnostics,
    required this.details,
    required this.numerals,
  });

  final TolbaBridge bridge;
  final NumeralStyle numerals;
  final Map<String, dynamic>? diagnostics;
  final PrinterDetailsVm details;

  @override
  State<_DiagnosticsTab> createState() => _DiagnosticsTabState();
}

class _DiagnosticsTabState extends State<_DiagnosticsTab> {
  bool _advanced = false;

  @override
  Widget build(BuildContext context) {
    final diagnostics = widget.diagnostics;
    // Worded here rather than in the host: the host sends the key, this screen knows the language.
    final userMessage = hostMessageText(
      Localizations.localeOf(context).languageCode,
      diagnostics?['userMessageKey']?.toString() ?? '',
      diagnostics?['userMessage']?.toString() ?? '',
    );
    final likelyCause = diagnostics?['likelyCause']?.toString() ?? '';
    final suggestedSteps =
        ((diagnostics?['suggestedSteps'] as List?) ?? const [])
            .map((e) => e.toString())
            .toList();
    final technical = diagnostics?['technical']?.toString() ?? '';
    final domains = ((diagnostics?['domains'] as List?) ?? const [])
        .whereType<Map>()
        .map((e) => Map<String, dynamic>.from(e))
        .toList();

    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        // Spec 52.3: photograph the printer's own display. Reachable from here.
        ReadPrinterScreenEntry(bridge: widget.bridge),
        const SizedBox(height: 14),
        if (userMessage.isNotEmpty) ...[
          InlineBanner(
            variant: InlineBannerVariant.warning,
            message:
                '${PviStrings.of(context, 'diagUserMessage')} — $userMessage',
          ),
          const SizedBox(height: 14),
        ],
        if (likelyCause.isNotEmpty) ...[
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Icon(Icons.search_rounded,
                  size: 18, color: TolbaColors.error),
              const SizedBox(width: 8),
              Expanded(
                child: BidiText(
                  '${PviStrings.of(context, 'diagLikelyCause')}: $likelyCause',
                  style: const TextStyle(fontWeight: FontWeight.w800),
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
        ],
        if (suggestedSteps.isNotEmpty) ...[
          Text(PviStrings.of(context, 'diagSuggestedSteps'),
              style: Theme.of(context)
                  .textTheme
                  .titleSmall
                  ?.copyWith(fontWeight: FontWeight.w800)),
          const SizedBox(height: 8),
          for (var i = 0; i < suggestedSteps.length; i++)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 20,
                    height: 20,
                    alignment: Alignment.center,
                    margin: const EdgeInsets.only(top: 2),
                    decoration: const BoxDecoration(
                        color: TolbaColors.primary, shape: BoxShape.circle),
                    child: Text(
                      applyNumerals('${i + 1}', widget.numerals),
                      style: const TextStyle(
                          fontSize: 11,
                          fontWeight: FontWeight.w900,
                          color: Colors.white),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                      child: Text(suggestedSteps[i],
                          style: const TextStyle(height: 1.4))),
                ],
              ),
            ),
          const SizedBox(height: 14),
        ],
        BidiText(
          applyNumerals(
              '${PviStrings.of(context, 'diagDomains')} (${domains.length})',
              widget.numerals),
          style: Theme.of(context)
              .textTheme
              .titleSmall
              ?.copyWith(fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 10),
        if (domains.isEmpty) ...[
          Text(PviStrings.of(context, 'diagEmpty'),
              style: Theme.of(context).textTheme.bodySmall),
          const SizedBox(height: 12),
          ...widget.details.diagnostics.map((row) => Padding(
                padding: const EdgeInsets.only(bottom: 12),
                child: DiagnosticRow(item: row),
              )),
        ] else
          for (final domain in domains)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: Card(
                child: Padding(
                  padding: const EdgeInsets.all(14),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              (domain['domain'] ??
                                      domain['name'] ??
                                      domain['id'] ??
                                      '')
                                  .toString(),
                              style: const TextStyle(
                                  fontWeight: FontWeight.w800, fontSize: 13),
                            ),
                            if ((domain['summary'] ?? domain['detail'] ?? '')
                                .toString()
                                .isNotEmpty)
                              Text(
                                (domain['summary'] ?? domain['detail'] ?? '')
                                    .toString(),
                                style: Theme.of(context).textTheme.bodySmall,
                              ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 10),
                      StatusChip(
                        label: (domain['status'] ?? 'unknown')
                            .toString()
                            .toUpperCase(),
                        kind: (domain['status'] ?? '').toString(),
                      ),
                    ],
                  ),
                ),
              ),
            ),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          value: _advanced,
          onChanged: (v) => setState(() => _advanced = v),
          title: Text(
            PviStrings.of(context, 'pviAdvancedMode'),
            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13),
          ),
        ),
        if (_advanced)
          Container(
            width: double.infinity,
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: Theme.of(context).brightness == Brightness.dark
                  ? TolbaColors.darkBg
                  : const Color(0xFFF0F5FC),
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(
                color: Theme.of(context).brightness == Brightness.dark
                    ? TolbaColors.darkBorder
                    : TolbaColors.border,
              ),
            ),
            child: SelectableText(
              technical.isEmpty ? '—' : technical,
              style: const TextStyle(
                  fontFamily: 'monospace', fontSize: 11, height: 1.4),
            ),
          ),
      ],
    );
  }
}

/// Jobs — this printer's jobs from bridge.jobs (filtered), status badges,
/// tap → live job screen.
class _JobsTab extends StatelessWidget {
  const _JobsTab(
      {required this.bridge, required this.printer, required this.onOpenJob});

  final TolbaBridge bridge;
  final PrinterSummaryVm printer;
  final void Function(JobVm job) onOpenJob;

  List<JobVm> _jobsForPrinter() {
    return bridge.jobs
        .where((job) =>
            job.printerName == printer.displayName ||
            job.printerName == printer.id)
        .toList(growable: false);
  }

  String _statusKind(String status) {
    final value = status.toLowerCase();
    if (const {'completed', 'done', 'printed'}.any(value.contains))
      return 'success';
    if (const {'failed', 'cancelled', 'canceled', 'error', 'aborted'}
        .any(value.contains)) return 'error';
    if (const {'processing', 'printing', 'spooling'}.any(value.contains))
      return 'warning';
    return 'info';
  }

  @override
  Widget build(BuildContext context) {
    final jobs = _jobsForPrinter();
    if (jobs.isEmpty) {
      return EmptyState(
        icon: Icons.history_rounded,
        title: PviStrings.of(context, 'jobsEmpty'),
        message: emptyHint(context, 'jobsEmpty'),
        compact: true,
      );
    }
    return ListView.separated(
      padding: const EdgeInsets.all(20),
      itemCount: jobs.length,
      separatorBuilder: (_, __) => const SizedBox(height: 10),
      itemBuilder: (context, index) {
        final job = jobs[index];
        return Card(
          child: ListTile(
            onTap: () => onOpenJob(job),
            title: Text(
              documentNameWord(Localizations.localeOf(context).languageCode, job.documentName),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontWeight: FontWeight.w800),
            ),
            subtitle: BidiText(
              '${job.pagesPrinted}/${job.totalPages} ${PviStrings.of(context, 'jobsPages')} • ${job.protocol.toUpperCase()}'
              '${job.createdAtText.isEmpty ? '' : ' • ${job.createdAtText}'}',
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
            ),
            trailing: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                StatusChip(
                    label: job.status.toUpperCase(),
                    kind: _statusKind(job.status)),
                const SizedBox(width: 4),
                const Icon(Icons.chevron_left_rounded, size: 18),
              ],
            ),
          ),
        );
      },
    );
  }
}

// ---------------------------------------------------------------------------
// Hero helpers
// ---------------------------------------------------------------------------

/// Printer thumb: the visual profile image (cached file wins, offline-safe)
/// once the memoized bundle delivers it; the printer card visual before that
/// and on any failure. Derived from the SAME memoized future — no re-fetch.
class _HeroThumb extends StatelessWidget {
  const _HeroThumb({required this.printer, this.imageFuture});

  final PrinterSummaryVm printer;
  final Future<PviImageVm?>? imageFuture;

  @override
  Widget build(BuildContext context) {
    // 64dp thumb: decode at physical display size, never the full-res model
    // image (DPR-aware, capped so huge-DPR devices stay bounded).
    final decodePx =
        (64 * MediaQuery.devicePixelRatioOf(context)).round().clamp(96, 256);
    final scheme = Theme.of(context).colorScheme;
    return Semantics(
      image: true,
      label: printer.catalogDisplayLabel.isNotEmpty
          ? printer.catalogDisplayLabel
          : printer.displayName,
      child: ExcludeSemantics(
        // Same frame as the card and the panel: 64 wide, 4:3, the whole picture, one neutral
        // background. A tight box around PrinterVisual keeps its placeholder in this same box.
        child: SizedBox(
          width: 64,
          child: AspectRatio(
            aspectRatio: kPrinterImageAspect,
            child: DecoratedBox(
              key: const Key('printer-thumb-frame'),
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(18),
                color: scheme.surfaceContainerHighest,
              ),
              child: ClipRRect(
                borderRadius: BorderRadius.circular(18),
                child: FutureBuilder<PviImageVm?>(
                  future: imageFuture,
                  builder: (context, snapshot) {
                    final image = snapshot.data;
                    if (image == null) return PrinterVisual(printer: printer, size: 64);
                    final hasFile = !kIsWeb && (image.localPath?.isNotEmpty ?? false);
                    final hasUrl = image.remoteUrl?.isNotEmpty ?? false;
                    if (!hasFile && !hasUrl) {
                      return PrinterVisual(printer: printer, size: 64);
                    }
                    final fallback = PrinterVisual(printer: printer, size: 64);
                    if (hasFile) {
                      return Image.file(
                        File(image.localPath!),
                        fit: BoxFit.contain,
                        cacheWidth: decodePx,
                        errorBuilder: (_, __, ___) => hasUrl
                            ? _network(image.remoteUrl!, fallback, decodePx)
                            : fallback,
                      );
                    }
                    return _network(image.remoteUrl!, fallback, decodePx);
                  },
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _network(String url, Widget fallback, int decodePx) {
    return Image.network(
      url,
      fit: BoxFit.contain,
      cacheWidth: decodePx,
      errorBuilder: (_, __, ___) => fallback,
    );
  }
}

/// Compact hero action button with an optional busy spinner.
class _HeroAction extends StatelessWidget {
  const _HeroAction({
    required this.label,
    required this.icon,
    required this.onPressed,
    this.busy = false,
    this.iconColor,
  });

  final String label;
  final IconData icon;
  final VoidCallback? onPressed;
  final bool busy;
  final Color? iconColor;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return OutlinedButton.icon(
      onPressed: onPressed,
      style: OutlinedButton.styleFrom(
        minimumSize: const Size(0, 44), // comfortable touch target (was 38)
        padding: const EdgeInsets.symmetric(horizontal: 12),
        side: BorderSide(
            color: dark ? TolbaColors.darkBorder : TolbaColors.border),
        foregroundColor:
            iconColor ?? Theme.of(context).colorScheme.onSurfaceVariant,
        textStyle: TextStyle(
          fontFamily: 'Cairo',
          fontSize: 12,
          fontWeight: FontWeight.w800,
          color: iconColor ?? Theme.of(context).colorScheme.onSurfaceVariant,
        ),
      ),
      icon: busy
          ? const SizedBox(
              width: 14,
              height: 14,
              child: CircularProgressIndicator(strokeWidth: 2),
            )
          : Icon(icon, size: 16, color: iconColor),
      label: Text(label),
    );
  }
}

/// Shared DiagnosticRow import shim — the real widget lives in
/// widgets/diagnostic_row.dart and is imported above.

/// Rename prompt. It owns its text controller so the controller outlives the
/// dialog's closing animation.
class _RenamePrinterDialog extends StatefulWidget {
  const _RenamePrinterDialog({required this.ar, required this.initial});

  final bool ar;
  final String initial;

  @override
  State<_RenamePrinterDialog> createState() => _RenamePrinterDialogState();
}


/// The details header's status word. Its unknown case is the same word the
/// list card uses (app_en.arb liveStatusUnknown / app_ar.arb), so one printer
/// never reads "Unknown status" in the list and something else here.
String printerOnlineLabelFor(bool arabic, String onlineState) {
  return switch (onlineState.toUpperCase()) {
    'ONLINE' || 'READY' => arabic ? 'متصل' : 'Online',
    'OFFLINE' => arabic ? 'غير متصل' : 'Offline',
    'BUSY' => arabic ? 'مشغولة' : 'Busy',
    'DEGRADED' => arabic ? 'محدودة' : 'Limited',
    _ => arabic ? 'حالة غير معروفة' : 'Unknown status',
  };
}
class _RenamePrinterDialogState extends State<_RenamePrinterDialog> {
  late final TextEditingController _controller =
      TextEditingController(text: widget.initial);

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _submit() => Navigator.of(context).pop(_controller.text.trim());

  @override
  Widget build(BuildContext context) => AlertDialog(
        title: Text(widget.ar ? 'تغيير اسم الطابعة' : 'Rename printer'),
        content: TextField(
          key: const ValueKey('printer-rename-field'),
          controller: _controller,
          autofocus: true,
          maxLength: 60,
          textInputAction: TextInputAction.done,
          onSubmitted: (_) => _submit(),
          decoration: InputDecoration(label: fieldLabel(widget.ar ? 'الاسم' : 'Name')),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: Text(widget.ar ? 'إلغاء' : 'Cancel'),
          ),
          FilledButton(
            key: const ValueKey('printer-rename-save'),
            onPressed: _submit,
            child: Text(widget.ar ? 'حفظ' : 'Save'),
          ),
        ],
      );
}
