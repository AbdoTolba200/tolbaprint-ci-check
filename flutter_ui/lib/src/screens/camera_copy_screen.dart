import 'dart:convert';

import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/still_photo.dart';
import 'camera_scan_pages_screen.dart';
import 'camera_strings.dart';

/// Row 52.26 (section 52, group 4: copy): photograph several pages, arrange them, and send them as one
/// ordinary print job.
///
/// The pages are the camera's photos, kept in the order the user leaves them. Printing goes through
/// `bridge.submitCopyPages`, so the host composes them into one document and sends it on the same path
/// every other print uses; this screen has no print path of its own. The options offered are only the ones
/// the printer reported (`getPrinterCapabilities`), so a printer that reported nothing offers nothing.
class CameraCopyScreen extends StatefulWidget {
  const CameraCopyScreen({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.printerName,
    required this.lang,
  });

  final TolbaBridge bridge;
  final String printerId;
  final String printerName;
  final String lang;

  @override
  State<CameraCopyScreen> createState() => _CameraCopyScreenState();
}

class _CameraCopyScreenState extends State<CameraCopyScreen> {
  final List<CameraScanPageView> _pages = [];
  CameraCopyOptions _options = const CameraCopyOptions();
  bool _busy = false;
  String? _error;
  String? _sent;

  String _t(String k) => cameraText(widget.lang, k);

  @override
  void initState() {
    super.initState();
    _loadOptions();
    // 50.18: the options offered are the ones this printer reported. A sweep can change them, and
    // an offer built from the previous capabilities is a button that promises what the device no
    // longer does, so the bridge's signal makes this screen read them again.
    widget.bridge.capabilityTick.addListener(_loadOptions);
  }

  @override
  void dispose() {
    widget.bridge.capabilityTick.removeListener(_loadOptions);
    super.dispose();
  }

  Future<void> _loadOptions() async {
    final caps = await widget.bridge.getPrinterCapabilities(widget.printerId);
    if (!mounted) return;
    final paper = [for (final s in (caps?['supportedPaperSizes'] as List?) ?? const []) '$s'];
    final colour = [for (final s in (caps?['supportedColorModes'] as List?) ?? const []) '$s'];
    final duplexModes = [for (final s in (caps?['supportedDuplexModes'] as List?) ?? const []) '$s'.toLowerCase()];
    final mediaTypes = [for (final s in (caps?['supportedMediaTypes'] as List?) ?? const []) '$s'];
    final qualities = [for (final s in (caps?['supportedQualities'] as List?) ?? const []) '$s'];
    setState(() => _options = CameraCopyOptions(
          paperSizes: paper,
          colorModes: colour,
          duplexOffered: duplexModes.any((m) => m != 'none' && m != 'simplex'),
          maxCopies: _maxCopiesIn(caps?['capabilitiesJson']),
          mediaTypes: mediaTypes,
          qualities: qualities,
        ));
  }

  /// The printer's own copy ceiling, read from the one place that writes it.
  ///
  /// `ippCopiesSupportedMax` is derived in core/TruthfulStateEngine.kt from the copies string the printer reported
  /// ("1-99", "99", "NOT_REPORTED") and published inside `capabilitiesJson`. This reads that key and does not parse
  /// the range again: the engine is the single writer, and a second parser of "1-99" is how two rules drift.
  ///
  /// Null means the printer did not say, which is not a ceiling: a ceiling of zero would disable the plus button on
  /// every printer whose snapshot is missing or unreadable, and that is the app inventing a limit.
  int? _maxCopiesIn(Object? capabilitiesJson) {
    if (capabilitiesJson is! String || capabilitiesJson.trim().isEmpty) return null;
    try {
      final decoded = jsonDecode(capabilitiesJson);
      if (decoded is! Map) return null;
      final raw = decoded['ippCopiesSupportedMax'];
      final parsed = raw is int ? raw : int.tryParse('${raw ?? ''}');
      return (parsed != null && parsed > 0) ? parsed : null;
    } catch (_) {
      return null;
    }
  }

  Future<void> _capture() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    final photo = await widget.bridge.captureStillPhoto();
    if (!mounted) return;
    setState(() => _busy = false);
    switch (photo.status) {
      case StillPhotoStatus.cancelled:
        return;
      case StillPhotoStatus.failed:
        setState(() =>
            _error = '${_t('copyCaptureFailed')} ${cameraFailureText(widget.lang, photo.code)}');
        return;
      case StillPhotoStatus.saved:
        setState(() {
          _sent = null;
          _pages.add(CameraScanPageView(
            id: photo.path,
            path: photo.path,
            label: '${_t('copyPage')} ${_pages.length + 1}',
          ));
        });
    }
  }

  Future<void> _print(CameraCopyChoice choice) async {
    if (_pages.isEmpty || _busy) return;
    setState(() {
      _busy = true;
      _error = null;
      _sent = null;
    });
    final result = await widget.bridge.submitCopyPages(
      widget.printerId,
      [for (final p in _pages) p.path ?? p.id],
      copies: choice.copies,
      paperSize: choice.paperSize,
      colorMode: choice.colorMode,
      duplex: choice.duplex,
      paperSizes: _options.paperSizes.isEmpty ? null : _options.paperSizes,
      colorModes: _options.colorModes.isEmpty ? null : _options.colorModes,
      duplexSupported: _options.duplexOffered,
      // The host refuses a count above the printer's ceiling with COPIES_UNSUPPORTED; it can only do that when it is
      // told the ceiling, and until now this call never passed one, so the refusal could not fire.
      maxCopies: _options.maxCopies,
      mediaType: choice.mediaType,
      quality: choice.quality,
    );
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (result.ok) {
        _sent = '${_t('copySent')} ${result.pageCount} ${_t('copyPagesWord')} · ${result.paperSizeUsed}';
      } else {
        // The host's refusal code has no sentence anywhere in the app yet, and a code is not copy.
        // Say the true thing and nothing more; the code is reported as a gap, not invented over.
        _error = _t('copyRefused');
      }
    });
  }

  Widget? _banner() {
    final lines = <String>[
      if (_sent != null) _sent!,
      if (_error != null) _error!,
    ];
    if (lines.isEmpty) return null;
    return Container(
      key: const Key('copy-banner'),
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      color: _error != null ? Colors.red.shade900 : Colors.green.shade900,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (var i = 0; i < lines.length; i++)
            Text(
              lines[i],
              key: Key('copy-banner-$i'),
              style: const TextStyle(color: Colors.white),
            ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (_pages.isEmpty) {
      return Directionality(
        textDirection: widget.lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
        child: Scaffold(
          appBar: AppBar(title: Text(_t('copyTitle'))),
          body: ListView(
            padding: const EdgeInsets.all(16),
            children: [
              Text(widget.printerName, style: Theme.of(context).textTheme.titleMedium),
              const SizedBox(height: 12),
              Text(_t('copyIntro')),
              const SizedBox(height: 16),
              FilledButton.icon(
                key: const Key('copy-capture'),
                onPressed: _busy ? null : _capture,
                icon: const Icon(Icons.camera_alt_outlined),
                label: Text(_busy ? _t('copyWorking') : _t('copyCapture')),
              ),
              if (_error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
                  child: Text(_error!, key: const Key('copy-error')),
                ),
            ],
          ),
        ),
      );
    }
    return Directionality(
      textDirection: widget.lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: CameraScanPagesScreen(
        pages: _pages,
        options: _options,
        lang: widget.lang,
        onReorder: (oldIndex, newIndex) => setState(() {
          final page = _pages.removeAt(oldIndex);
          _pages.insert(newIndex, page);
        }),
        onDelete: (id) => setState(() => _pages.removeWhere((p) => p.id == id)),
        onPrint: _print,
        onAddPage: _busy ? null : _capture,
        banner: _banner(),
      ),
    );
  }
}
