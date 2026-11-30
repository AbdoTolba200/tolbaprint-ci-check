import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/info_tile.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import 'print_flow_shared.dart';
import 'print_readiness.dart';

/// Step 4 of the print journey: review and submit.
///
/// Honest-by-construction:
///  - the printer shown (and submitted to) is the EXPLICITLY selected one —
///    with no selection the screen prompts for a choice instead of silently
///    printing to `printers.first`;
///  - the sheet count is a labeled estimate computed as copies × selected
///    pages, and says "unknown" when the core never reported a page count;
///  - submit failures surface the real error inline and keep the button
///    retry-safe.
class PrintConfirmScreen extends StatefulWidget {
  const PrintConfirmScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<PrintConfirmScreen> createState() => _PrintConfirmScreenState();
}

class _PrintConfirmScreenState extends State<PrintConfirmScreen> {
  // Memoized setup future — one channel call per document/printer state;
  // rebuilds (e.g. the submitting flag) never re-query the core.
  Future<PrintSetupVm>? _setupFuture;
  Future<Map<String, dynamic>>? _costFuture;
  String _setupSignature = '';

  bool _submitting = false;
  String? _submitError;

  String _signature() {
    final preview = widget.bridge.preview;
    final printerId = widget.bridge.selectedPrinterId ?? '';
    return '$printerId|${preview.fileName}|${preview.mimeType}|${preview.totalPages}|${preview.pageRange}';
  }

  Future<PrintSetupVm> _ensureSetupFuture() {
    final signature = _signature();
    if (_setupFuture == null || signature != _setupSignature) {
      _setupSignature = signature;
      _setupFuture = widget.bridge.currentPrintSetup();
      _costFuture = null;
    }
    return _setupFuture!;
  }

  Future<Map<String, dynamic>> _ensureCostFuture(PrintSetupVm setup, int copies) {
    if (_costFuture == null) {
      final pages = setup.supportsPageSelection && setup.selectedPages.isNotEmpty
          ? setup.selectedPages.length
          : setup.pageCount;
      if (pages <= 0) {
        _costFuture = Future.value(const {
          'available': false,
          'reason': 'PAGE_COUNT_UNKNOWN',
        });
        return _costFuture!;
      }
      final color = _draftValue(widget.bridge.printDraft, 'colorMode', 'AUTO').toUpperCase();
      _costFuture = widget.bridge.estimatePrintCost(
        pages: pages,
        copies: copies,
        colorPages: color.contains('COLOR') ? pages : 0,
        paperCostPerSheet: widget.bridge.settings.paperCostPerSheet > 0
            ? widget.bridge.settings.paperCostPerSheet
            : null,
        pageCost: widget.bridge.settings.pageCost > 0 ? widget.bridge.settings.pageCost : null,
        colorSurchargePerPage: widget.bridge.settings.colorSurchargePerPage > 0
            ? widget.bridge.settings.colorSurchargePerPage
            : null,
        tonerCostPerPercent: widget.bridge.settings.tonerCostPerPercent > 0
            ? widget.bridge.settings.tonerCostPerPercent
            : null,
        currency: widget.bridge.settings.costCurrency,
      );
    }
    return _costFuture!;
  }

  String _draftValue(Map<String, dynamic> draft, String key, String fallback) {
    final value = draft[key]?.toString();
    if (value == null || value.isEmpty) return fallback;
    return value;
  }

  int _draftInt(Map<String, dynamic> draft, String key, int fallback) {
    final value = draft[key];
    if (value is int) return value;
    if (value is num) return value.toInt();
    return fallback;
  }

  /// Honest sheets estimate: copies × actually-selected pages. Returns null
  /// (unknown) when the core never reported a usable page count.
  int? estimateSheets(PrintSetupVm setup, int copies) {
    final pages = setup.supportsPageSelection && setup.selectedPages.isNotEmpty
        ? setup.selectedPages.length
        : (setup.pageCount > 0 ? setup.pageCount : null);
    if (pages == null) return null;
    return copies * pages;
  }

  Future<void> _submit(PrintSetupVm setup) async {
    final l10n = AppLocalizations.of(context);
    // Explicit selection only — never printers.first.
    final printerId = widget.bridge.selectedPrinterId ?? '';
    if (printerId.isEmpty) {
      setState(() => _submitError = l10n.confirmNoPrinter);
      return;
    }

    final draft = widget.bridge.printDraft;
    setState(() {
      _submitting = true;
      _submitError = null;
    });

    try {
      // 20s watchdog: a wedged host must surface as an honest inline failure
      // and re-enable the submit button, never leave it disabled forever.
      final response = await widget.bridge
          .submitPrintPlan(
        printerId: printerId,
        copies: _draftInt(draft, 'copies', 1),
        protocol: _draftValue(draft, 'protocol', 'AUTO'),
        orientation: _draftValue(draft, 'orientation', 'PORTRAIT'),
        paperSize: _draftValue(draft, 'paperSize', 'A4'),
        paperSource: _draftValue(draft, 'paperSource', 'AUTO'),
        quality: _draftValue(draft, 'quality', 'NORMAL'),
        colorMode: _draftValue(draft, 'colorMode', 'AUTO'),
        duplexMode: _draftValue(draft, 'duplexMode', 'SIMPLEX'),
        scalingMode: _draftValue(draft, 'scalingMode', 'Fit'),
        mediaType: _draftValue(draft, 'mediaType', 'Auto'),
        pageRange: _draftValue(draft, 'pageRange', setup.pageRange),
      ).timeout(const Duration(seconds: 20));
      if (!mounted) return;

      if (response['submitted'] != true) {
        setState(() {
          _submitError =
              response['error']?.toString() ?? l10n.confirmSubmitFailedNoReason;
          _submitting = false;
        });
        return;
      }

      // Track the real job/request id so the live monitor watches THIS job.
      final jobMap = response['job'];
      final jobId = jobMap is Map && jobMap['id'] != null
          ? jobMap['id'].toString()
          : (response['requestId']?.toString() ?? response['jobId']?.toString() ?? '');
      setState(() => _submitting = false);
      if (jobId.isNotEmpty) {
        widget.bridge.selectJob(jobId);
      }
      widget.setSection(AppSection.liveJob);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _submitError = l10n.confirmSubmitFailed(e.toString());
        _submitting = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    // Explicit selection only. Null → prompt, never printers.first.
    final printer = widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');

    return SafeArea(
      child: FutureBuilder<PrintSetupVm>(
        future: _ensureSetupFuture(),
        builder: (context, snapshot) {
          if (snapshot.connectionState == ConnectionState.waiting) {
            return const Center(child: CircularProgressIndicator());
          }
          final setup = snapshot.data;
          if (setup == null) {
            return Center(child: Text(l10n.confirmLoadFailed));
          }

          widget.bridge.initializePrintDraft(setup);
          final draft = widget.bridge.printDraft;
          final copies = _draftInt(draft, 'copies', 1);
          final sheets = estimateSheets(setup, copies);
          final canSubmitNow = setup.canSubmit && printer != null && !_submitting;

          return Stack(
            children: [
              ListView(
                padding: const EdgeInsets.all(20),
                children: [
                  const PrintFlowStepper(current: PrintFlowStep.confirm),
                  const SizedBox(height: 20),
                  SectionHeader(
                    title: l10n.confirmTitle,
                    subtitle: l10n.confirmSubtitle,
                  ),
                  const SizedBox(height: 24),
                  // Printer identity card — the explicitly selected device.
                  GlassCard(
                    padding: const EdgeInsets.all(20),
                    child: printer == null
                        ? Column(
                            children: [
                              InlineBanner(
                                variant: InlineBannerVariant.warning,
                                message: l10n.confirmNoPrinter,
                              ),
                              const SizedBox(height: 16),
                              PremiumButton(
                                isFullWidth: false,
                                onPressed: () => widget.setSection(AppSection.discoveryResults),
                                label: pfs(l10n.localeName, 'confirmSelectPrinterCta'),
                                icon: Icons.print_rounded,
                              ),
                            ],
                          )
                        : Row(
                            children: [
                              Container(
                                padding: const EdgeInsets.all(12),
                                decoration: BoxDecoration(
                                  gradient: TolbaGradients.brand,
                                  borderRadius: BorderRadius.circular(TolbaRadius.md),
                                ),
                                child: const Icon(Icons.print_rounded, color: Colors.white),
                              ),
                              const SizedBox(width: 16),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      l10n.confirmLabelPrinter,
                                      style: Theme.of(context).textTheme.labelSmall,
                                    ),
                                    const SizedBox(height: 2),
                                    Text(
                                      printer.displayName,
                                      style: const TextStyle(
                                          fontWeight: FontWeight.w900, fontSize: 17),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    if (printer.ipAddress.isNotEmpty) ...[
                                      const SizedBox(height: 2),
                                      Text(
                                        printer.ipAddress,
                                        style: const TextStyle(
                                            fontFamily: 'monospace',
                                            fontSize: 12,
                                            fontWeight: FontWeight.w700),
                                      ),
                                    ],
                                  ],
                                ),
                              ),
                            ],
                          ),
                  ),
                  const SizedBox(height: 16),
                  FutureBuilder<Map<String, dynamic>>(
                    future: _ensureCostFuture(setup, copies),
                    builder: (context, costSnapshot) {
                      final cost = costSnapshot.data;
                      if (cost == null || cost['available'] != true) return const SizedBox.shrink();
                      final amount = cost['total']?.toString() ?? '';
                      final currency = cost['currency']?.toString() ?? '';
                      final basis = cost['basis']?.toString() ?? 'ESTIMATED';
                      if (amount.isEmpty) return const SizedBox.shrink();
                      return GlassCard(
                        padding: const EdgeInsets.all(16),
                        child: Row(children: [
                          const Icon(Icons.payments_outlined),
                          const SizedBox(width: 12),
                          Expanded(
                            child: Text(l10n.localeName == 'ar'
                                ? 'التكلفة التقديرية: $amount $currency\nالأساس: $basis'
                                : 'Estimated cost: $amount $currency\nBasis: $basis'),
                          ),
                        ]),
                      );
                    },
                  ),
                  const SizedBox(height: 24),
                  // Settings summary.
                  SectionCard(
                    title: l10n.confirmSummaryTitle,
                    accentHairline: true,
                    child: Column(
                      children: [
                        InfoTile(label: l10n.confirmLabelFile, value: setup.fileName.isNotEmpty ? setup.fileName : l10n.setupFileUnspecified),
                        InfoTile(label: l10n.confirmLabelPrinter, value: printer?.displayName ?? l10n.setupPrinterUnspecified),
                        InfoTile(label: l10n.confirmLabelCopies, value: '$copies'),
                        InfoTile(label: l10n.confirmLabelPages, value: _draftValue(draft, 'pageRange', setup.pageRange)),
                        InfoTile(label: l10n.setupColorMode, value: PrintReadiness.optionLabel(setup.colorModes, _draftValue(draft, 'colorMode', 'AUTO'))),
                        InfoTile(label: l10n.setupOrientation, value: PrintReadiness.optionLabel(setup.orientations, _draftValue(draft, 'orientation', 'PORTRAIT'))),
                        InfoTile(label: l10n.setupPaperSize, value: PrintReadiness.optionLabel(setup.paperSizes, _draftValue(draft, 'paperSize', 'A4'))),
                        InfoTile(label: l10n.setupDuplex, value: PrintReadiness.optionLabel(setup.duplexModes, _draftValue(draft, 'duplexMode', 'SIMPLEX'))),
                        const SizedBox(height: 8),
                        // Estimated sheets — honest arithmetic, labeled as an
                        // estimate, unknown when the core reported nothing.
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(14),
                          decoration: BoxDecoration(
                            color: TolbaColors.primary.withValues(alpha: 0.07),
                            borderRadius: BorderRadius.circular(TolbaRadius.md),
                          ),
                          child: sheets == null
                              ? Row(
                                  children: [
                                    const Icon(Icons.help_outline_rounded,
                                        size: 18, color: TolbaColors.primary),
                                    const SizedBox(width: 10),
                                    Expanded(
                                      child: Text(
                                        '${pfs(l10n.localeName, 'confirmEstimatedSheets')}: ${pfs(l10n.localeName, 'confirmSheetsUnknown')}',
                                        style: const TextStyle(
                                            fontWeight: FontWeight.w700, fontSize: 13),
                                      ),
                                    ),
                                  ],
                                )
                              : Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Row(
                                      children: [
                                        const Icon(Icons.layers_rounded,
                                            size: 18, color: TolbaColors.primary),
                                        const SizedBox(width: 10),
                                        Text(
                                          '${pfs(l10n.localeName, 'confirmEstimatedSheets')}:',
                                          style: const TextStyle(
                                              fontWeight: FontWeight.w700, fontSize: 13),
                                        ),
                                        const Spacer(),
                                        Text(
                                          '$sheets',
                                          style: const TextStyle(
                                              fontWeight: FontWeight.w900, fontSize: 22),
                                        ),
                                        const SizedBox(width: 6),
                                        Text(
                                          pfs(l10n.localeName, 'confirmSheetsSuffix'),
                                          style: Theme.of(context).textTheme.bodySmall,
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 6),
                                    Text(
                                      pfs(l10n.localeName, 'confirmEstimateNote'),
                                      style: Theme.of(context).textTheme.labelSmall,
                                    ),
                                  ],
                                ),
                        ),
                      ],
                    ),
                  ),
                  if (widget.bridge.settings.simpleMode == false) ...[
                    const SizedBox(height: 16),
                    SectionCard(
                      title: pfs(l10n.localeName, 'setupSectionAdvanced'),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          InfoTile(label: pfs(l10n.localeName, 'setupProtocolLegacy'), value: _draftValue(draft, 'protocol', 'AUTO')),
                          InfoTile(label: l10n.setupPaperSource, value: _draftValue(draft, 'paperSource', 'AUTO')),
                          InfoTile(label: l10n.setupQuality, value: PrintReadiness.optionLabel(setup.qualities, _draftValue(draft, 'quality', 'NORMAL'))),
                          InfoTile(label: pfs(l10n.localeName, 'setupMediaTypeLegacy'), value: _draftValue(draft, 'mediaType', 'Auto')),
                          InfoTile(label: pfs(l10n.localeName, 'setupScalingLegacy'), value: _draftValue(draft, 'scalingMode', 'Fit')),
                        ],
                      ),
                    ),
                  ],
                  // Real warnings from the setup payload.
                  for (final warning in setup.warnings) ...[
                    const SizedBox(height: 12),
                    InlineBanner(
                      variant: InlineBannerVariant.warning,
                      message: warning,
                      dense: true,
                    ),
                  ],
                  // Phase 2: say WHY Print is disabled instead of a silent grey button.
                  for (final blocker in PrintReadiness.blockers(hasPrinter: printer != null, setup: setup)) ...[
                    const SizedBox(height: 12),
                    InlineBanner(
                      variant: InlineBannerVariant.warning,
                      message: PrintReadiness.blockerText(blocker, l10n.localeName),
                      dense: true,
                      actionLabel: blocker == ReadinessBlocker.noPrinter
                          ? pfs(l10n.localeName, 'confirmSelectPrinterCta')
                          : (l10n.localeName == 'ar' ? 'تعديل الإعدادات' : 'Edit settings'),
                      onAction: () => widget.setSection(blocker == ReadinessBlocker.noPrinter
                          ? AppSection.discoveryResults
                          : AppSection.printSetup),
                    ),
                  ],
                  // Real submit failure — retry-safe, button stays enabled.
                  if ((_submitError ?? '').isNotEmpty) ...[
                    const SizedBox(height: 16),
                    InlineBanner(
                      variant: InlineBannerVariant.critical,
                      message: _submitError!,
                      // Phase 2: printer asked for a password -> jump to its page.
                      actionLabel: PrintReadiness.looksLikeAuthFailure(_submitError!)
                          ? (l10n.localeName == 'ar' ? 'إدخال بيانات الطابعة' : 'Enter printer credentials')
                          : null,
                      onAction: PrintReadiness.looksLikeAuthFailure(_submitError!)
                          ? () => widget.setSection(AppSection.printerDetails)
                          : null,
                    ),
                  ],
                  const SizedBox(height: 32),
                  Row(
                    children: [
                      Expanded(
                        child: OutlinedButton(
                          onPressed:
                              _submitting ? null : () => widget.setSection(AppSection.printSetup),
                          style: OutlinedButton.styleFrom(minimumSize: const Size(0, 56)),
                          child: Text(l10n.confirmEditSettings),
                        ),
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        flex: 2,
                        child: FilledButton.icon(
                          key: const Key('confirm-submit'),
                          onPressed: canSubmitNow ? () => _submit(setup) : null,
                          style: FilledButton.styleFrom(minimumSize: const Size(0, 56)),
                          icon: _submitting
                              ? const SizedBox(
                                  width: 24,
                                  height: 24,
                                  child: CircularProgressIndicator(color: Colors.white, strokeWidth: 2))
                              : const Icon(Icons.print_rounded),
                          label: Text(
                            _submitting ? l10n.confirmSending : l10n.confirmStartPrint,
                            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 16),
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 40),
                ],
              ),
            ],
          );
        },
      ),
    );
  }
}
