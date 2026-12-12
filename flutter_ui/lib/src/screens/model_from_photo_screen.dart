import 'dart:io' show File;
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/label_model_matcher.dart';
import '../models/screen_read.dart';
import '../models/model_match.dart';
import '../models/still_photo.dart';
import '../widgets/model_from_photo_panel.dart';
import 'camera_strings.dart';
import 'confirm_model_sheet.dart';

/// Spec 52.11/52.12 entry: on the printer's Overview tab, next to the cards that
/// say what the printer is. One button; it opens [ModelFromPhotoScreen].
class ModelFromPhotoEntry extends StatelessWidget {
  const ModelFromPhotoEntry({
    super.key,
    required this.bridge,
    required this.printer,
    this.matcher,
  });

  final TolbaBridge bridge;
  final PrinterSummaryVm printer;

  /// Null = the label matcher (on-device text reader + the app's catalog).
  final ModelMatcher? matcher;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode == 'ar' ? 'ar' : 'en';
    return Align(
      alignment: AlignmentDirectional.centerStart,
      child: OutlinedButton.icon(
        key: const ValueKey('overview-model-from-photo'),
        icon: const Icon(Icons.photo_camera_outlined),
        label: Text(cameraText(lang, 'modelFromPhoto')),
        onPressed: () => Navigator.of(context).push(
          MaterialPageRoute<void>(
            builder: (_) => ModelFromPhotoScreen(
              bridge: bridge,
              printerId: printer.id,
              printerName: printer.displayName,
              matcher: matcher,
              lang: lang,
            ),
          ),
        ),
      ),
    );
  }
}

/// The panel shows `'$e'`, so this prints as the bare host code.
class _CaptureFailure implements Exception {
  _CaptureFailure(this.code);
  final String code;
  @override
  String toString() => code;
}

/// Hosts [ModelFromPhotoPanel] for one printer. The photo comes from the shared
/// capture path (`bridge.captureStillPhoto`); a picked candidate opens
/// [ConfirmModelSheet], which saves through `bridge.bindPrinterModel` and closes
/// only when the host read the row back. Nothing is adopted without that tap.
class ModelFromPhotoScreen extends StatefulWidget {
  const ModelFromPhotoScreen({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.printerName,
    this.matcher,
    required this.lang,
  });

  final TolbaBridge bridge;
  final String printerId;
  final String printerName;
  final ModelMatcher? matcher;
  final String lang;

  @override
  State<ModelFromPhotoScreen> createState() => _ModelFromPhotoScreenState();
}

class _ModelFromPhotoScreenState extends State<ModelFromPhotoScreen> {
  String? _boundModel;
  String? _lastPhotoPath;

  /// The candidates on screen when the user picks one. The host binds only a
  /// model in this list, so the sheet cannot save something nobody was shown.
  List<ModelCandidate> _shown = const [];

  /// Shipped matcher: the label text read by the shared on-device reader from the
  /// photo the capture path just saved, matched against the catalog list the host
  /// carries. A test can inject another through the widget's `matcher`.
  late final ModelMatcher _matcher = widget.matcher ??
      LabelModelMatcher(
        readLabel: (_) async {
          final path = _lastPhotoPath;
          if (path == null) return const ScreenReadResult.failed('ocr_bad_path');
          return widget.bridge.readScreenText(path);
        },
        loadCatalog: () async => CatalogLoad.fromHost(await widget.bridge.getCatalogModels()),
      );

  String _t(String k) => cameraText(widget.lang, k);

  /// null = the user left the camera. A failure throws a readable code, which
  /// the panel shows as its error line.
  Future<Uint8List?> _capture() async {
    final r = await widget.bridge.captureStillPhoto();
    switch (r.status) {
      case StillPhotoStatus.cancelled:
        return null;
      case StillPhotoStatus.failed:
        throw _CaptureFailure(r.code);
      case StillPhotoStatus.saved:
        _lastPhotoPath = r.path;
        return File(r.path).readAsBytes();
    }
  }

  /// Row 51.57: null on a confirmed write, else the host's reason CODE. The host's sentence is deliberately not
  /// used even when one arrives: it is composed in the host's language, and this screen has its own.
  Future<String?> _bind(String printerId, String model) async {
    final r = await widget.bridge.bindPrinterModel(printerId, model, candidates: _shown);
    if (r.ok) return null;
    return r.error;
  }

  Future<void> _pick(ModelCandidate c) async {
    final saved = await ConfirmModelSheet.show(
      context,
      printerId: widget.printerId,
      printerName: widget.printerName,
      candidateModel: c.modelName,
      bind: _bind,
    );
    if (saved == true && mounted) setState(() => _boundModel = c.modelName);
  }

  @override
  Widget build(BuildContext context) {
    return Directionality(
      textDirection: widget.lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: Scaffold(
        appBar: AppBar(title: Text(_t('modelFromPhotoTitle'))),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text(widget.printerName, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 12),
            if (_boundModel != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 12),
                child: Text('${_t('modelSavedAs')} $_boundModel', key: const Key('mfp-bound')),
              ),
            ModelFromPhotoPanel(
              matcher: _matcher,
              onCapture: _capture,
              onPickCandidate: _pick,
              onCandidates: (list) {
                if (mounted) setState(() => _shown = list);
              },
            ),
          ],
        ),
      ),
    );
  }
}
