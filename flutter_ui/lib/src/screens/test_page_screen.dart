import '../widgets/a11y_labels.dart';
import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/tls_pin_status.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/gradient_hero.dart';
import '../widgets/info_tile.dart';
import '../widgets/pill_selector.dart';
import '../widgets/section_card.dart';
import '../widgets/tls_pin_card.dart';
import '../widgets/tls_pin_strings.dart';
import 'live_job_screen.dart';
import 'test_page_strings.dart';

/// SCREEN — TolbaPrint Intelligent Printer Test & Diagnostic Report.
///
/// Premium branded test-page composer: five REAL report variants (section
/// subsets of one native renderer), a live preview of the generated PDF's
/// first page (grayscale-filtered when the native render decided mono so
/// preview == print), an honest image-source badge, a copies stepper and a
/// submit that goes through the SAME canonical pipeline as normal documents
/// (generateTestPagePreview / printBrandedTestPage channel methods). Success
/// navigates to the live job; failure surfaces the REAL bridge error.
class TestPageScreen extends StatefulWidget {
  const TestPageScreen({
    super.key,
    required this.bridge,
    required this.printer,
    this.setSection,
  });

  final TolbaBridge bridge;
  final PrinterSummaryVm printer;

  /// Shell section navigation (live job). Optional so pushed-route call sites
  /// keep compiling; when absent the live job is pushed as a route.
  final void Function(AppSection section)? setSection;

  @override
  State<TestPageScreen> createState() => _TestPageScreenState();
}

/// Variant ids mirror the native TestPageVariant names (tolerant parse → FULL).
enum TestPageVariantOption { short, full, color, mono, connectivity }

class _TestPageScreenState extends State<TestPageScreen> {
  TestPageVariantOption _variant = TestPageVariantOption.full;
  TestPagePreviewVm? _preview;
  bool _loadingPreview = false;
  Object? _previewError;
  int _previewRequestId = 0;

  int _copies = 1;
  bool _sending = false;
  String? _sendError;
  bool _sendUnavailable = false;

  // A test page is a generated document on the same TLS path, so the Print-Job
  // gate can refuse it too. Same rule as print confirm: a step, not a failure.
  PrintTrustStep _certTrust = PrintTrustStep.notRequired;
  TlsPinStatusVm? _certStatus;

  @override
  void initState() {
    super.initState();
    _loadPreview();
  }

  String get _variantId => _variant.name;

  Future<void> _loadPreview() async {
    final requestId = ++_previewRequestId;
    setState(() {
      _loadingPreview = true;
      _previewError = null;
    });
    TestPagePreviewVm result;
    try {
      // Watchdog: a wedged generateTestPagePreview must surface as the honest
      // "preview failed" state, never an eternal spinner.
      result = await widget.bridge
          .generateTestPagePreview(widget.printer.id, _variantId)
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      if (!mounted || requestId != _previewRequestId) return;
      setState(() {
        _loadingPreview = false;
        _preview = null;
        _previewError = e;
        _unavailable = false;
      });
      return;
    }
    if (!mounted || requestId != _previewRequestId) return;
    setState(() {
      _loadingPreview = false;
      if (result.ok) {
        _preview = result;
      } else {
        _preview = null;
        _previewError = result.available
            ? [result.error, result.message].where((e) => e.trim().isNotEmpty).join(' — ')
            : null; // available:false → "update the app" path below
        _unavailable = !result.available;
      }
    });
  }

  bool _unavailable = false;

  Future<void> _send() async {
    setState(() {
      _sending = true;
      _sendError = null;
      _sendUnavailable = false;
      _certTrust = PrintTrustStep.notRequired;
      _certStatus = null;
    });
    BrandedTestPageResult result;
    try {
      // Watchdog: a wedged submission must surface the real failure and
      // re-enable the send button — never a stuck "sending…" state.
      result = await widget.bridge
          .printBrandedTestPage(
            widget.printer.id,
            _variantId,
            copies: _copies,
          )
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _sending = false;
        _sendUnavailable = false;
        _sendError = '$e';
      });
      return;
    }
    if (!mounted) return;
    if (result.ok) {
      setState(() => _sending = false);
      final jobId = result.jobId;
      if (jobId.isNotEmpty) widget.bridge.selectJob(jobId);
      final setSection = widget.setSection;
      if (setSection != null) {
        setSection(AppSection.liveJob);
        return;
      }
      Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => LiveJobScreen(bridge: widget.bridge),
        ),
      );
      return;
    }
    // The Print-Job gate: the certificate is not trusted yet, so nothing was
    // sent. The code is never shown raw and never joined with the host message.
    if (kPrintTrustRequiredCodes.contains(result.error)) {
      TlsPinStatusVm? certStatus;
      var certRead = false;
      try {
        certStatus = TlsPinStatusVm.fromMap(
            await widget.bridge.getTlsPinStatus(widget.printer.id));
        certRead = true;
      } catch (e) {
        debugPrint('[test_page] cert status read failed: $e');
      }
      if (!mounted) return;
      final step = printTrustStepFor(result.error,
          statusRead: certRead, status: certStatus);
      final lang = Localizations.localeOf(context).languageCode;
      setState(() {
        _sending = false;
        _sendUnavailable = false;
        _certTrust = step;
        _certStatus = certStatus;
        _sendError = tlsPinText(
            lang,
            step == PrintTrustStep.showFingerprint
                ? 'printNeedsTrust'
                : 'printNoFingerprint');
      });
      return;
    }
    setState(() {
      _sending = false;
      _sendUnavailable = !result.available;
      _sendError = [result.error, result.message]
          .where((e) => e.trim().isNotEmpty)
          .join(' — ');
    });
  }

  // ---------------------------------------------------------------- builders

  List<PillSelectorItem<TestPageVariantOption>> _variantItems(BuildContext context) {
    return [
      PillSelectorItem(
        value: TestPageVariantOption.short,
        label: TestPageStrings.of(context, 'variantShort'),
      ),
      PillSelectorItem(
        value: TestPageVariantOption.full,
        label: TestPageStrings.of(context, 'variantFull'),
      ),
      PillSelectorItem(
        value: TestPageVariantOption.color,
        label: TestPageStrings.of(context, 'variantColor'),
      ),
      PillSelectorItem(
        value: TestPageVariantOption.mono,
        label: TestPageStrings.of(context, 'variantMono'),
      ),
      PillSelectorItem(
        value: TestPageVariantOption.connectivity,
        label: TestPageStrings.of(context, 'variantConnectivity'),
      ),
    ];
  }

  String _variantHint(BuildContext context) => switch (_variant) {
        TestPageVariantOption.short =>
          TestPageStrings.of(context, 'variantShortHint'),
        TestPageVariantOption.full =>
          TestPageStrings.of(context, 'variantFullHint'),
        TestPageVariantOption.color =>
          TestPageStrings.of(context, 'variantColorHint'),
        TestPageVariantOption.mono =>
          TestPageStrings.of(context, 'variantMonoHint'),
        TestPageVariantOption.connectivity =>
          TestPageStrings.of(context, 'variantConnectivityHint'),
      };

  /// Honest provenance badge — source keys come from the PVI image resolution
  /// (official|trusted|user|representative|none) and are never invented here.
  (String, Color) _imageBadge(BuildContext context, String source) => switch (
        source.toLowerCase()
      ) {
        'official' => (
            TestPageStrings.of(context, 'badgeOfficial'),
            TolbaColors.success,
          ),
        'trusted' => (
            TestPageStrings.of(context, 'badgeTrusted'),
            TolbaColors.primary,
          ),
        'user' => (
            TestPageStrings.of(context, 'badgeUser'),
            TolbaColors.accent,
          ),
        'representative' => (
            TestPageStrings.of(context, 'badgeRepresentative'),
            TolbaColors.warning,
          ),
        _ => (
            TestPageStrings.of(context, 'badgeNone'),
            TolbaColors.neutral,
          ),
      };

  @override
  Widget build(BuildContext context) {
    final printer = widget.printer;

    return Scaffold(
      appBar: AppBar(title: Text(TestPageStrings.of(context, 'title'))),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.all(TolbaSpacing.lg),
          children: [
            // ---- Hero ----
            GradientHeroCard(
              leadingIcon: Icons.print_rounded,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    printer.displayName,
                    style: Theme.of(context).textTheme.titleLarge?.copyWith(
                          color: Colors.white,
                          fontWeight: FontWeight.w800,
                        ),
                  ),
                  const SizedBox(height: TolbaSpacing.xs),
                  Text(
                    TestPageStrings.of(context, 'subtitle'),
                    style: Theme.of(context).textTheme.bodySmall?.copyWith(
                          color: Colors.white.withValues(alpha: 0.92),
                        ),
                  ),
                ],
              ),
            ),
            const SizedBox(height: TolbaSpacing.lg),

            // ---- Variant pills (5 REAL variants) ----
            SectionCard(
              title: TestPageStrings.of(context, 'title'),
              subtitle: TestPageStrings.of(context, 'sectionsIncluded'),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  PillSelector<TestPageVariantOption>(
                    items: _variantItems(context),
                    value: _variant,
                    onSelected: (value) {
                      if (value == _variant) return;
                      setState(() => _variant = value);
                      _loadPreview();
                    },
                  ),
                  const SizedBox(height: TolbaSpacing.sm),
                  Text(
                    _variantHint(context),
                    style: Theme.of(context)
                        .textTheme
                        .bodySmall
                        ?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant),
                  ),
                ],
              ),
            ),
            const SizedBox(height: TolbaSpacing.md),

            // ---- Identity summary (real bridge summary data) ----
            SectionCard(
              title: TestPageStrings.of(context, 'identityTitle'),
              child: Column(
                children: [
                  InfoTile(label: TestPageStrings.of(context, 'model'), value: printer.model, mono: true, dense: true),
                  InfoTile(label: TestPageStrings.of(context, 'ip'), value: printer.ipAddress, mono: true, dense: true),
                  InfoTile(
                    label: TestPageStrings.of(context, 'connection'),
                    value: printer.connectionKind,
                    dense: true,
                  ),
                ],
              ),
            ),
            const SizedBox(height: TolbaSpacing.md),

            // ---- Preview ----
            _buildPreviewCard(context),
            const SizedBox(height: TolbaSpacing.md),

            // ---- Copies stepper ----
            SectionCard(
              title: TestPageStrings.of(context, 'copies'),
              child: Row(
                children: [
                  IconButton(tooltip: a11yLabel(context, 'fewer'), 
                    key: const Key('test_page_copies_minus'),
                    onPressed: _copies > 1 ? () => setState(() => _copies--) : null,
                    icon: const Icon(Icons.remove_circle_outline_rounded),
                  ),
                  Text(
                    '$_copies',
                    key: const Key('test_page_copies_value'),
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  IconButton(tooltip: a11yLabel(context, 'more'), 
                    key: const Key('test_page_copies_plus'),
                    onPressed: _copies < 10 ? () => setState(() => _copies++) : null,
                    icon: const Icon(Icons.add_circle_outline_rounded),
                  ),
                ],
              ),
            ),
            const SizedBox(height: TolbaSpacing.md),

            // ---- Send button ----
            SizedBox(
              height: TolbaSizes.buttonH,
              child: FilledButton.icon(
                key: const Key('test_page_send'),
                onPressed: _sending ? null : _send,
                style: FilledButton.styleFrom(
                  backgroundColor: TolbaColors.primary,
                ),
                icon: _sending
                    ? const SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: Colors.white,
                        ),
                      )
                    : const Icon(Icons.local_printshop_rounded),
                label: Text(
                  _sending
                      ? TestPageStrings.of(context, 'sending')
                      : TestPageStrings.of(context, 'send'),
                ),
              ),
            ),
            // A certificate that is not trusted yet: a step, not a failure, and
            // it leads to the fingerprint it is about.
            if (_certTrust != PrintTrustStep.notRequired) ...[
              InlineBanner(
                key: const Key('test_page_cert_trust'),
                variant: InlineBannerVariant.warning,
                message: _sendError ?? '',
              ),
              if (_certTrust == PrintTrustStep.showFingerprint) ...[
                const SizedBox(height: TolbaSpacing.md),
                TlsPinCard(
                  key: const ValueKey('test-page-tls-pin-card'),
                  initialStatus: _certStatus,
                  load: () => widget.bridge.getTlsPinStatus(widget.printer.id),
                  // The fingerprint the dialog showed, not a blank one: the host refuses a blank
                  // pin with FINGERPRINT_REQUIRED, so a dropped value is a button that cannot work.
                  trust: (fingerprint) => widget.bridge
                      .trustPrinterTlsCertificate(widget.printer.id, fingerprint),
                  clear: () => widget.bridge.clearPrinterTlsPin(widget.printer.id),
                ),
              ],
            ],
            // ---- Failure banner (REAL bridge error, never a fake message) ----
            if (_certTrust == PrintTrustStep.notRequired &&
                _sendError != null &&
                _sendError!.trim().isNotEmpty)
              Container(
                key: const Key('test_page_send_error'),
                width: double.infinity,
                margin: const EdgeInsets.only(top: TolbaSpacing.md),
                padding: const EdgeInsets.all(TolbaSpacing.md),
                decoration: BoxDecoration(
                  color: TolbaColors.error.withValues(alpha: 0.10),
                  borderRadius: BorderRadius.circular(TolbaRadius.md),
                  border: Border.all(
                    color: TolbaColors.error.withValues(alpha: 0.4),
                  ),
                ),
                child: Text(
                  _sendUnavailable
                      ? TestPageStrings.of(context, 'opUnavailable')
                      : '${TestPageStrings.of(context, 'sendFailed')}: $_sendError',
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.error,
                    fontWeight: FontWeight.w700,
                    fontSize: TolbaType.secondary,
                  ),
                ),
              ),
            const SizedBox(height: TolbaSpacing.md),
            Text(
              TestPageStrings.of(context, 'honestNote'),
              style: Theme.of(context)
                  .textTheme
                  .bodySmall
                  ?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildPreviewCard(BuildContext context) {
    final title = TestPageStrings.of(context, 'previewTitle');

    Widget body;
    if (_loadingPreview && _preview == null) {
      body = SizedBox(
        height: 220,
        child: Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const CircularProgressIndicator(),
              const SizedBox(height: TolbaSpacing.md),
              Text(
                TestPageStrings.of(context, 'previewLoading'),
                key: const Key('test_page_preview_loading'),
              ),
            ],
          ),
        ),
      );
    } else if (_preview != null && _preview!.bytes != null) {
      final preview = _preview!;
      final badge = _imageBadge(context, preview.imageSource);
      // Decode at display size (screen-width bound, DPR-aware) — the native
      // A4 raster must not be decoded at full page resolution here.
      Widget image = Image.memory(
        preview.bytes!,
        key: const Key('test_page_preview_image'),
        fit: BoxFit.contain,
        cacheWidth: (MediaQuery.sizeOf(context).width * MediaQuery.devicePixelRatioOf(context))
            .round()
            .clamp(600, 1600),
      );
      // Mono render decision comes from the NATIVE side; applying the same
      // grayscale filter here keeps preview == print.
      if (!preview.isColor) {
        image = ColorFiltered(
          colorFilter: const ColorFilter.matrix(<double>[
            0.2126, 0.7152, 0.0722, 0, 0, //
            0.2126, 0.7152, 0.0722, 0, 0, //
            0.2126, 0.7152, 0.0722, 0, 0, //
            0, 0, 0, 1, 0,
          ]),
          child: image,
        );
      }
      body = Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            decoration: BoxDecoration(
              color: Colors.white,
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(color: TolbaColors.border),
            ),
            padding: const EdgeInsets.all(TolbaSpacing.sm),
            child: image,
          ),
          const SizedBox(height: TolbaSpacing.sm),
          Wrap(
            spacing: TolbaSpacing.sm,
            runSpacing: TolbaSpacing.xs,
            children: [
              Container(
                key: const Key('test_page_image_source_badge'),
                padding: const EdgeInsets.symmetric(
                  horizontal: TolbaSpacing.md,
                  vertical: 4,
                ),
                decoration: BoxDecoration(
                  color: badge.$2.withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(100),
                ),
                child: Text(
                  badge.$1,
                  style: TextStyle(
                    fontSize: TolbaType.caption,
                    fontWeight: FontWeight.w700,
                    color: badge.$2,
                  ),
                ),
              ),
              if (preview.pageCount > 0)
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: TolbaSpacing.md,
                    vertical: 4,
                  ),
                  decoration: BoxDecoration(
                    color: TolbaColors.primary.withValues(alpha: 0.10),
                    borderRadius: BorderRadius.circular(100),
                  ),
                  child: Text(
                    TestPageStrings.of(context, 'previewPages')
                        .replaceFirst('{n}', '${preview.pageCount}'),
                    style: TextStyle(
                      fontSize: TolbaType.caption,
                      fontWeight: FontWeight.w700,
                      color: TolbaColors.accentTextOf(context),
                    ),
                  ),
                ),
              if (!preview.isColor)
                Container(
                  key: const Key('test_page_mono_note'),
                  padding: const EdgeInsets.symmetric(
                    horizontal: TolbaSpacing.md,
                    vertical: 4,
                  ),
                  decoration: BoxDecoration(
                    color: TolbaColors.neutral.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(100),
                  ),
                  child: Text(
                    TestPageStrings.of(context, 'monoPreviewNote'),
                    style: const TextStyle(
                      fontSize: TolbaType.caption,
                      fontWeight: FontWeight.w600,
                      color: Color(0xFF5B6B84),
                    ),
                  ),
                ),
            ],
          ),
        ],
      );
    } else if (_unavailable) {
      body = Padding(
        padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.lg),
        child: Text(
          TestPageStrings.of(context, 'previewUnavailable'),
          key: const Key('test_page_preview_unavailable'),
        ),
      );
    } else {
      final detail = _previewError?.toString() ?? '';
      body = Padding(
        padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.lg),
        child: Text(
          detail.isEmpty
              ? TestPageStrings.of(context, 'previewFailed')
              : '${TestPageStrings.of(context, 'previewFailed')}: $detail',
          key: const Key('test_page_preview_error'),
          style: TextStyle(color: Theme.of(context).colorScheme.error),
        ),
      );
    }

    return SectionCard(
      title: title,
      trailing: _loadingPreview && _preview != null
          ? const SizedBox(
              width: 16,
              height: 16,
              child: CircularProgressIndicator(strokeWidth: 2),
            )
          : null,
      child: body,
    );
  }
}
