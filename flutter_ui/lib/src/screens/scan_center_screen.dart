import 'dart:async';

import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../models/scan_adjustment.dart';
import '../widgets/scan_options.dart';
import 'brain_strings.dart';
import 'camera_copy_screen.dart';
import 'camera_scan_review_screen.dart';
import 'camera_strings.dart';
import 'scan_strings.dart';

/// Spec 16.3: a scanner is listed only when it was really discovered, and the camera is an
/// alternative, never a stand-in for a scanner that did not answer.
///
/// This rule used to live in `camera/ScanSources.kt`, a Kotlin object with no caller: a listing rule
/// parked in the layer the project keeps for the network bridge, with a green test on the dead side.
/// It lives here because this is the file that enforces it, and the Kotlin object and its test were
/// retired with this change instead of left to drift into a second answer.
class ScanSourceEntry {
  const ScanSourceEntry.network({required this.printerId, required this.name, required this.protocol})
      : isCamera = false;

  const ScanSourceEntry.camera()
      : isCamera = true,
        printerId = '',
        name = '',
        protocol = '';

  final bool isCamera;
  final String printerId;
  final String name;
  final String protocol;
}

/// The list a screen may show: the scanners that proved themselves, in the order they are saved, then
/// the camera. Empty with no camera is a screen with nothing to offer, which is an answer and not an
/// error.
List<ScanSourceEntry> scanSources({
  required List<ScanSourceEntry> discovered,
  required bool cameraAvailable,
}) =>
    <ScanSourceEntry>[
      ...discovered.where((source) => !source.isCamera),
      if (cameraAvailable) const ScanSourceEntry.camera(),
    ];

/// How long one printer gets to prove it can scan before the screen stops waiting for it.
const Duration scanSourceProbeDeadline = Duration(seconds: 4);

/// One printer's answer. [answered] is false when it missed the deadline, and an unanswered printer is
/// never cached: it may answer next time, and recording "cannot scan" would be a claim nobody made.
class ScanProbeAnswer {
  const ScanProbeAnswer({required this.answered, this.source});

  final bool answered;
  final ScanSourceEntry? source;
}

/// Probes the saved printers for a scanner, all at once, and remembers the answers for the session.
///
/// Three rules, and they are the row:
///  - the screen never waits on the whole set: [probeAll] emits each answer the moment it lands;
///  - one slow printer cannot delay the others, because every probe carries its own deadline;
///  - an answer is kept for the session, so coming back to this screen does not ask the network again.
///    A printer that timed out is not kept, because it did not answer.
class ScanSourceProbe {
  ScanSourceProbe({required this.probe, this.deadline = scanSourceProbeDeadline});

  final Future<Map<String, dynamic>?> Function(String printerId) probe;
  final Duration deadline;

  /// printerId -> the source it proved, or null when it answered and cannot scan. Session-wide on
  /// purpose: the cache is what keeps a second visit from re-probing every device.
  static final Map<String, ScanSourceEntry?> _sessionAnswers = {};

  /// Clears what this session knows. For tests only: the cache is the point of the class.
  static void forgetSession() => _sessionAnswers.clear();

  /// What this session already knows, without touching the network. Unanswered printers are absent.
  List<ScanSourceEntry> known(Iterable<String> printerIds) => <ScanSourceEntry>[
        for (final id in printerIds)
          if (_sessionAnswers[id] != null) _sessionAnswers[id]!,
      ];

  /// Emits each printer's source as it answers, and closes when every probe has settled.
  Stream<ScanSourceEntry> probeAll(List<({String printerId, String name})> printers) {
    final controller = StreamController<ScanSourceEntry>();
    var pending = 0;
    for (final printer in printers) {
      if (_sessionAnswers.containsKey(printer.printerId)) {
        final known = _sessionAnswers[printer.printerId];
        if (known != null) controller.add(known);
        continue;
      }
      pending++;
      _ask(printer).then((answer) {
        if (answer.answered) _sessionAnswers[printer.printerId] = answer.source;
        final source = answer.source;
        if (source != null && !controller.isClosed) controller.add(source);
      }).whenComplete(() {
        pending--;
        if (pending == 0 && !controller.isClosed) controller.close();
      });
    }
    if (pending == 0) controller.close();
    return controller.stream;
  }

  Future<ScanProbeAnswer> _ask(({String printerId, String name}) printer) async {
    try {
      final caps = await probe(printer.printerId).timeout(deadline);
      if (caps == null || caps['available'] != true) {
        return const ScanProbeAnswer(answered: true);
      }
      return ScanProbeAnswer(
        answered: true,
        source: ScanSourceEntry.network(
          printerId: printer.printerId,
          name: printer.name,
          protocol: (caps['protocol'] ?? '').toString(),
        ),
      );
    } on TimeoutException {
      return const ScanProbeAnswer(answered: false);
    } catch (_) {
      // A failed probe is not an answer: it is not cached, and the printer is simply not listed yet.
      return const ScanProbeAnswer(answered: false);
    }
  }
}

/// Truthful scanner surface. It exposes only capabilities returned by the
/// native eSCL/AirScan probe. Single-page acquisition, ADF selection, camera
/// capture, and hand-off to the print-source flow are exposed only when the
/// corresponding real capability/intent succeeds.
class ScanCenterScreen extends StatefulWidget {
  const ScanCenterScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<ScanCenterScreen> createState() => _ScanCenterScreenState();
}

class _ScanCenterScreenState extends State<ScanCenterScreen> {
  String? _printerId;
  Map<String, dynamic>? _capabilities;
  bool _loading = false;
  bool _scanning = false;
  // A partial scan or a timeout stays on screen until dismissed.
  String? _notice;
  bool _cameraBusy = false;
  // Why the last camera attempt did not produce a photo, as a string key so a
  // language change never leaves a stale-language explanation on screen.
  String? _cameraNoticeKey;
  // Multi-page document scanner (host: ML Kit). null = not asked yet; the entry shows only on true.
  bool? _docScannerAvailable;
  bool _docScanBusy = false;
  String? _docScanNoticeKey;
  // A finished multi-page scan waits here until the person says print it as it is or remove a page. Null =
  // nothing waiting. One page never waits: there is nothing to remove.
  List<CameraScannedPage>? _scannedPages;
  // Error is stored as a key (+ optional detail) and localized in build(), so a
  // language change never leaves a stale-language message on screen.
  String? _errorKey;
  String? _errorDetail;
  ScanChoices _choices = const ScanChoices();
  ScanSelection _sel = const ScanSelection(useAdf: false);

  // Spec 16.3: the scanners that proved themselves, filled as answers land. The camera is not in
  // here on purpose - it is an alternative and it is drawn whether or not a scanner exists.
  List<ScanSourceEntry> _provenScanners = const [];
  late final ScanSourceProbe _sourceProbe =
      ScanSourceProbe(probe: widget.bridge.getScannerCapabilities);
  StreamSubscription<ScanSourceEntry>? _sourceSub;

  String _t(String key) =>
      scanText(Localizations.localeOf(context).languageCode, key);

  @override
  void initState() {
    super.initState();
    _printerId = widget.bridge.selectedPrinterId ??
        (widget.bridge.printers.isNotEmpty ? widget.bridge.printers.first.id : null);
    _load();
    _probeDocScanner();
    _startSourceProbes();
  }

  Future<void> _probeDocScanner() async {
    final ok = await widget.bridge.isDocumentScannerAvailable();
    if (!mounted) return;
    setState(() => _docScannerAvailable = ok);
  }

  /// Fills the source list as answers arrive. Nothing here holds the screen: the list starts from what
  /// this session already knows and grows by one row each time a printer answers.
  void _startSourceProbes() {
    final targets = <({String printerId, String name})>[
      for (final printer in widget.bridge.printers)
        (printerId: printer.id, name: printer.displayName),
    ];
    final known = _sourceProbe.known(targets.map((target) => target.printerId));
    if (known.isNotEmpty) setState(() => _provenScanners = known);
    _sourceSub?.cancel();
    _sourceSub = _sourceProbe.probeAll(targets).listen((source) {
      if (!mounted) return;
      setState(() => _provenScanners = [..._provenScanners, source]);
    });
  }

  /// Picking a source is picking the printer this screen scans from. The options below already read
  /// whichever printer [_printerId] names, so nothing else has to change.
  void _selectSource(ScanSourceEntry source) {
    if (source.isCamera || source.printerId == _printerId) return;
    setState(() => _printerId = source.printerId);
    _load();
  }

  String _tc(String key) => cameraText(Localizations.localeOf(context).languageCode, key);

  /// One PDF comes back and is already the print source, so it goes to the
  /// ordinary print flow: same confirm screen, same copies stepper, same send.
  /// Two pages or more stop on a card first, because that is the only place a
  /// page can be removed; a single page has nothing to remove and does not pay
  /// the extra tap.
  Future<void> _scanPages() async {
    if (_docScanBusy) return;
    // A second scan replaces the first card, so the first card's page files go
    // with it instead of waiting for the cache to be evicted.
    _discardPendingPageFiles();
    setState(() {
      _docScanBusy = true;
      _docScanNoticeKey = null;
      _scannedPages = null;
    });
    final result = await widget.bridge.scanDocumentWithCamera();
    if (!mounted) return;
    setState(() => _docScanBusy = false);
    if (result['ok'] == true && result['fileName'] != null) {
      final pages = scannedPagesFromHost(result['pages']);
      if (pages.length >= 2) {
        setState(() => _scannedPages = pages);
        return;
      }
      _finishScan();
      return;
    }
    switch (result['reason']) {
      case 'SCAN_CANCELLED':
        return; // The user closed the scanner: nothing broke.
      case 'SCAN_IN_PROGRESS':
        setState(() => _docScanNoticeKey = 'scanPagesInProgress');
      case 'SCANNER_UNAVAILABLE':
        setState(() => _docScanNoticeKey = 'scanPagesUnavailable');
      default:
        setState(() => _docScanNoticeKey = 'scanPagesFailed');
    }
  }

  /// Hands the print source the host already prepared to the ordinary flow. Used
  /// for the scanned PDF when nothing was removed, and for the rebuilt file when
  /// something was, so both end in the same confirm screen.
  void _finishScan() {
    // Past this point the page files have no use: the print source is a PDF. The
    // host deletes them on its own after a rebuild; this covers the case where
    // nothing was removed, and a repeated delete is harmless.
    _discardPendingPageFiles();
    setState(() => _scannedPages = null);
    widget.setSection(AppSection.printSource);
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(_tc('scanPagesAdded'))));
  }

  /// Tells the host to drop the page files of a card that is going away. Silent by
  /// design: these are cache files, and a delete that fails is not the person's
  /// problem to solve. The names are sent, never a directory, so the host cannot
  /// be asked to remove anything it did not write.
  void _discardPendingPageFiles() {
    final pages = _scannedPages;
    if (pages == null) return;
    widget.bridge.discardScanPageFiles(pages.map((p) => p.fileName).toList(growable: false));
  }

  @override
  void dispose() {
    // Walking away with the card still up is the same as continuing: the page
    // files were only ever there for a removal that will now never happen.
    _discardPendingPageFiles();
    _sourceSub?.cancel();
    super.dispose();
  }

  /// Opens the delete-only review, and rebuilds only when a page was actually
  /// removed. Nothing removed means the scanned PDF is still the print source,
  /// so an untouched scan is never re-encoded.
  Future<void> _reviewScannedPages() async {
    final pages = _scannedPages;
    if (pages == null || _docScanBusy) return;
    final kept = await Navigator.of(context).push<List<String>>(
      MaterialPageRoute<List<String>>(
        builder: (_) => CameraScanReviewScreen(
          pages: pages,
          lang: Localizations.localeOf(context).languageCode,
        ),
      ),
    );
    if (!mounted || kept == null) return;
    if (kept.length == pages.length) {
      _finishScan();
      return;
    }
    setState(() => _docScanBusy = true);
    final result = await widget.bridge.rebuildScanPdfFromPages(kept);
    if (!mounted) return;
    setState(() => _docScanBusy = false);
    if (result['ok'] == true && result['fileName'] != null) {
      _finishScan();
      return;
    }
    // The original scan is untouched by a failed rebuild, so the notice says
    // that instead of leaving a person to wonder which file would print.
    setState(() => _docScanNoticeKey = result['reason'] == 'REBUILD_UNAVAILABLE'
        ? 'scanPagesRebuildUnavailable'
        : 'scanPagesRebuildFailed');
  }

  Future<void> _load() async {
    final id = _printerId;
    if (id == null || id.isEmpty) {
      setState(() {
        _errorKey = 'noPrinter';
        _errorDetail = null;
      });
      return;
    }
    setState(() {
      _loading = true;
      _errorKey = null;
      _errorDetail = null;
    });
    try {
      final result = await widget.bridge.getScannerCapabilities(id)
          .timeout(const Duration(seconds: 20));
      if (!mounted) return;
      setState(() {
        _capabilities = result;
        _choices = ScanChoices.fromCapabilities(result);
        _sel = ScanSelection.defaults(_choices);
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _errorKey = 'queryFailed';
        _errorDetail = '$e';
      });
    }
  }

  List<String> _strings(String key) {
    final value = _capabilities?[key];
    if (value is List) return value.map((item) => item.toString()).where((s) => s.isNotEmpty).toList();
    return const [];
  }

  Future<void> _scanOnePage() async {
    final id = _printerId;
    if (id == null || id.isEmpty || _scanning) return;
    setState(() {
      _scanning = true;
      // A warning about the previous scan must not outlive it.
      _notice = null;
    });
    // The resolution the user is asking for, kept so the engine's answer can be
    // compared with it instead of assumed.
    final requestedDpi = _sel.dpi ?? 300;
    final result = await widget.bridge.scanOnePage(
      id,
      useAdf: _sel.useAdf,
      duplex: _sel.effectiveDuplex(_choices),
      // Only values the scanner advertised are sent; null keeps the engine default.
      resolutionDpi: requestedDpi,
      colorMode: _sel.colorMode,
      paperSize: _sel.paperSize,
    ).timeout(
      const Duration(seconds: 45),
      onTimeout: () => const {'available': true, 'ok': false, 'reason': 'TIMEOUT'},
    );
    if (!mounted) return;
    setState(() => _scanning = false);
    final code = '${result['reason'] ?? ''}';
    // The host decides the real resolution; it reports the difference in the
    // same map, and nothing here is shown unless it did.
    final adjustment = ScanAdjustment.fromMap(result, requestedDpi: requestedDpi);
    final dpiChanged = adjustment != null && adjustment.usedDifferentDpi(requestedDpi);
    final lang = Localizations.localeOf(context).languageCode;
    // A notice left on this screen is not read if the app has already moved on.
    var navigatedAway = false;
    String message;
    if (result['ok'] == true) {
      final path = result['outputPath']?.toString() ?? '';
      final preview = await widget.bridge.useScannedFile(path);
      if (!mounted) return;
      final pages = result['pages'];
      final count = pages is num ? pages.toInt() : 0;
      // The name the file was saved under: the host's own name when it sends
      // one, otherwise the last part of the output path. Never a full path.
      final savedName = scanSavedName(result['fileName'], path);
      final extra = [
        if (savedName.isNotEmpty) '${bs(lang, 'scan.savedAs')}: $savedName',
        // Feeder scans are merged into one PDF; say how many pages it holds.
        if (count > 1) '${_t('pagesScanned')}: $count',
        if (scanHitPageLimit('${result['reason']}')) _t('pageLimit'),
        // The engine can scan at a resolution other than the one asked for.
        // Saying so is the difference between a surprise and a known trade-off.
        if (dpiChanged)
          scanDpiAdjustedText(lang, adjustment.dpiUsed!, adjustment.adjustedFrom ?? requestedDpi),
      ].join(' ');
      if (preview != null) {
        message = extra.isEmpty ? _t('scanDoneAdded') : '${_t('scanDoneAdded')} $extra';
        navigatedAway = true;
        widget.setSection(AppSection.printSource);
      } else {
        // savedName is already in extra; never repeat it, and never show a full
        // path in a snackbar (the comment above this block says so).
        final base = savedName.isEmpty && path.isNotEmpty
            ? '${_t('scanDone')}: $path'
            : _t('scanDone');
        message = extra.isEmpty ? base : '$base $extra';
      }
    } else {
      // The code is only ever in 'reason'. Unknown codes get a generic localized message.
      final key = scanReasonKey(code) ?? 'refGeneric';
      final http = scanHttpStatus(code);
      final suggested = adjustment?.suggestedDpi;
      if (suggested != null) {
        // The engine named a resolution it does support: the refusal says so
        // instead of leaving the user to guess, and nothing is started.
        message = key == 'refDpi'
            ? scanDpiRefusalSuggested(lang, suggested)
            : '${_t(key)} ${scanDpiSuggestedText(lang, suggested)}';
      } else {
        message = _t(key);
      }
      if (http != null) message = '$message ($http)';
    }
    // A partial scan or a timeout is exactly what must not be missed, so it stays
    // on screen until dismissed instead of riding a four second snackbar.
    final persistent = !navigatedAway &&
        (code == 'TIMEOUT' ||
            scanHitPageLimit(code) ||
            scanReasonKey(code) == 'refPartial' ||
            // A scan that came out at a different resolution than the one asked
            // for is not an error, but it is exactly the kind of thing a
            // snackbar hides. When the app moves on it rides the snackbar
            // instead, because a notice on a screen the user left is not read.
            dpiChanged);
    if (persistent) {
      setState(() => _notice = message);
    } else {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
    }
  }

  Future<void> _captureCamera() async {
    if (_cameraBusy) return;
    setState(() {
      _cameraBusy = true;
      // A new attempt replaces whatever the last one explained.
      _cameraNoticeKey = null;
    });
    final result = await widget.bridge.captureCameraScan();
    if (!mounted) return;
    setState(() => _cameraBusy = false);
    if (result != null && result['fileName'] != null) {
      widget.setSection(AppSection.printSource);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(_t('cameraAdded'))),
      );
      return;
    }
    // The host answers with one code per cause, so a denied permission is not
    // shown as a broken camera. A denial keeps the file picker on screen as a
    // real way forward instead of a dead end.
    final code = result?['errorCode'] as String?;
    switch (code) {
      case 'camera_cancelled':
      case 'camera_in_progress':
        // The user backed out, or a capture was already running: nothing broke.
        return;
      case 'camera_permission_denied':
        setState(() => _cameraNoticeKey = 'cameraPermissionDenied');
        return;
      case 'camera_permission_denied_permanently':
        // The host already opened the app's permission page; the notice stays
        // until the next attempt so the picker route is still visible.
        setState(() => _cameraNoticeKey = 'cameraPermissionOff');
        return;
      case 'camera_unavailable':
        setState(() => _cameraNoticeKey = 'cameraUnavailable');
        return;
      default:
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(_t('cameraFailed'))),
        );
    }
  }

  /// Opens the copy flow for the printer the user is working with. With no printer chosen there is
  /// nothing to send to, so the button is inert rather than opening a screen that cannot print.
  void _openCopy() {
    final printerId = _printerId;
    if (printerId == null) return;
    final name = widget.bridge.printerById(printerId)?.displayName ?? '';
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => CameraCopyScreen(
          bridge: widget.bridge,
          printerId: printerId,
          printerName: name,
          lang: Localizations.localeOf(context).languageCode,
        ),
      ),
    );
  }

  Future<void> _pickFileInsteadOfCamera() async {
    final picked = await widget.bridge.pickPrintSource();
    if (!mounted) return;
    if (picked) {
      setState(() => _cameraNoticeKey = null);
      widget.setSection(AppSection.printSource);
    }
  }

  @override
  Widget build(BuildContext context) {
    final available = _capabilities?['available'] == true;
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(
        title: Text(_t('title')),
        actions: [
          // Row 52.26: several camera pages, arranged and sent as one job. The screen owns the page list
          // and the print call; this is only the door to it, with the printer the user already chose.
          IconButton(
            key: const ValueKey('scan-copy-button'),
            tooltip: _t('copyFromCamera'),
            icon: const Icon(Icons.copy_all_outlined),
            onPressed: _openCopy,
          ),
        ],
      ),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(TolbaSpacing.xl),
          children: [
            Semantics(
              header: true,
              child: Text(_t('heading'), style: theme.textTheme.headlineSmall),
            ),
            const SizedBox(height: TolbaSpacing.sm),
            Text(_t('intro')),
            if (_notice != null) ...[
              const SizedBox(height: TolbaSpacing.lg),
              InlineBanner(
                key: const ValueKey('scan-notice'),
                variant: InlineBannerVariant.warning,
                message: _notice!,
                actionLabel: Localizations.localeOf(context).languageCode == 'ar' ? 'إخفاء' : 'Dismiss',
                onAction: () => setState(() => _notice = null),
              ),
            ],
            if (_cameraNoticeKey != null) ...[
              const SizedBox(height: TolbaSpacing.lg),
              InlineBanner(
                key: const ValueKey('scan-camera-notice'),
                variant: InlineBannerVariant.warning,
                message: _t(_cameraNoticeKey!),
                actionLabel: _t('chooseFileInstead'),
                onAction: _pickFileInsteadOfCamera,
              ),
            ],
            if (_docScanNoticeKey != null) ...[
              const SizedBox(height: TolbaSpacing.lg),
              InlineBanner(
                key: const ValueKey('scan-pages-notice'),
                variant: InlineBannerVariant.warning,
                message: _tc(_docScanNoticeKey!),
                actionLabel: _t('chooseFileInstead'),
                onAction: _pickFileInsteadOfCamera,
              ),
            ],
            const SizedBox(height: TolbaSpacing.xl),
            if (_loading)
              Center(
                child: Padding(
                  padding: const EdgeInsets.all(TolbaSpacing.xxxl),
                  child: CircularProgressIndicator(semanticsLabel: _t('loading')),
                ),
              ),
            if (!_loading && _errorKey != null)
              _StatusCard(
                icon: Icons.error_outline,
                text: _errorDetail == null
                    ? _t(_errorKey!)
                    : '${_t(_errorKey!)}: $_errorDetail',
                color: theme.colorScheme.error,
                live: true,
              ),
            if (!_loading && _errorKey == null && !available)
              _StatusCard(
                icon: Icons.document_scanner_outlined,
                text: (_capabilities?['reason']?.toString().isNotEmpty == true)
                    ? _capabilities!['reason'].toString()
                    : _t('notProven'),
              ),
            // A failed refresh must not leave the previous "scanner found" state
            // under the error card: that reads as two contradictory answers.
            if (!_loading && _errorKey == null && available) ...[
              _StatusCard(icon: Icons.check_circle_outline, text: '${_t('found')} ${_capabilities?['protocol'] ?? 'eSCL'}.'),
              const SizedBox(height: 12),
              _CapabilitySection(title: _t('dpi'), values: _strings('resolutionsDpi')),
              _CapabilitySection(title: _t('colorModes'), values: _strings('colorModes')),
              _CapabilitySection(title: _t('pageSizes'), values: _strings('pageSizes')),
              _CapabilitySection(title: _t('sources'), values: [
                if (_capabilities?['flatbed'] == true) 'Flatbed',
                if (_capabilities?['adf'] == true) 'ADF',
                if (_capabilities?['duplex'] == true) 'Duplex',
              ]),
              _OptionsCard(
                choices: _choices,
                selection: _sel,
                t: _t,
                onChanged: (s) => setState(() => _sel = s),
              ),
              if (_choices.formats.isNotEmpty)
                _CapabilitySection(title: _t('formats'), values: _choices.formats),
              if (_choices.feederCapacity != null)
                _StatusCard(
                  icon: Icons.layers_outlined,
                  text: '${_t('feeder')}: ${_choices.feederCapacity} ${_t('sheets')}',
                ),
              const SizedBox(height: 12),
              FilledButton.icon(
                onPressed: _scanning ? null : _scanOnePage,
                icon: _scanning
                    ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.document_scanner_outlined),
                label: Text(_scanning ? _t('scanning') : _t('scanOne')),
              ),
              const SizedBox(height: 12),
              _StatusCard(icon: Icons.info_outline, text: _t('storageNote')),
            ],
            const SizedBox(height: TolbaSpacing.xl),
            // The list of scanners sits under the action, not over it. The action is what the screen
            // is for, and a section above it pushes it off a normal phone: a fold test at 390x844
            // went red the first time this list was placed above the button.
            _ScanSourcesSection(
              // The camera member of the rule is what the camera entries below are gated on; they
              // are unconditional on this screen today, so it is always true here.
              scanners: scanSources(discovered: _provenScanners, cameraAvailable: true)
                  .where((source) => !source.isCamera)
                  .toList(growable: false),
              selectedPrinterId: _printerId,
              t: _t,
              onPick: _selectSource,
            ),
            const SizedBox(height: 10),
            // The phone's camera entries do not need a network scanner, so they sit outside the
            // "scanner found" block above. Inside it they were unreachable for anyone without one.
            if (_docScannerAvailable == true) ...[
              FilledButton.icon(
                key: const ValueKey('scan-pages-camera'),
                onPressed: _docScanBusy ? null : _scanPages,
                icon: _docScanBusy
                    ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.document_scanner_outlined),
                label: Text(_docScanBusy ? _tc('scanPagesBusy') : _tc('scanPages')),
              ),
              if (_scannedPages != null) ...[
                const SizedBox(height: 10),
                Card(
                  key: const ValueKey('scan-pages-card'),
                  child: Padding(
                    padding: const EdgeInsets.all(12),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Text(
                          '${_tc('scannedPages')}: ${_scannedPages!.length}',
                          key: const ValueKey('scan-pages-count'),
                        ),
                        const SizedBox(height: 8),
                        // Print as it is stays first and is the default: most
                        // scans need no edit at all.
                        FilledButton(
                          key: const ValueKey('scan-pages-continue'),
                          onPressed: _docScanBusy ? null : _finishScan,
                          child: Text(_tc('continueToPrint')),
                        ),
                        const SizedBox(height: 8),
                        OutlinedButton(
                          key: const ValueKey('scan-pages-remove'),
                          onPressed: _docScanBusy ? null : _reviewScannedPages,
                          child: Text(_tc('removePage')),
                        ),
                      ],
                    ),
                  ),
                ),
              ],
              const SizedBox(height: 10),
            ],
            OutlinedButton.icon(
              key: const ValueKey('scan-camera-button'),
              onPressed: _cameraBusy ? null : _captureCamera,
              icon: _cameraBusy
                  ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.camera_alt_outlined),
              label: Text(_cameraBusy ? _t('cameraBusy') : _t('camera')),
            ),
          ],
        ),
      ),
    );
  }
}

/// Scan options built only from advertised capabilities. A group with fewer
/// than two real choices is hidden (nothing to choose).
class _OptionsCard extends StatelessWidget {
  const _OptionsCard({required this.choices, required this.selection, required this.t, required this.onChanged});
  final ScanChoices choices;
  final ScanSelection selection;
  final String Function(String) t;
  final ValueChanged<ScanSelection> onChanged;

  @override
  Widget build(BuildContext context) {
    final c = choices;
    final s = selection;
    final groups = <Widget>[
      if (c.canChooseSource)
        _group(context, t('optSource'), [
          _chip(t('srcGlass'), !s.useAdf, () => onChanged(s.copyWith(useAdf: false, duplex: false)), 'opt-glass'),
          _chip(t('srcAdf'), s.useAdf, () => onChanged(s.copyWith(useAdf: true)), 'opt-adf'),
        ]),
      if (s.useAdf && c.adfDuplex)
        _group(context, t('optDuplex'), [
          _chip(t('optDuplex'), s.duplex, () => onChanged(s.copyWith(duplex: !s.duplex)), 'opt-duplex'),
        ]),
      if (c.colorTokens.length > 1)
        _group(context, t('optColor'), [
          for (final tok in c.colorTokens)
            _chip(scanColorKey(tok) == null ? tok : t(scanColorKey(tok)!), s.colorMode == tok,
                () => onChanged(s.copyWith(colorMode: tok)), 'opt-color-$tok'),
        ]),
      // Shown even when the scanner reported no size: the request uses A4 either way, so
      // the choice has to be visible instead of leaving the screen without a control.
      // One line, not a title plus chips: the paper row sits under four other groups and the
      // primary action has to stay on the first screen at phone height.
      if (c.paperSizeOptions.isNotEmpty)
        _dropdownGroup(
          context,
          t('optPaper'),
          c.paperSizeOptions,
          s.paperSize ?? c.paperSizeOptions.first,
          (p) => onChanged(s.copyWith(paperSize: p)),
          note: c.paperSizes.isEmpty ? t('paperNotReported') : null,
        ),
      if (c.dpis.length > 1)
        _group(context, t('optDpi'), [
          for (final d in c.dpis) _chip('$d', s.dpi == d, () => onChanged(s.copyWith(dpi: d)), 'opt-dpi-$d'),
        ]),
    ];
    if (groups.isEmpty) return const SizedBox.shrink();
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Semantics(header: true, child: Text(t('options'), style: Theme.of(context).textTheme.titleMedium)),
          for (final g in groups) ...[const SizedBox(height: 12), g],
        ]),
      ),
    );
  }

  /// A label and its value on one line. Used for the paper size, where a title plus chips
  /// costs the height the primary action needs.
  Widget _dropdownGroup(BuildContext context, String title, List<String> options, String value,
          ValueChanged<String> onChanged, {String? note}) =>
      Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(children: [
            Text(title, style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
            const SizedBox(width: 8),
            DropdownButton<String>(
              key: const ValueKey('opt-paper-dropdown'),
              value: options.contains(value) ? value : options.first,
              isDense: true,
              items: [for (final o in options) DropdownMenuItem<String>(value: o, child: Text(o))],
              onChanged: (v) {
                if (v != null) onChanged(v);
              },
            ),
          ]),
          // Said next to the control, not in a tooltip or a toast: when the scanner reported no
          // paper size the user is looking at a size the app chose, and has to know that.
          if (note != null)
            Text(note,
                key: const ValueKey('opt-paper-note'),
                style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.onSurfaceVariant)),
          const SizedBox(height: 6),
        ],
      );

  Widget _group(BuildContext context, String title, List<Widget> chips, {String? note}) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title, style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
          // Said next to the control, not in a tooltip or a toast: when the scanner reported no
          // paper size the user is looking at a size the app chose, and has to know that.
          if (note != null) ...[
            const SizedBox(height: 2),
            Text(note,
                key: const ValueKey('opt-paper-note'),
                style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.onSurfaceVariant)),
          ],
          const SizedBox(height: 6),
          Wrap(spacing: 8, runSpacing: 8, children: chips),
        ],
      );

  Widget _chip(String label, bool selected, VoidCallback onTap, String key) => ChoiceChip(
        key: ValueKey(key),
        label: Text(label),
        selected: selected,
        onSelected: (_) => onTap(),
      );
}

class _StatusCard extends StatelessWidget {
  const _StatusCard({required this.icon, required this.text, this.color, this.live = false});
  final IconData icon;
  final String text;
  final Color? color;
  final bool live;
  @override
  Widget build(BuildContext context) => Card(
        child: Padding(
          padding: const EdgeInsets.all(TolbaSpacing.lg),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            ExcludeSemantics(child: Icon(icon, color: color)),
            const SizedBox(width: TolbaSpacing.md),
            // The live region belongs on the text itself: a container node with
            // no label would announce nothing.
            Expanded(child: Semantics(liveRegion: live, child: Text(text))),
          ]),
        ),
      );
}

class _CapabilitySection extends StatelessWidget {
  const _CapabilitySection({required this.title, required this.values});
  final String title;
  final List<String> values;
  @override
  Widget build(BuildContext context) {
    if (values.isEmpty) return const SizedBox.shrink();
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Semantics(header: true, child: Text(title, style: Theme.of(context).textTheme.titleMedium)),
          const SizedBox(height: 8),
          Wrap(spacing: 8, runSpacing: 8, children: values.map((v) => Chip(label: Text(v))).toList()),
        ]),
      ),
    );
  }
}

/// File name to show after a scan. Takes the host's name if it sent one,
/// else the last segment of [path]. Path separators and control characters
/// are cut and the length is capped, so a stray value cannot flood the UI.
String scanSavedName(Object? hostName, String path) {
  String last(String v) {
    final parts = v.split(RegExp(r'[\\/]'));
    return parts.isEmpty ? '' : parts.last;
  }

  final raw = hostName is String && hostName.trim().isNotEmpty
      ? last(hostName.trim())
      : last(path.trim());
  final clean = raw.replaceAll(RegExp(r'[\u0000-\u001F\u007F]'), '').trim();
  return clean.length > 80 ? clean.substring(0, 80) : clean;
}

/// The scanners that proved themselves, one row each, plus the honest line when none has answered yet.
class _ScanSourcesSection extends StatelessWidget {
  const _ScanSourcesSection({
    required this.scanners,
    required this.selectedPrinterId,
    required this.t,
    required this.onPick,
  });

  final List<ScanSourceEntry> scanners;
  final String? selectedPrinterId;
  final String Function(String key) t;
  final void Function(ScanSourceEntry source) onPick;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Semantics(
          header: true,
          child: Text(t('sourcesHeading'), style: theme.textTheme.titleMedium),
        ),
        const SizedBox(height: TolbaSpacing.sm),
        if (scanners.isEmpty)
          _StatusCard(icon: Icons.document_scanner_outlined, text: t('sourcesNoneYet'))
        else
          for (final source in scanners)
            Padding(
              padding: const EdgeInsets.only(bottom: TolbaSpacing.sm),
              child: OutlinedButton.icon(
                key: ValueKey('scan-source-${source.printerId}'),
                onPressed: source.printerId == selectedPrinterId ? null : () => onPick(source),
                icon: const Icon(Icons.document_scanner_outlined),
                label: Text(source.protocol.isEmpty
                    ? source.name
                    : '${source.name} · ${source.protocol}'),
              ),
            ),
      ],
    );
  }
}
