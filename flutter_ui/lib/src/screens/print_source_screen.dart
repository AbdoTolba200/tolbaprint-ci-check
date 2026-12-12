import '../models/last_document.dart';
import '../models/office_note_text.dart';
import '../models/reader_layout.dart';
import '../models/printer_name_collision.dart';
import '../models/short_mime.dart';
import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/article_print_card.dart';
import '../widgets/bidi_text.dart' show bidiDirectionOf, isolateBidiRuns;
import '../widgets/empty_state.dart';
import '../widgets/link_print_card.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/reader_layout_fields.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import 'print_flow_shared.dart';
import 'print_readiness.dart';
import 'quick_print_door_words.dart';

/// Step 1 of the print journey: pick a document.
///
/// The picker drives the real `pickPrintSource` bridge call; the "current
/// document" card renders whatever `bridge.preview` honestly reports (recent
/// docs state — the core keeps a single preview session). Nothing is invented
/// when no document is selected: an honest EmptyState is shown instead.
class PrintSourceScreen extends StatefulWidget {
  const PrintSourceScreen({
    super.key,
    required this.bridge,
    required this.setSection,
    this.takeAutoUseLast,
  });

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  /// 50.51: a launcher shortcut can ask for the last document. It answers true once, and the screen
  /// then takes the same action its own button takes - one implementation, whichever door was used.
  final bool Function()? takeAutoUseLast;

  @override
  State<PrintSourceScreen> createState() => _PrintSourceScreenState();
}

class _PrintSourceScreenState extends State<PrintSourceScreen> {
  bool _picking = false;

  /// Spec 1103/524 with the previewBeforePrint setting: the full path is document, preview, page
  /// selection, settings, send. Off means the preview stop is skipped and the document goes straight
  /// to the settings. The share card's one-press Print is the spec's ask for the share path (50.3,
  /// 50.7) and does not go through here.
  AppSection get _previewOrSetup =>
      widget.bridge.settings.previewBeforePrint ? AppSection.preview : AppSection.printSetup;

  /// 8.30: the file the host's Office route note was last asked for.
  String _notedFile = '';

  /// 52.19b/52.19c: the one article layout this screen holds, and the control above the article card sets
  /// it. The estimate and the render are both told this value, so the page count on the card and the page
  /// the host lays the file out on cannot come from two different layouts.
  ReaderLayout _articleLayout = const ReaderLayout();

  /// 50.2: reuse the last document in one tap instead of the four-step path.
  Future<void> _useLast() async {
    if (_picking) return;
    final locale = AppLocalizations.of(context).localeName;
    final messenger = ScaffoldMessenger.maybeOf(context);
    setState(() => _picking = true);
    ({bool ok, LastDocumentFailure? failure}) r =
        (ok: false, failure: LastDocumentFailure.unknown);
    try {
      r = await widget.bridge
          .useLastDocument()
          .timeout(const Duration(seconds: 20),
              onTimeout: () => (ok: false, failure: LastDocumentFailure.unknown));
    } finally {
      if (mounted) setState(() => _picking = false);
    }
    if (!mounted) return;
    if (r.ok) {
      widget.setSection(_previewOrSetup);
    } else {
      messenger?.showSnackBar(SnackBar(
        content: Text(lastDocumentFailureText(
            locale, r.failure ?? LastDocumentFailure.unknown)),
      ));
    }
  }

  @override
  void initState() {
    super.initState();
    // Phase 2e: fewer taps. With no printer chosen yet, use the printer the user
    // flagged as default (their explicit setting). Never printers.first.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final current = widget.bridge.selectedPrinterId ?? '';
      if (current.isNotEmpty && widget.bridge.printerById(current) != null) return;
      for (final p in widget.bridge.printers) {
        if (p.isDefault) {
          widget.bridge.selectPrinter(p.id);
          if (mounted) setState(() {});
          return;
        }
      }
    });
    // 50.51: the launcher shortcut that says "print the last document" arrives here. Asked once, after the
    // first frame, because the action reports a failure through the messenger and there is no messenger before
    // the shell is built.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      if (widget.takeAutoUseLast?.call() ?? false) _useLast();
    });
  }

  Future<void> _pick() async {
    setState(() => _picking = true);
    try {
      // Channel call gates this button: a 20s watchdog keeps the CTA alive if
      // the host document picker never answers (busy flag must never stick).
      final picked = await widget.bridge
          .pickPrintSource()
          .timeout(const Duration(seconds: 20), onTimeout: () => false);
      if (!mounted) return;
      if (picked) {
        widget.setSection(_previewOrSetup);
      } else {
        // A picker that could not open is not the same as a pick that was cancelled: the host says
        // which one it was, and this is the moment the person is trying to choose what to print, so
        // silence here reads as a broken button.
        final failure = widget.bridge.lastPickFailure;
        if (failure.isNotEmpty) {
          ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(
            content: Text('${pfs(AppLocalizations.of(context).localeName, 'sourcePickFailed')} $failure'),
          ));
        }
      }
    } catch (_) {
      // A watchdog trip or an unexpected error still leaves the button re-enabled. The host's own
      // failure path is the one that reports a reason, and it is handled above.
    } finally {
      if (mounted) setState(() => _picking = false);
    }
  }

  String _formatSize(int bytes) {
    if (bytes < 0) return '';
    if (bytes < 1024) return '$bytes B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final preview = widget.bridge.preview;
    final known = widget.bridge.previewKnown;
    final hasSource = preview.hasSource;
    // 8.30: the Office route sentence is the host's, asked for when the file changes. The ask is
    // post-frame so build stays pure and no channel call happens inside it.
    final currentFile = preview.fileName;
    if (currentFile != _notedFile) {
      _notedFile = currentFile;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) widget.bridge.refreshOfficeNote(currentFile);
      });
    }

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          const PrintFlowStepper(current: PrintFlowStep.source),
          const SizedBox(height: 12),
          _TargetPrinterRow(bridge: widget.bridge, setSection: widget.setSection),
          const _QuickPrintDoorLine(),
          const SizedBox(height: 20),
          SectionHeader(
            title: l10n.sourceTitle,
            subtitle: l10n.sourceSubtitle,
          ),
          const SizedBox(height: 24),
          // Current document (bridge.preview state) — honest: only rendered
          // when the core reports a real source.
          if (hasSource)
            StaggeredEntrance(
              index: 0,
              child: GlassCard(
                padding: const EdgeInsets.all(20),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Container(
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: TolbaColors.primary.withValues(alpha: 0.1),
                            borderRadius: BorderRadius.circular(TolbaRadius.md),
                          ),
                          child: const Icon(
                            Icons.insert_drive_file_rounded,
                            color: TolbaColors.primary,
                          ),
                        ),
                        const SizedBox(width: 16),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                pfs(l10n.localeName, 'sourceDocCardTitle'),
                                style: Theme.of(context).textTheme.labelSmall,
                              ),
                              const SizedBox(height: 2),
                              Text(
                                preview.fileName,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: Theme.of(context)
                                    .textTheme
                                    .titleMedium
                                    ?.copyWith(fontWeight: FontWeight.w800),
                              ),
                            ],
                          ),
                        ),
                        if ((preview.error ?? '').isNotEmpty)
                          Semantics(
                            label: l10n.sourceErrorLabel,
                            child: Icon(
                              Icons.error_rounded,
                              color: Theme.of(context).colorScheme.error,
                            ),
                          ),
                      ],
                    ),
                    const SizedBox(height: 12),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: [
                        if (preview.totalPages > 0)
                          _MetaChip(
                            icon: Icons.auto_stories_rounded,
                            label: l10n.setupPagesCount(widget.bridge.numeralText('${preview.totalPages}')),
                          ),
                        if (preview.sizeBytes >= 0)
                          _MetaChip(
                            icon: Icons.sd_storage_rounded,
                            label: widget.bridge.numeralText(_formatSize(preview.sizeBytes)),
                          ),
                        if (preview.mimeType.isNotEmpty)
                          _MetaChip(
                            icon: Icons.category_rounded,
                            label: shortMimeLabel(preview.mimeType),
                          ),
                      ],
                    ),
                    if (preview.userMessage.isNotEmpty) ...[
                      const SizedBox(height: 12),
                      Text(
                        preview.userMessage,
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ],
                    // An error is never an icon on its own: it always has text that a screen reader
                    // reports and a sighted user can read, even when the core sent no message.
                    if ((preview.error ?? '').isNotEmpty) ...[
                      const SizedBox(height: 12),
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(
                            Icons.error_rounded,
                            size: 20,
                            color: Theme.of(context).colorScheme.error,
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              preview.userMessage.isNotEmpty
                                  ? preview.userMessage
                                  : l10n.sourceErrorBody,
                              style: Theme.of(context)
                                  .textTheme
                                  .bodySmall
                                  ?.copyWith(color: Theme.of(context).colorScheme.error),
                            ),
                          ),
                        ],
                      ),
                    ],
                    Builder(builder: (context) {
                      // Spec 8: when the selected printer reported its accepted
                      // formats, warn before printing a file it did not list.
                      final targetPrinter = widget.bridge
                          .printerById(widget.bridge.selectedPrinterId ?? '');
                      final support = DocumentSupportCheck.check(
                        preview.fileName,
                        l10n.localeName,
                        documentFormats: targetPrinter?.documentFormats ?? const [],
                        mimeType: preview.mimeType,
                      );
                      // 8.30: when the host answered with its own Office route sentence, that is
                      // what the screen shows, verbatim. The screen's own reading of the extension
                      // is only the fallback for a file the host has no note for.
                      final hostNote = widget.bridge.officeNote;
                      // Row 50.85: the host's note in the language in use. When the host NAMES the
                      // sentence, the confirm step words it and this step keeps its own support sentence
                      // instead - this step has no card body under the note, so the support sentence is
                      // the only account of what the format loses that a person gets here. With no key
                      // the shared chain decides: key, then route, then the host's own words.
                      final keyed = widget.bridge.officeNoteKey.isNotEmpty;
                      final wordedNote = keyed
                          ? ''
                          : OfficeNoteText.resolve(
                              l10n.localeName,
                              key: '',
                              params: widget.bridge.officeNoteParams,
                              route: widget.bridge.officeRoute,
                              needsUserApproval: widget.bridge.officeNeedsApproval,
                              hostNote: hostNote,
                            );
                      final shownNote = keyed
                          ? support.message
                          : (wordedNote.isNotEmpty ? wordedNote : support.message);
                      final blocked = support.level == DocumentSupport.unsupported;
                      return Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          if (shownNote.isNotEmpty) ...[
                            const SizedBox(height: 12),
                            Row(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Icon(
                                  blocked ? Icons.block_rounded : Icons.info_outline_rounded,
                                  size: 20,
                                  color: blocked ? Theme.of(context).colorScheme.error : TolbaColors.warning,
                                ),
                                const SizedBox(width: 8),
                                Expanded(
                                  // 52.19c: the host's sentence can be Arabic on an English screen, and the
                                  // paragraph used to inherit the screen's LTR base, which reverses its clauses
                                  // for an Arabic reader and puts the dash and the full stop on the wrong side.
                                  // The direction comes from the sentence through the app's own helper
                                  // (bidiDirectionOf), the Latin runs inside an Arabic sentence are isolated
                                  // (isolateBidiRuns) so Word and (DOCX/XLSX/PPTX) keep their order, and Text
                                  // stays the widget so nothing else about the line moves. An LTR sentence is
                                  // returned untouched by the isolate helper and keeps the screen's direction.
                                  child: Text(
                                    isolateBidiRuns(shownNote),
                                    key: const ValueKey('source-support-message'),
                                    textDirection: bidiDirectionOf(shownNote),
                                    textAlign: TextAlign.start,
                                    style: Theme.of(context).textTheme.bodySmall,
                                  ),
                                ),
                              ],
                            ),
                          ],
                          const SizedBox(height: 16),
                          PremiumButton(
                            onPressed: blocked ? null : () => widget.setSection(_previewOrSetup),
                            label: l10n.sourceContinuePreview,
                            icon: Icons.arrow_forward_rounded,
                          ),
                        ],
                      );
                    }),
                  ],
                ),
              ),
            )
          else if (!known)
            // The core has not answered yet, so this is not "no file" and must not say so.
            StaggeredEntrance(
              index: 0,
              child: EmptyState(
                icon: Icons.hourglass_empty_rounded,
                title: l10n.previewNotKnownTitle,
                message: l10n.previewNotKnownBody,
              ),
            )
          else
            StaggeredEntrance(
              index: 0,
              child: EmptyState(
                compact: true,
                icon: Icons.upload_file_rounded,
                title: l10n.previewNoFileTitle,
                message: pfs(l10n.localeName, 'sourceRecentEmpty'),
              ),
            ),
          const SizedBox(height: 24),
          // Browse CTA — the real document picker.
          StaggeredEntrance(
            index: 1,
            child: GlassCard(
              padding: const EdgeInsets.all(24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          gradient: TolbaGradients.brand,
                          borderRadius: BorderRadius.circular(TolbaRadius.md),
                        ),
                        child: const Icon(Icons.folder_open_rounded, color: Colors.white),
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        child: Text(
                          pfs(l10n.localeName, 'sourceBrowseTitle'),
                          style: Theme.of(context)
                              .textTheme
                              .titleMedium
                              ?.copyWith(fontWeight: FontWeight.w800),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 20),
                  PremiumButton(
                    onPressed: _picking ? null : _pick,
                    label: _picking
                        ? l10n.sourceOpening
                        : (hasSource ? l10n.sourceChangeFile : pfs(l10n.localeName, 'sourcePickCta')),
                    icon: Icons.upload_file_rounded,
                  ),
                  const SizedBox(height: 12),
                  OutlinedButton.icon(
                    key: const Key('source-use-last-document'),
                    onPressed: _picking ? null : _useLast,
                    icon: const Icon(Icons.history_rounded),
                    label: Text(lastDocumentText(l10n.localeName, 'button')),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 24),
          // Spec 52: print a PDF/JPEG/PNG from a pasted link (file download only).
          StaggeredEntrance(
            index: 2,
            child: LinkPrintCard(
              fetch: widget.bridge.fetchUrlForPrint,
              useFile: widget.bridge.useScannedFile,
              onReady: () {
                if (mounted) widget.setSection(_previewOrSetup);
              },
            ),
          ),
          const SizedBox(height: 24),
          // Row 52.23: print an article page from a link (ads stripped, protected pages refused).
          // 52.19c: the page control sits above the card, because the page has to be chosen before the
          // article is counted and rendered - both calls read the same field, so choosing it here is what
          // makes the count and the file agree.
          StaggeredEntrance(
            index: 3,
            child: GlassCard(
              padding: const EdgeInsets.all(20),
              child: ReaderLayoutFields(
                layout: _articleLayout,
                lang: l10n.localeName,
                onChanged: (next) => setState(() => _articleLayout = next),
              ),
            ),
          ),
          const SizedBox(height: 24),
          StaggeredEntrance(
            index: 3,
            child: ArticlePrintCard(
              // 52.19b: both calls are told the same [_articleLayout], so the page count the card shows and
              // the page the host lays the file out on cannot come from two different layouts. Bound here
              // rather than passed as a tear-off because the layout is an argument the card does not hold.
              render: (title, paragraphs) => widget.bridge
                  .renderArticlePdf(title, paragraphs, layout: _articleLayout),
              // Row 52.20: the engine's page estimate, shown before the render.
              estimate: (text) =>
                  widget.bridge.estimateArticlePages(text: text, layout: _articleLayout),
              // 52.19c: the card re-asks for a count already on screen when this changes, so the number
              // and the file are always for the same page.
              layout: _articleLayout,
              useFile: widget.bridge.useScannedFile,
              onReady: () {
                if (mounted) widget.setSection(_previewOrSetup);
              },
            ),
          ),
          const SizedBox(height: 24),
          // Supported types note — real capability of the host core.
          StaggeredEntrance(
            index: 2,
            child: SectionCard(
              title: l10n.sourceSupportedTitle,
              child: Column(
                children: [
                  _SupportRow(icon: Icons.picture_as_pdf_rounded, text: l10n.sourceSupportedPdf),
                  const SizedBox(height: 12),
                  _SupportRow(icon: Icons.image_rounded, text: l10n.sourceSupportedImages),
                ],
              ),
            ),
          ),
          const SizedBox(height: 40),
        ],
      ),
    );
  }
}

class _MetaChip extends StatelessWidget {
  const _MetaChip({required this.icon, required this.label});

  final IconData icon;
  final String label;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: TolbaColors.primary.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(100),
      ),
      // 52.19c: the row is given at most the card's width by the Wrap above it, so a label longer than that
      // overflowed instead of fitting. The text is flexible and ellipsized now, and the full value stays on
      // the tooltip: shortening the label is what a phone needs, losing the value is not.
      child: Tooltip(
        message: label,
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 13, color: TolbaColors.primary),
            const SizedBox(width: 6),
            Flexible(
              child: Text(
                label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  fontSize: 11.5,
                  fontWeight: FontWeight.w700,
                  color: TolbaColors.accentTextOf(context),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _SupportRow extends StatelessWidget {
  const _SupportRow({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Icon(icon, size: 20, color: Theme.of(context).colorScheme.onSurfaceVariant),
        const SizedBox(width: 10),
        Expanded(
          child: Text(
            text,
            style: TextStyle(color: Theme.of(context).colorScheme.onSurfaceVariant),
          ),
        ),
      ],
    );
  }
}

/// 51.61: the quick-print door's refusal, said on the flow's first screen.
///
/// The door decides (the host asks QuickPrintDoor, which reads the tile's own answer) and this only words it, in
/// the language on screen. It is a line and not a dialog: the person arrived by pressing the widget, so the screen
/// they land on is where the answer belongs. It clears itself when a launch arrives without a refusal, so a stale
/// line cannot outlive the door that made it.
class _QuickPrintDoorLine extends StatelessWidget {
  const _QuickPrintDoorLine();

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return ValueListenableBuilder<QuickPrintDoorRefusal?>(
      valueListenable: quickPrintDoorRefusal,
      builder: (context, refusal, _) {
        final text = quickPrintDoorRefusalText(lang, refusal);
        if (text == null) return const SizedBox.shrink();
        return Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Icon(Icons.info_outline_rounded, size: 18, color: TolbaColors.warning),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  text,
                  key: const ValueKey('quick-print-door-line'),
                  style: const TextStyle(fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}

/// Phase 2e: always-visible "printing to ..." row with a one-tap change, so the
/// printer choice is explicit from the first step of the print flow.
class _TargetPrinterRow extends StatelessWidget {
  const _TargetPrinterRow({required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  Widget build(BuildContext context) {
    final ar = Localizations.localeOf(context).languageCode == 'ar';
    final printer = bridge.printerById(bridge.selectedPrinterId ?? '');
    final text = printer == null
        ? (ar ? 'لم تختر طابعة بعد' : 'No printer chosen yet')
        : (ar ? 'الطباعة على: ${printer.displayName}' : 'Printing to: ${printer.displayName}');
    // 50.26: a name two devices share cannot say which device this is, and this row is the last thing read before the
    // job goes out. When the name is shared the row adds where it is, by the card's own rule; when it is not, nothing
    // changes here.
    final whereLine = printer == null
        ? null
        : selectedPrinterWhereLine(
            Localizations.localeOf(context).languageCode, printer, bridge.printers);
    return Row(
      children: [
        Icon(
          printer == null ? Icons.print_disabled_rounded : Icons.print_rounded,
          size: 20,
          color: printer == null ? TolbaColors.warning : TolbaColors.primary,
        ),
        const SizedBox(width: 8),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                text,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(fontWeight: FontWeight.w800),
              ),
              if (whereLine != null)
                Text(
                  whereLine,
                  key: const ValueKey('source-selected-where'),
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  // Row 75: text, so it takes a text colour. The row's emphasis is the weight, not a brand hue.
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(
                        color: Theme.of(context).colorScheme.onSurfaceVariant,
                        fontWeight: FontWeight.w700,
                      ),
                ),
            ],
          ),
        ),
        TextButton(
          key: const ValueKey('source-change-printer'),
          onPressed: () => setSection(AppSection.discoveryResults),
          child: Text(printer == null ? (ar ? 'اختر' : 'Choose') : (ar ? 'تغيير' : 'Change')),
        ),
      ],
    );
  }
}
