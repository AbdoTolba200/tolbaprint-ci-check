import 'dart:io' show File;

import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/screen_read.dart';
import '../models/still_photo.dart';
import '../theme/app_theme.dart';
import '../widgets/fault_read_panel.dart';
import '../widgets/printer_error_fault_matcher.dart';
import '../widgets/still_cropper.dart';
import 'camera_error_reader_screen.dart';
import 'camera_strings.dart';

typedef CropStill = Future<CroppedStill> Function({required String srcPath, required CropRect crop});

/// The entry from the printer's Diagnostics tab (spec 52.3). One button, no
/// preview surface: it opens [CameraErrorFlowScreen], which takes the photo.
class ReadPrinterScreenEntry extends StatelessWidget {
  const ReadPrinterScreenEntry({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode == 'ar' ? 'ar' : 'en';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        OutlinedButton.icon(
          key: const ValueKey('diag-read-screen'),
          icon: const Icon(Icons.photo_camera_outlined),
          label: Text(cameraText(lang, 'readScreen')),
          onPressed: () => Navigator.of(context).push(
            MaterialPageRoute<void>(
              builder: (_) => CameraErrorFlowScreen(bridge: bridge, lang: lang),
            ),
          ),
        ),
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Text(
            cameraText(lang, 'readScreenHint'),
            style: const TextStyle(color: TolbaColors.textSecondary, fontSize: 12),
          ),
        ),
      ],
    );
  }
}

enum _Stage { capturing, cropping, saving, reading, saved, failed, cancelled }

/// Photograph the printer's display, mark the screen area, save that crop, then
/// read the text off it with the on-device reader. A read that carries a
/// per-line confidence goes to the fault panel; one that carries none is shown
/// as raw text, not interpreted.
class CameraErrorFlowScreen extends StatefulWidget {
  const CameraErrorFlowScreen({
    super.key,
    required this.bridge,
    required this.lang,
    this.cropper = cropStillToFile,
  });

  final TolbaBridge bridge;
  final String lang;
  final CropStill cropper;

  @override
  State<CameraErrorFlowScreen> createState() => _CameraErrorFlowScreenState();
}

class _CameraErrorFlowScreenState extends State<CameraErrorFlowScreen> {
  _Stage _stage = _Stage.capturing;
  StillPhotoResult? _photo;
  String _failCode = '';
  CropRect _crop = const CropRect.initial();
  CroppedStill? _saved;
  ScreenReadResult? _read;

  String _t(String k) => cameraText(widget.lang, k);

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _capture());
  }

  Future<void> _capture() async {
    if (!mounted) return;
    setState(() {
      _stage = _Stage.capturing;
      _crop = const CropRect.initial();
      _saved = null;
      _read = null;
    });
    final r = await widget.bridge.captureStillPhoto();
    if (!mounted) return;
    setState(() {
      switch (r.status) {
        case StillPhotoStatus.saved:
          _photo = r;
          _stage = _Stage.cropping;
        case StillPhotoStatus.cancelled:
          _stage = _Stage.cancelled;
        case StillPhotoStatus.failed:
          _failCode = r.code;
          _stage = _Stage.failed;
      }
    });
  }

  Future<void> _useArea() async {
    final photo = _photo;
    if (photo == null) return;
    setState(() => _stage = _Stage.saving);
    try {
      final out = await widget.cropper(srcPath: photo.path, crop: _crop);
      if (!mounted) return;
      setState(() {
        _saved = out;
        _stage = _Stage.reading;
      });
      final read = await widget.bridge.readScreenText(out.path);
      if (!mounted) return;
      setState(() {
        _read = read;
        _stage = _Stage.saved;
      });
    } on StillCropException {
      if (!mounted) return;
      setState(() {
        _failCode = 'crop_failed';
        _stage = _Stage.failed;
      });
    }
  }

  /// One screen state per reader answer. Nothing is derived from a failure: a
  /// reader that did not run is never shown as "no text", and read text that
  /// carries no per-line confidence is shown raw, with no explanation.
  CameraErrorReadView _viewFor(ScreenReadResult? r) {
    if (r == null) return const CameraErrorReadView(kind: CameraErrorReadKind.readFailed, failureCode: 'ocr_failed');
    switch (r.kind) {
      case ScreenReadKind.read:
        return CameraErrorReadView(kind: CameraErrorReadKind.textOnly, rawText: r.text);
      case ScreenReadKind.noText:
        return const CameraErrorReadView(kind: CameraErrorReadKind.noTextFound);
      case ScreenReadKind.notClear:
        return const CameraErrorReadView(kind: CameraErrorReadKind.notClear);
      case ScreenReadKind.failed:
        if (r.code == 'ocr_unavailable') return const CameraErrorReadView(kind: CameraErrorReadKind.ocrNotAvailable);
        return CameraErrorReadView(kind: CameraErrorReadKind.readFailed, failureCode: r.code);
    }
  }

  String _failureText() => switch (_failCode) {
        'camera_permission_denied' => _t('failPermission'),
        'camera_permission_denied_permanently' => _t('failPermissionForever'),
        'camera_unavailable' => _t('failNoCamera'),
        'camera_in_progress' => _t('failBusy'),
        'crop_failed' => _t('cropFailed'),
        _ => _t('failGeneric'),
      };

  Widget _frame(Widget body) => Directionality(
        textDirection: widget.lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
        child: Scaffold(
          appBar: AppBar(title: Text(_t('errTitle'))),
          body: body,
        ),
      );

  @override
  Widget build(BuildContext context) {
    switch (_stage) {
      case _Stage.capturing:
      case _Stage.saving:
      case _Stage.reading:
        return _frame(Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const CircularProgressIndicator(key: Key('camera.busy')),
              const SizedBox(height: 12),
              Text(switch (_stage) {
                _Stage.capturing => _t('capturing'),
                _Stage.reading => _t('reading'),
                _ => _t('saving'),
              }),
            ],
          ),
        ));
      case _Stage.cancelled:
        return _frame(_message(const Key('camera.cancelled'), _t('cancelledMsg')));
      case _Stage.failed:
        return _frame(_message(
          Key('camera.failure.${_failCode.isEmpty ? 'unknown' : _failCode}'),
          _failureText(),
        ));
      case _Stage.cropping:
        final p = _photo!;
        return _frame(Column(
          children: [
            Padding(
              padding: const EdgeInsets.all(16),
              child: Text(_t('cropHint'), key: const Key('cropper.hint')),
            ),
            Expanded(
              child: StillCropper(
                path: p.path,
                aspect: p.width / p.height,
                crop: _crop,
                unreadableLabel: _t('failGeneric'),
                onChanged: (c) => setState(() => _crop = c),
              ),
            ),
            Padding(
              padding: const EdgeInsets.all(16),
              child: Row(
                children: [
                  OutlinedButton(
                    key: const Key('cropper.retake'),
                    onPressed: _capture,
                    child: Text(_t('retake')),
                  ),
                  const Spacer(),
                  FilledButton(
                    key: const Key('cropper.useArea'),
                    onPressed: _useArea,
                    child: Text(_t('useArea')),
                  ),
                ],
              ),
            ),
          ],
        ));
      case _Stage.saved:
        final s = _saved!;
        final read = _read;
        final confidence = _readConfidence(read);
        if (read != null && confidence != null) {
          // Rows 52.6/52.7/52.8: the reader gave a confidence for the text it
          // produced, so the panel can decide whether that text may be read as a
          // code at all and, when it can, ask the maker's table what it means.
          return _frame(ListView(
            padding: const EdgeInsets.all(16),
            children: [
              _stillHeader(s),
              const SizedBox(height: 12),
              FaultReadPanel(
                read: FaultScreenRead(rawText: read.text, readConfidence: confidence),
                matcher: const PrinterErrorTableMatcher(),
                lang: widget.lang,
                onRetake: _capture,
              ),
            ],
          ));
        }
        return CameraErrorReaderScreen(
          view: _viewFor(read),
          lang: widget.lang,
          onRetake: _capture,
          header: _stillHeader(s),
        );
    }
  }

  /// The reader's own confidence in the text it returned, or null when it gave
  /// none for any line. The fault panel needs one number to decide whether a
  /// read may be interpreted, so a read without it keeps the raw-text view
  /// instead of being called unclear on a guess.
  double? _readConfidence(ScreenReadResult? r) {
    if (r == null || r.kind != ScreenReadKind.read) return null;
    var best = 0.0;
    for (final line in r.lines) {
      if (line.confidence > best) best = line.confidence;
    }
    return best > 0 ? best : null;
  }

  /// The saved still and its file name, shown above whatever the read came to.
  Widget _stillHeader(CroppedStill s) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(_t('stillSaved'), style: const TextStyle(fontWeight: FontWeight.w600)),
          const SizedBox(height: 8),
          Image.file(
            File(s.path),
            key: const Key('cameraErr.still'),
            height: 200,
            fit: BoxFit.contain,
            errorBuilder: (_, __, ___) => Text(_t('failGeneric')),
          ),
          const SizedBox(height: 4),
          Text(s.path.split('/').last, key: const Key('cameraErr.stillName')),
        ],
      );

  Widget _message(Key key, String text) => Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(text, key: key),
            const SizedBox(height: 16),
            FilledButton(
              key: const Key('camera.retry'),
              onPressed: _capture,
              child: Text(_t('retry')),
            ),
          ],
        ),
      );
}
