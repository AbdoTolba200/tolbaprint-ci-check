import '../widgets/a11y_labels.dart';
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/host_message_words.dart';
import '../models/print_defaults.dart';
import '../models/print_preflight.dart';
import '../models/preview_summary.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/section_header.dart';
import '../widgets/banner.dart';
import '../widgets/empty_state.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/skeleton.dart';
import 'print_flow_shared.dart';
import '../widgets/bidi_text.dart';
import '../widgets/printer_card.dart' show PrintersClusterStrings;
import '../widgets/field_label.dart';

/// Step 2 of the print journey: preview the document.
///
/// Real page images come from the core via `previewPageImage` (lazy, cached
/// per preview session, capped for speed). Page selection and range controls
/// call the real toggle/setPageRange bridge methods. Honest states: no file,
/// unrenderable file type, failed thumbnails — each says what actually
/// happened.
///
/// Rotation is a print setting here, not a display trick: the control calls
/// `setPreviewRotation`, the core keeps the turn on the print-source session and
/// `submitPrintPlan` sends it with the job (the direct path rewrites the PDF's own
/// /Rotate). The picture turns because the paper will. The control appears only
/// when the core says this source can carry a rotation.
/// The formats this app can print, mirroring print_readiness.dart's own lists.
/// A type is a type: a short tail that is not on this list is part of the name,
/// not a document format.
const Set<String> knownPreviewFileTypes = {
  'pdf',
  'doc', 'docx', 'odt', 'rtf',
  'xls', 'xlsx', 'xlsm', 'ods',
  'ppt', 'pptx', 'odp',
  'jpg', 'jpeg', 'png', 'gif', 'bmp', 'webp', 'tif', 'tiff',
  'txt', 'csv',
};

const Map<String, String> _typeByMime = {
  'application/pdf': 'PDF',
  'image/jpeg': 'JPG',
  'image/png': 'PNG',
  'image/gif': 'GIF',
  'image/bmp': 'BMP',
  'image/webp': 'WEBP',
  'image/tiff': 'TIFF',
};

/// The tail after the last dot, lower case, or empty when there is none.
String previewExtensionOf(String name) {
  final dot = name.lastIndexOf('.');
  if (dot <= 0 || dot == name.length - 1) return '';
  return name.substring(dot + 1).toLowerCase();
}

/// The card gives the name the whole title line and the type its own place, so a
/// long name never has to carry ".pdf" to the edge of the line to stay truthful.
/// Only a known print format is taken off the title; "تقرير.2024" keeps its tail,
/// because 2024 is not a file type.
String previewNameWithoutExtension(String name) {
  final tail = previewExtensionOf(name);
  if (tail.isEmpty || !knownPreviewFileTypes.contains(tail)) return name;
  return name.substring(0, name.lastIndexOf('.'));
}

/// The type as one plain fact, or empty when it cannot be named. Never invented
/// from a short tail the app does not recognise.
String previewTypeLabel(String mimeType, String fileName) {
  final fromMime = _typeByMime[mimeType.trim().toLowerCase()];
  if (fromMime != null) return fromMime;
  final tail = previewExtensionOf(fileName);
  return knownPreviewFileTypes.contains(tail) ? tail.toUpperCase() : '';
}

class PreviewScreen extends StatefulWidget {
  const PreviewScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<PreviewScreen> createState() => _PreviewScreenState();
}

class _PreviewScreenState extends State<PreviewScreen> {
  final TextEditingController _rangeController = TextEditingController();
  final Map<int, Future<Uint8List?>> _thumbFutures = <int, Future<Uint8List?>>{};
  Uint8List? _pageImage;
  int _currentPage = 1;
  bool _loadingPageImage = false;
  String _loadedPreviewKey = '';

  /// Request token so a slow older page fetch can never overwrite the image
  /// of a newer page (fast page flips no longer race).
  int _pageRequestId = 0;

  /// Re-entrancy guard for the page-selection channel calls (toggle + range).
  bool _selectionBusy = false;

  /// Re-entrancy guard for the rotate channel call.
  bool _rotating = false;

  /// The page viewer pans only while it is zoomed. At 1.0 a one-finger drag
  /// belongs to the page, which is how a reader gets to the rest of the screen.
  final TransformationController _zoom = TransformationController();
  bool _zoomed = false;

  /// Re-entrancy guard for the refresh button.
  bool _syncing = false;

  /// Row 51.99: the host's own summary of this source. Asked once per preview
  /// session and never built here from state the screen already holds.
  PreviewSummaryVm? _summary;
  String _summaryKey = '';

  /// Panning follows the zoom: it is on only while the page is larger than the
  /// viewport. The controller is the only thing that knows the scale, so the
  /// flag is read from it rather than set anywhere else.
  void _onZoomChanged() {
    final zoomed = _zoom.value.getMaxScaleOnAxis() > 1.01;
    if (zoomed != _zoomed && mounted) setState(() => _zoomed = zoomed);
  }

  @override
  void initState() {
    super.initState();
    _zoom.addListener(_onZoomChanged);
    _syncState();
  }

  @override
  void dispose() {
    _zoom.removeListener(_onZoomChanged);
    _rangeController.dispose();
    super.dispose();
  }

  String _previewKey(PreviewStateVm preview) {
    return '${preview.fileName}|${preview.mimeType}|${preview.totalPages}|${preview.pageRange}';
  }

  void _ensurePreviewSession(PreviewStateVm preview) {
    final key = _previewKey(preview);
    if (key == _loadedPreviewKey) return;
    _loadedPreviewKey = key;
    _thumbFutures.clear();
    _currentPage = 1;
    _pageImage = null;
  }

  /// Row 51.99: one ask per preview session. The host's answer is the only source
  /// for the numbers the summary card shows, and a host that does not answer
  /// leaves no card at all rather than an empty one.
  Future<void> _loadSummary() async {
    PreviewSummaryVm? summary;
    try {
      summary = await widget.bridge
          .getPreviewSummary()
          .timeout(const Duration(seconds: 20), onTimeout: () => null);
    } catch (_) {
      summary = null;
    }
    if (!mounted) return;
    setState(() => _summary = summary);
  }

  /// Row 50.63: the setup this printer reported, loaded once per sync so the shortcut can be offered only when the
  /// draft in hand is still this printer's own defaults. Null until an answer arrives, and null when the host gave
  /// none - the shortcut is then simply not offered.
  PrintSetupVm? _defaultsSetup;

  /// Why the shortcut did not open the confirm step, kept on screen until the next attempt.
  String _defaultsNotice = '';

  Future<void> _loadDefaultsSetup() async {
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    if (printerId.isEmpty) {
      _defaultsSetup = null;
      return;
    }
    try {
      final setup = await widget.bridge.currentPrintSetup().timeout(const Duration(seconds: 20));
      // Seed the draft the way the confirm step would, so a fresh document is compared against the printer's own
      // defaults rather than against nothing. A draft that already exists is never overwritten.
      widget.bridge.initializePrintDraft(setup);
      _defaultsSetup = setup;
    } catch (_) {
      _defaultsSetup = null;
    }
  }

  Future<void> _useDefaults() async {
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    if (printerId.isEmpty) return;
    final lang = AppLocalizations.of(context).localeName;
    setState(() => _defaultsNotice = '');
    final result = await openConfirmOnPrinterDefaults(
      bridge: widget.bridge,
      printerId: printerId,
      languageCode: lang,
    );
    if (!mounted) return;
    if (result.opened) {
      widget.setSection(AppSection.printConfirm);
      return;
    }
    setState(() => _defaultsNotice = result.sentence);
    await _loadDefaultsSetup();
  }

  Future<void> _syncState() async {
    if (_syncing) return;
    _syncing = true;
    try {
      // Channel call gated by the refresh button: bounded so a wedged host
      // cannot leave the refresh path dangling.
      await widget.bridge
          .refreshPreviewState()
          .timeout(const Duration(seconds: 20), onTimeout: () {});
    } catch (_) {
      // refreshPreviewState degrades internally; nothing to add here.
    } finally {
      _syncing = false;
    }
    if (!mounted) return;
    final preview = widget.bridge.preview;
    _ensurePreviewSession(preview);
    final summaryKey = _previewKey(preview);
    if (summaryKey != _summaryKey) {
      _summaryKey = summaryKey;
      await _loadSummary();
    }
    _rangeController.text = preview.pageRange;
    if (preview.previewAvailable && preview.totalPages > 0) {
      if (_currentPage < 1 || _currentPage > preview.totalPages) {
        _currentPage = 1;
      }
      await _loadPageImage();
    } else {
      _pageImage = null;
    }
    await _loadDefaultsSetup();
    if (mounted) setState(() {});
  }

  /// A fetch that failed throws, so the thumbnail shows "couldn't load". A host
  /// answer of no image comes back as null, so it shows "no image for this
  /// page". Before this, both were null and read as a failure.
  Future<Uint8List?> _loadThumb(int page) async {
    final r = await widget.bridge.previewPageImageResult(page, maxWidth: 280);
    if (r.error != null) throw StateError(r.error!);
    return r.bytes;
  }

  Future<void> _loadPageImage() async {
    final requestId = ++_pageRequestId;
    setState(() => _loadingPageImage = true);
    Uint8List? bytes;
    try {
      // Bounded: on a wedged channel the honest "page failed to load" state
      // replaces an eternal skeleton.
      bytes = await widget.bridge
          .previewPageImage(_currentPage, maxWidth: 1600)
          .timeout(const Duration(seconds: 20), onTimeout: () => null);
    } catch (_) {
      bytes = null; // honest failure path below
    }
    // Stale response (page flipped again meanwhile) must be dropped.
    if (!mounted || requestId != _pageRequestId) return;
    setState(() {
      _pageImage = bytes;
      _loadingPageImage = false;
    });
  }

  Future<void> _togglePage(int page) async {
    if (!widget.bridge.preview.pageSelectionSupported || _selectionBusy) return;
    _selectionBusy = true;
    try {
      await widget.bridge
          .togglePreviewPage(page)
          .timeout(const Duration(seconds: 20));
    } catch (_) {
      // Keep the last good bridge preview state on failure/timeout.
    } finally {
      _selectionBusy = false;
    }
    if (!mounted) return;
    _rangeController.text = widget.bridge.preview.pageRange;
    setState(() {});
  }

  Future<void> _applyPageRange() async {
    if (!widget.bridge.preview.pageSelectionSupported || _selectionBusy) return;
    _selectionBusy = true;
    try {
      await widget.bridge
          .setPreviewPageRange(_rangeController.text)
          .timeout(const Duration(seconds: 20));
    } catch (_) {
      // Keep the last good bridge preview state on failure/timeout.
    } finally {
      _selectionBusy = false;
    }
    if (!mounted) return;
    _rangeController.text = widget.bridge.preview.pageRange;
    setState(() {});
  }

  /// Spec 9.1: steps the document a quarter turn clockwise. The value goes to the
  /// core, which keeps it on the print-source session and sends it with the plan,
  /// so this turns the printed page and not only the picture on screen.
  Future<void> _rotateAllPages() async {
    if (!widget.bridge.preview.rotationSupported || _rotating) return;
    _rotating = true;
    try {
      await widget.bridge
          .setPreviewRotation((widget.bridge.preview.rotationDegrees + 90) % 360)
          .timeout(const Duration(seconds: 20));
    } catch (_) {
      // Keep the last good bridge preview state on failure/timeout.
    } finally {
      _rotating = false;
    }
    if (!mounted) return;
    setState(() {});
  }

  Future<Uint8List?> _thumbFuture(int page) {
    return _thumbFutures.putIfAbsent(page, () => _loadThumb(page));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final preview = widget.bridge.preview;
    _ensurePreviewSession(preview);
    final selectedPages = preview.selectedPages.toSet();
    final typeLabel = previewTypeLabel(preview.mimeType, preview.fileName);
    final supportsSelection = preview.pageSelectionSupported;
    final supportsRotation = preview.rotationSupported;
    final quarterTurns = preview.rotationDegrees ~/ 90;
    final canRenderPages = preview.previewAvailable && preview.totalPages > 0;
    // A PDF or an image is a type this app says it shows directly (print_source_screen.dart's
    // supported-types card). When the host supplies no pages for one of those, the file is not
    // "a type that cannot be shown" - the preview simply was not produced, and the two states
    // must not wear the same sentence.
    final rendersDirectly = preview.mimeType.toLowerCase() == 'application/pdf' ||
        preview.mimeType.toLowerCase().startsWith('image/');
    final pageCountForList = preview.totalPages.clamp(0, 120);
    final crossAxisCount =
        (MediaQuery.sizeOf(context).width ~/ 180).clamp(2, 5);

    // One action, and its label is the next step in the flow. When the host
    // refuses the job the action is disabled and the reason sits right above it.
    final printerChosen = (widget.bridge.selectedPrinterId ?? '').isNotEmpty;
    final previewProduced = preview.hasSource && canRenderPages;
    final String barLabel;
    final VoidCallback? barAction;
    if (!previewProduced) {
      barLabel = l10n.previewChooseFile;
      barAction = () => widget.setSection(AppSection.printSource);
    } else if (!printerChosen) {
      // The label names the step that is actually next. It must never ask for a
      // printer that is already chosen.
      barLabel = l10n.previewChoosePrinter;
      barAction = preview.canSubmit
          ? () => widget.setSection(AppSection.discoveryResults)
          : null;
    } else {
      barLabel = l10n.previewContinueToPrint;
      barAction = preview.canSubmit
          ? () => widget.setSection(AppSection.printSetup)
          : null;
    }
    // The host's own message and any error are already on screen in the file
    // card, so this banner says what the button cannot do and points at them
    // rather than repeating them in a second place.
    final blockedReason =
        previewProduced && !preview.canSubmit ? pfs(l10n.localeName, 'previewBlockedReason') : null;

    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: ListView(
            padding: const EdgeInsets.fromLTRB(24, 24, 24, 160),
            children: [
              const PrintFlowStepper(current: PrintFlowStep.preview),
              const SizedBox(height: 20),
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(
                    child: SectionHeader(
                      title: l10n.previewTitle,
                      subtitle: l10n.previewSubtitle,
                    ),
                  ),
                  // Refresh lives in the header: the bar carries one action only.
                  IconButton.filledTonal(
                    key: const Key('preview-refresh'),
                    tooltip: a11yLabel(context, 'refresh'),
                    // Re-entrancy guard: a wedged refresh cannot stack calls.
                    onPressed: _syncing ? null : _syncState,
                    icon: const Icon(Icons.refresh_rounded),
                  ),
                ],
              ),
              const SizedBox(height: 24),
              // File identity + honest error surfacing.
              GlassCard(
                padding: const EdgeInsets.all(20),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        const Icon(Icons.description_rounded, color: TolbaColors.primary),
                        const SizedBox(width: 12),
                        Expanded(
                          child: BidiText(
                            preview.fileName.isNotEmpty
                                ? previewNameWithoutExtension(preview.fileName)
                                : l10n.previewNoFileSelected,
                            style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                      ],
                    ),
                    if (typeLabel.isNotEmpty || preview.totalPages > 0) ...[
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 8,
                        runSpacing: 6,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          if (typeLabel.isNotEmpty) _InfoChip(label: typeLabel),
                          if (preview.totalPages > 0)
                            BidiText(
                              l10n.setupPagesCount('${preview.totalPages}'),
                              style: Theme.of(context).textTheme.labelSmall,
                            ),
                        ],
                      ),
                    ],
                    if (hostMessageText(l10n.localeName, preview.userMessageKey, preview.userMessage)
                        .isNotEmpty) ...[
                      const SizedBox(height: 12),
                      BidiText(
                        hostMessageText(l10n.localeName, preview.userMessageKey, preview.userMessage),
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ],
                    if ((preview.error ?? '').isNotEmpty) ...[
                      const SizedBox(height: 12),
                      InlineBanner(
                        variant: InlineBannerVariant.critical,
                        message: l10n.previewErrorPrefix,
                        dense: true,
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(height: 24),
              // Row 51.99: the host's own summary, drawn only when it answered with
              // something this screen does not already hold.
              if (_summary?.hasSomethingToShow ?? false) ...[
                _PreviewSummaryCard(
                  summary: _summary!,
                  formatNumeral: widget.bridge.numeralText,
                ),
                const SizedBox(height: 24),
              ],
              if (!preview.hasSource)
                FadeSlideIn(
                  child: EmptyState(
                    icon: Icons.upload_file_rounded,
                    title: l10n.previewNoFileTitle,
                    message: l10n.previewNoFileBody,
                    actionLabel: l10n.previewChooseFile,
                    onAction: () => widget.setSection(AppSection.printSource),
                  ),
                )
              else if (!canRenderPages)
                FadeSlideIn(
                  child: EmptyState(
                    icon: rendersDirectly
                        ? Icons.hourglass_empty_rounded
                        : Icons.hide_image_rounded,
                    title: rendersDirectly
                        ? l10n.previewNotRenderedTitle
                        : l10n.previewUnavailableTitle,
                    message: rendersDirectly
                        ? l10n.previewNotRenderedBody
                        : l10n.previewUnavailableBody,
                    // A person who lands here has a file and no preview. Whatever the gate says, the
                    // screen owes them a next step: send it anyway when the job can be submitted, and
                    // otherwise the way back to choose a different file. Run 57's dump of this screen
                    // had neither control in the tree, which is a dead end, not a state.
                    actionLabel: preview.canSubmit
                        ? l10n.previewContinueToPrint
                        : l10n.previewChooseFile,
                    onAction: preview.canSubmit
                        ? () => widget.setSection(AppSection.discoveryResults)
                        : () => widget.setSection(AppSection.printSource),
                  ),
                )
              else ...[
                // Main page viewer with zoom.
                GlassCard(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    children: [
                      Row(
                        children: [
                          IconButton.filledTonal(
                            key: const Key('preview-prev-page'),
                            tooltip: a11yLabel(context, 'previous'),
                            onPressed: _currentPage > 1
                                ? () async {
                                    setState(() => _currentPage--);
                                    await _loadPageImage();
                                  }
                                : null,
                            icon: const Icon(Icons.chevron_left_rounded),
                          ),
                          const Spacer(),
                          Text(
                            l10n.previewPageOf(_currentPage, preview.totalPages),
                            style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                          ),
                          const Spacer(),
                          IconButton.filledTonal(
                            key: const Key('preview-next-page'),
                            tooltip: a11yLabel(context, 'next'),
                            onPressed: _currentPage < preview.totalPages
                                ? () async {
                                    setState(() => _currentPage++);
                                    await _loadPageImage();
                                  }
                                : null,
                            icon: const Icon(Icons.chevron_right_rounded),
                          ),
                        ],
                      ),
                      const SizedBox(height: 16),
                      AnimatedContainer(
                        duration: TolbaMotion.of(context, TolbaMotion.medium),
                        constraints: const BoxConstraints(minHeight: 380, maxHeight: 500),
                        decoration: BoxDecoration(
                          borderRadius: BorderRadius.circular(24),
                          color: Theme.of(context).colorScheme.surface.withValues(alpha: 0.3),
                        ),
                        child: Center(
                          child: AnimatedSwitcher(
                            duration: TolbaMotion.of(context, TolbaMotion.medium),
                            child: _loadingPageImage
                                ? const SkeletonBox(
                                    key: ValueKey('preview-page-loading'),
                                    width: 320,
                                    height: 420,
                                    radius: 16,
                                  )
                                : _pageImage == null
                                    ? Padding(
                                        key: const ValueKey('preview-page-failed'),
                                        padding: const EdgeInsets.all(24),
                                        child: Column(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            const Icon(Icons.broken_image_rounded,
                                                size: 40, color: TolbaColors.warning),
                                            const SizedBox(height: 12),
                                            Text(
                                              l10n.previewPageLoadFailed,
                                              textAlign: TextAlign.center,
                                              style: Theme.of(context).textTheme.bodyMedium,
                                            ),
                                          ],
                                        ),
                                      )
                                    : InteractiveViewer(
                                        key: ValueKey('preview-page-$_currentPage'),
                                        transformationController: _zoom,
                                        panEnabled: _zoomed,
                                        minScale: 0.5,
                                        maxScale: 4.0,
                                        child: ClipRRect(
                                          borderRadius: BorderRadius.circular(16),
                                          // The page is drawn turned because the
                                          // job is sent turned; this is the same
                                          // quarter turn, not a separate state.
                                          child: RotatedBox(
                                            key: const Key('preview_page_image_rotated'),
                                            quarterTurns: quarterTurns,
                                            // Decode at display size: the viewer
                                            // area is height-bound ~500dp, so a
                                            // DPR-aware cacheWidth keeps the
                                            // full-res raster out of memory.
                                            child: Image.memory(
                                              _pageImage!,
                                              fit: BoxFit.contain,
                                              cacheWidth: (MediaQuery.sizeOf(context).width *
                                                      MediaQuery.devicePixelRatioOf(context))
                                                  .round()
                                                  .clamp(600, 1600),
                                            ),
                                          ),
                                        ),
                                      ),
                          ),
                        ),
                      ),
                      const SizedBox(height: 8),
                      Text(
                        pfs(l10n.localeName, 'previewZoomHint'),
                        style: Theme.of(context).textTheme.labelSmall,
                      ),
                      if (supportsRotation) ...[
                        const SizedBox(height: 4),
                        Row(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            BidiText(
                              pfsFmt(l10n.localeName, 'previewRotationLabel',
                                  values: {'deg': '${preview.rotationDegrees}'}),
                              key: const Key('preview_rotation_label'),
                              style: Theme.of(context).textTheme.labelSmall,
                            ),
                            const SizedBox(width: 8),
                            IconButton.filledTonal(
                              key: const Key('preview_rotate_button'),
                              tooltip: a11yLabel(context, 'rotate'),
                              onPressed: _rotating ? null : _rotateAllPages,
                              icon: const Icon(Icons.rotate_right_rounded),
                            ),
                          ],
                        ),
                      ],
                      if (supportsSelection) ...[
                        const SizedBox(height: 16),
                        PremiumButton(
                          onPressed: () => _togglePage(_currentPage),
                          label: selectedPages.contains(_currentPage)
                              ? l10n.previewToggleExclude
                              : l10n.previewToggleInclude,
                          icon: selectedPages.contains(_currentPage)
                              ? Icons.remove_circle_outline_rounded
                              : Icons.add_circle_outline_rounded,
                        ),
                      ],
                    ],
                  ),
                ),
                if (!supportsSelection) ...[
                  const SizedBox(height: 16),
                  InlineBanner(
                    variant: InlineBannerVariant.info,
                    message: pfs(l10n.localeName, 'previewSelectionUnsupportedNote'),
                    dense: true,
                  ),
                ],
                if (supportsSelection) ...[
                  const SizedBox(height: 24),
                  GlassCard(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          l10n.previewCustomRangeTitle,
                          style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                        ),
                        const SizedBox(height: 16),
                        TextField(
                          controller: _rangeController,
                          decoration: InputDecoration(
                            label: fieldLabel(l10n.previewRangeLabel),
                            hintText: l10n.previewRangeHint,
                            suffixIcon: IconButton(tooltip: a11yLabel(context, 'apply'), 
                              icon: const Icon(Icons.check_circle_rounded, color: TolbaColors.primary),
                              onPressed: _applyPageRange,
                            ),
                          ),
                        ),
                        const SizedBox(height: 12),
                        Wrap(
                          spacing: 8,
                          runSpacing: 8,
                          children: [
                            _InfoChip(label: l10n.previewCurrentlySelected(preview.pageRange)),
                            _InfoChip(label: l10n.previewSelectedCount(preview.selectedPages.length)),
                          ],
                        ),
                      ],
                    ),
                  ),
                ],
                const SizedBox(height: 24),
                // Page grid with per-page selection toggles and shimmer
                // placeholders while each thumbnail loads.
                GlassCard(
                  padding: const EdgeInsets.all(24),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        l10n.previewGalleryTitle,
                        style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                      ),
                      const SizedBox(height: 20),
                      LayoutBuilder(builder: (context, constraints) {
                        const spacing = 12.0;
                        final thumbWidth =
                            (constraints.maxWidth - spacing * (crossAxisCount - 1)) / crossAxisCount;
                        return Wrap(
                          spacing: spacing,
                          runSpacing: spacing,
                          children: [
                            for (var page = 1; page <= pageCountForList; page++)
                              SizedBox(
                                width: thumbWidth,
                                child: _PageThumbnail(
                                  page: page,
                                  selected: selectedPages.contains(page),
                                  current: page == _currentPage,
                                  supportsSelection: supportsSelection,
                                  quarterTurns: quarterTurns,
                                  imageFuture: _thumbFuture(page),
                                  onOpen: () async {
                                    setState(() => _currentPage = page);
                                    await _loadPageImage();
                                  },
                                  onToggle: () => _togglePage(page),
                                ),
                              ),
                          ],
                        );
                      }),
                      if (preview.totalPages > pageCountForList) ...[
                        const SizedBox(height: 16),
                        Text(
                          l10n.previewGalleryLimited(pageCountForList),
                          style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline),
                        ),
                      ],
                    ],
                  ),
                ),
              ],
              // The way forward is the bar pinned to the bottom of the screen,
              // so the body ends here instead of two screens below the fold.
              SizedBox(height: 24 + MediaQuery.paddingOf(context).bottom),
            ],
          ),
        ),
        Positioned(
          left: 0,
          right: 0,
          bottom: 0,
          child: SafeArea(
            top: false,
            child: Container(
              padding: const EdgeInsets.fromLTRB(20, 10, 20, 10),
              decoration: BoxDecoration(
                color: Theme.of(context).colorScheme.surface,
                border: Border(
                  top: BorderSide(color: Theme.of(context).colorScheme.outlineVariant),
                ),
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (blockedReason != null) ...[
                    InlineBanner(
                      variant: preview.error != null && preview.error!.isNotEmpty
                          ? InlineBannerVariant.critical
                          : InlineBannerVariant.info,
                      message: blockedReason,
                      dense: true,
                    ),
                    const SizedBox(height: 10),
                  ],
                  SizedBox(
                    width: double.infinity,
                    child: PremiumButton(
                      key: const Key('preview-primary-action'),
                      onPressed: barAction,
                      label: barLabel,
                      icon: barAction == null
                          ? Icons.block_rounded
                          : (previewProduced ? Icons.print_rounded : Icons.upload_file_rounded),
                    ),
                  ),
                  // Row 50.63: the explicit way to the confirm step on this printer's own reported defaults,
                  // offered only while the draft in hand is still exactly those defaults. The primary action above
                  // keeps going to the setup screen, unchanged; this one opens the summary and never prints.
                  if (printerChosen &&
                      previewProduced &&
                      preview.canSubmit &&
                      _defaultsSetup != null &&
                      _defaultsSetup!.canSubmit &&
                      draftAtHostDefaults(widget.bridge.printDraft, _defaultsSetup!)) ...[
                    const SizedBox(height: 8),
                    SizedBox(
                      width: double.infinity,
                      height: 48,
                      child: OutlinedButton.icon(
                        key: const Key('preview-use-defaults'),
                        onPressed: _useDefaults,
                        icon: const Icon(Icons.bolt_rounded, size: 20),
                        label: Text(PrintersClusterStrings.of(context, 'useDefaults')),
                      ),
                    ),
                  ],
                  if (_defaultsNotice.isNotEmpty) ...[
                    const SizedBox(height: 10),
                    InlineBanner(
                      key: const Key('preview-defaults-notice'),
                      variant: InlineBannerVariant.warning,
                      message: _defaultsNotice,
                      dense: true,
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }
}

/// Row 51.99: the host's own summary of the file, drawn only from the answer to
/// `getPreviewSummary`. It carries the two facts the rest of this screen does not
/// hold, the source's size and the blank pages the host's scan found, and it is not
/// drawn at all when the host gave neither: an empty panel reads as a failure.
///
/// Nothing in here is computed from another field. A size read off the preview state,
/// or a blank count worked out from the page list, would be a second summary that can
/// disagree with the host's, and two answers are worse than one.
class _PreviewSummaryCard extends StatelessWidget {
  const _PreviewSummaryCard({
    required this.summary,
    required this.formatNumeral,
  });

  final PreviewSummaryVm summary;

  /// The app's numeral style, so the digits here are the digits the rest of the
  /// screen shows.
  final String Function(String) formatNumeral;

  /// The host's byte count, said the same way the source screen says it.
  String _sizeText(int bytes) {
    if (bytes < 1024) return '$bytes B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final size = summary.sizeBytes;
    return GlassCard(
      key: const Key('preview-summary'),
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          BidiText(
            pfs(l10n.localeName, 'previewSummaryTitle'),
            style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 15),
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (size != null)
                _InfoChip(
                  key: const Key('preview-summary-size'),
                  label: formatNumeral(_sizeText(size)),
                ),
              // Only when the scan ran and found pages. A scan that found none is
              // not the same fact as "this file has no blank pages", so it says
              // nothing rather than a zero.
              if (summary.blankPages.isNotEmpty)
                _InfoChip(
                  key: const Key('preview-summary-blanks'),
                  label: _blankPagesText(
                    l10n.localeName,
                    summary.blankPages.length,
                    formatNumeral,
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }
}

/// The count of blank pages in the Arabic the app speaks: one, two, a few, many.
String _blankPagesText(
  String localeName,
  int count,
  String Function(String) formatNumeral,
) {
  final key = count == 1
      ? 'previewSummaryBlankOne'
      : count == 2
          ? 'previewSummaryBlankTwo'
          : count <= 10
              ? 'previewSummaryBlankFew'
              : 'previewSummaryBlankMany';
  return pfsFmt(localeName, key, values: {'n': formatNumeral('$count')});
}

class _InfoChip extends StatelessWidget {
  const _InfoChip({super.key, required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
      decoration: BoxDecoration(
        color: TolbaColors.primary.withValues(alpha: 0.1),
        borderRadius: BorderRadius.circular(100),
      ),
      child: Text(
        label,
        style: TextStyle(
          fontSize: 12,
          fontWeight: FontWeight.w900,
          color: TolbaColors.accentTextOf(context),
        ),
      ),
    );
  }
}

class _PageThumbnail extends StatelessWidget {
  const _PageThumbnail({
    required this.page,
    required this.selected,
    required this.current,
    required this.supportsSelection,
    required this.quarterTurns,
    required this.imageFuture,
    required this.onOpen,
    required this.onToggle,
  });

  final int page;
  final bool selected;
  final bool current;
  final bool supportsSelection;

  /// The same quarter turn the job carries, so a thumbnail never shows a page
  /// upright that will print sideways.
  final int quarterTurns;
  final Future<Uint8List?> imageFuture;
  final VoidCallback onOpen;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    const primary = TolbaColors.primary;
    return InkWell(
      onTap: onOpen,
      borderRadius: BorderRadius.circular(20),
      child: AnimatedContainer(
        duration: TolbaMotion.of(context, TolbaMotion.medium),
        padding: const EdgeInsets.all(8),
        decoration: BoxDecoration(
          color: current ? primary.withValues(alpha: 0.08) : Colors.transparent,
          borderRadius: BorderRadius.circular(20),
          border: Border.all(
            color: current
                ? primary
                : (selected ? primary.withValues(alpha: 0.3) : Colors.transparent),
            width: 2,
          ),
        ),
        child: Column(
          children: [
            SizedBox(
              height: 150,
              width: double.infinity,
              child: FutureBuilder<Uint8List?>(
                future: imageFuture,
                builder: (context, snapshot) {
                  if (snapshot.connectionState == ConnectionState.waiting) {
                    // Shimmer placeholder — never a fake thumbnail.
                    return const SkeletonBox(radius: 14);
                  }
                  if (!snapshot.hasError && snapshot.data == null) {
                    return Container(
                      key: const Key('preview-thumb-no-image'),
                      decoration: BoxDecoration(
                        color: Theme.of(context).colorScheme.surfaceContainerHighest,
                        borderRadius: BorderRadius.circular(14),
                      ),
                      alignment: Alignment.center,
                      child: Text(
                        l10n.localeName == 'ar'
                            ? 'لا توجد صورة لهذه الصفحة'
                            : 'No image for this page',
                        textAlign: TextAlign.center,
                        style: const TextStyle(fontSize: 9, color: Colors.grey),
                        maxLines: 2,
                      ),
                    );
                  }
                  if (snapshot.data == null) {
                    return Container(
                      key: const Key('preview-thumb-failed'),
                      decoration: BoxDecoration(
                        color: Theme.of(context).colorScheme.surfaceContainerHighest,
                        borderRadius: BorderRadius.circular(14),
                      ),
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          const Icon(Icons.broken_image_rounded, color: Colors.grey),
                          const SizedBox(height: 6),
                          Text(
                            l10n.previewPageLoadFailed,
                            textAlign: TextAlign.center,
                            style: const TextStyle(fontSize: 9, color: Colors.grey),
                            maxLines: 2,
                          ),
                        ],
                      ),
                    );
                  }
                  return ClipRRect(
                    borderRadius: BorderRadius.circular(14),
                    child: RotatedBox(
                      quarterTurns: quarterTurns,
                      child: Image.memory(snapshot.data!, fit: BoxFit.cover),
                    ),
                  );
                },
              ),
            ),
            const SizedBox(height: 10),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Expanded(
                  child: Text(
                    l10n.previewThumbnailPage(page),
                    style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 12),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    textAlign: TextAlign.center,
                  ),
                ),
                if (supportsSelection)
                  GestureDetector(
                    onTap: onToggle,
                    child: Icon(
                      selected ? Icons.check_circle_rounded : Icons.circle_outlined,
                      color: selected ? primary : Colors.grey,
                      size: 20,
                    ),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
