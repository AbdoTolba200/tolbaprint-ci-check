import 'dart:async';

import 'package:flutter/material.dart';

import '../widgets/bidi_text.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/quick_print.dart';
import '../navigation/app_destinations.dart';
import '../widgets/banner.dart';
import '../widgets/printer_card.dart';
import '../widgets/printer_location_widgets.dart';
import '../widgets/share_confirm_card.dart';
import 'print_confirm_screen.dart';

/// 50.3: the one confirm card for a file that arrived from the share sheet.
/// Every part is read from the host, nothing is made up: the file comes from
/// `takePendingSharedFile` (and, once opened, the loaded source), the printer is
/// the one the host marks default (never the first in the list), and the
/// summary is the draft the user already has.
///
/// Print on the card is one step for the user and no check is removed: it opens
/// the first shared file (`confirmSharedFile`) and then runs the confirm
/// screen's own submit, which sits below the card with its checks, its hold
/// window and its undo card. If the printer cannot do the job, nothing is sent
/// and the reason shows on the card. A failed send shows its reason on the
/// card, and the screen does not navigate away.
class ShareConfirmScreen extends StatefulWidget {
  const ShareConfirmScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<ShareConfirmScreen> createState() => _ShareConfirmScreenState();
}

class _ShareConfirmScreenState extends State<ShareConfirmScreen> {
  final PrintConfirmController _controller = PrintConfirmController();
  SharedFileVm? _pending;
  bool _opened = false;
  bool _working = false;
  String? _localError;

  TolbaBridge get _bridge => widget.bridge;

  PrinterSummaryVm? get _defaultPrinter {
    final defaults = _bridge.printers.where((p) => p.isDefault);
    return defaults.isEmpty ? null : defaults.first;
  }

  /// The file is in the print flow: either opened here or already loaded.
  bool get _fileLoaded => _opened || (_pending == null && _bridge.preview.hasSource);

  @override
  void initState() {
    super.initState();
    _pending = pendingSharedFile.value;
    _selectDefault();
  }

  void _selectDefault() {
    final p = _defaultPrinter;
    if (p != null && _bridge.selectedPrinterId != p.id) {
      WidgetsBinding.instance.addPostFrameCallback((_) => _bridge.selectPrinter(p.id));
    }
  }

  /// 19.12: the card says "pick one first", so the picker opens from the card.
  /// It lists the app's real saved printers and sets the chosen one as the
  /// default through the same bridge call the printer card's menu uses. No
  /// printer is auto-assigned: a silent default would be a surprise the spec
  /// never asked for.
  Future<void> _pickPrinter() async {
    if (_working) return;
    final printers = _bridge.printers;
    if (printers.isEmpty) return;
    // 50.29: the row carries the same photo and note as the printer card, so
    // the choice is made on what tells two printers apart, not on the IP.
    final locale = Localizations.localeOf(context).languageCode;
    final chosen = await showModalBottomSheet<PrinterSummaryVm>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 4, 20, 12),
              child: Text(
                _t('pickPrinterTitle'),
                style: Theme.of(sheetContext).textTheme.titleMedium,
              ),
            ),
            Flexible(
              child: ListView(
                shrinkWrap: true,
                children: [
                  for (final p in printers)
                    PrinterPickTile(
                      key: Key('share-pick-${p.id}'),
                      printer: p,
                      localeName: locale,
                      onTap: () => Navigator.of(sheetContext).pop(p),
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
    if (chosen == null || !mounted) return;
    final result = await _bridge.setDefaultPrinter(chosen.id);
    if (!mounted) return;
    if (!result.ok) {
      // The host's own reason, or the app's own words when it sent none.
      final detail = result.message.trim().isNotEmpty ? result.message.trim() : _t('setDefaultFailed');
      setState(() => _localError = detail);
      return;
    }
    _bridge.selectPrinter(chosen.id);
    setState(() => _localError = null);
  }

  String _t(String key, [Map<String, String> args = const {}]) =>
      quickPrintText(Localizations.localeOf(context).languageCode, key, args);

  ShareConfirm _data() {
    final preview = _bridge.preview;
    final draft = _bridge.printDraft;
    final summary = <String>[
      for (final k in const ['paperSize', 'colorMode', 'duplexMode'])
        if ((draft[k]?.toString() ?? '').isNotEmpty) draft[k].toString(),
    ].join(' • ');
    final loaded = _fileLoaded && preview.hasSource;
    // 50.34: before the file is opened the card still answers the page question, from the count
    // the host read when the share landed. Run 42 measured the old answer: "Page count not known
    // yet" for a PDF the app had just been handed.
    final pendingPages = _pending?.pageCount ?? 0;
    final pendingState = _pending?.pageCountStatus ?? '';
    return ShareConfirm(
      fileName: loaded ? preview.fileName : (_pending?.fileName ?? ''),
      pages: loaded
          ? (preview.totalPages > 0 ? preview.totalPages : null)
          : (pendingPages > 0 ? pendingPages : null),
      pagesState: loaded ? '' : pendingState,
      previewSeen: loaded,
      printerName: _defaultPrinter?.displayName ?? '',
      printer: _defaultPrinter,
      settingsSummary: summary,
    );
  }

  /// Opens the first shared file as the print source. False when it fails.
  Future<bool> _open() async {
    if (_fileLoaded) return true;
    final result = await _bridge.confirmSharedFile();
    if (!mounted) return false;
    if (!result.ok) {
      // The pending file stays, so Print can be pressed again.
      setState(() => _localError = result.message.isNotEmpty ? result.message : _t('openFailed'));
      return false;
    }
    pendingSharedFile.value = null;
    _selectDefault();
    setState(() {
      _opened = true;
      _localError = null;
    });
    return true;
  }

  /// Waits until the confirm screen below says whether the printer can take it.
  Future<bool> _printerReady() async {
    if (_controller.canSubmit.value) return true;
    final done = Completer<bool>();
    void listener() {
      if (_controller.canSubmit.value && !done.isCompleted) done.complete(true);
    }

    _controller.canSubmit.addListener(listener);
    final result = await done.future.timeout(const Duration(seconds: 4), onTimeout: () => false);
    _controller.canSubmit.removeListener(listener);
    return result;
  }

  Future<void> _print() async {
    if (_working) return;
    setState(() {
      _working = true;
      _localError = null;
    });
    try {
      if (!await _open()) return;
      if (!await _printerReady()) {
        if (mounted) setState(() => _localError = _t('cannotNow'));
        return;
      }
      await _controller.submit();
    } finally {
      if (mounted) setState(() => _working = false);
    }
  }

  Future<void> _edit() async {
    if (_working) return;
    if (!await _open()) return;
    widget.setSection(AppSection.preview);
  }

  Future<void> _dismiss() async {
    if (_pending != null && !_fileLoaded) await _bridge.dismissSharedFile();
    pendingSharedFile.value = null;
    widget.setSection(AppSection.dashboard);
  }

  @override
  Widget build(BuildContext context) {
    final locale = Localizations.localeOf(context).languageCode;
    return AnimatedBuilder(
      animation: Listenable.merge([_bridge, _controller.canSubmit, _controller.error, _controller.busy]),
      builder: (context, _) {
        final data = _data();
        final error = _localError ?? _controller.error.value;
        final loaded = _fileLoaded;
        // Before the file is opened the page count is unknown: Print needs the
        // file and a default printer. After it, the confirm screen below must
        // also say the printer can take the job.
        final bool printOn = loaded
            ? data.canPrint && _controller.canSubmit.value && !_controller.busy.value
            : data.fileName.isNotEmpty && data.printerName.isNotEmpty;
        final pending = _pending;
        return Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 16, 16, 0),
              child: Column(
                children: [
                  ShareConfirmCard(
                    data: data,
                    localeName: locale,
                    printOverride: printOn && !_working,
                    onPrint: _print,
                    onEdit: _edit,
                    // With a default printer the card shows it and needs no
                    // action. Without one, the action that fixes it is here:
                    // pick from the saved printers, or add one when none exist.
                    printerAction: _defaultPrinter != null
                        ? null
                        : (_bridge.printers.isEmpty
                            ? OutlinedButton.icon(
                                key: const Key('share-add-printer'),
                                onPressed: _working
                                    ? null
                                    : () => widget.setSection(AppSection.manualAdd),
                                icon: const Icon(Icons.add_rounded, size: 18),
                                label: Text(_t('addPrinter')),
                              )
                            : FilledButton.icon(
                                key: const Key('share-pick-printer'),
                                onPressed: _working ? null : _pickPrinter,
                                icon: const Icon(Icons.print_outlined, size: 18),
                                label: Text(_t('choosePrinter')),
                              )),
                  ),
                  if (pending != null && !loaded && pending.opensFirstOnly && pending.count > 1) ...[
                    const SizedBox(height: 8),
                    Text(_t('firstOnly', {'n': '${pending.count}'}), key: const Key('share-first-only')),
                  ],
                  if (pending != null && !loaded && pending.note.isNotEmpty) ...[
                    const SizedBox(height: 8),
                    Text(pending.note, key: const Key('share-note')),
                  ],
                  if ((error ?? '').isNotEmpty) ...[
                    const SizedBox(height: 8),
                    // Left alone on purpose: error is the host's own words, and the banner isolates its
                    // message now (banner.dart). Wrapping it here as well would nest two isolates around the
                    // same string, which does not add order and makes the marks harder to reason about.
                    InlineBanner(
                      key: const Key('share-error'),
                      variant: InlineBannerVariant.critical,
                      message: error!,
                    ),
                  ],
                  Align(
                    alignment: AlignmentDirectional.centerStart,
                    child: TextButton(
                      key: const Key('share-dismiss'),
                      onPressed: _working ? null : _dismiss,
                      child: Text(_t('dismiss')),
                    ),
                  ),
                ],
              ),
            ),
            Expanded(
              child: loaded
                  ? PrintConfirmScreen(
                      bridge: _bridge,
                      setSection: widget.setSection,
                      controller: _controller,
                      embedded: true,
                    )
                  : const SizedBox.shrink(),
            ),
          ],
        );
      },
    );
  }
}


/// 50.29: one row of the printer picker. Two printers of the same vendor and
/// model share a name, so the row shows the photo and the note the printer card
/// shows; name and IP alone leave the user guessing at the exact moment the
/// choice is made. The pin still marks the app's default, and the whole row is
/// the tap target.
class PrinterPickTile extends StatelessWidget {
  const PrinterPickTile({
    super.key,
    required this.printer,
    required this.localeName,
    required this.onTap,
  });

  final PrinterSummaryVm printer;
  final String localeName;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return ListTile(
      onTap: onTap,
      leading: PrinterVisual(printer: printer, size: 40),
      title: BidiText(printer.displayName),
      subtitle: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (printer.ipAddress.isNotEmpty) BidiText(printer.ipAddress),
          PrinterNoteLine(note: printer.notes, localeName: localeName),
        ],
      ),
      trailing: printer.isDefault ? const Icon(Icons.push_pin_rounded) : null,
    );
  }
}
