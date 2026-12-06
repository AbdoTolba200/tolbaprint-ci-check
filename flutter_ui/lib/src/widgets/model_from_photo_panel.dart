import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../models/model_match.dart';
import '../screens/camera_strings.dart';

/// Row 52.11 - photograph the device, show the top three models with
/// confidence.
///
/// [onCapture] supplies the photo bytes (null result = user cancelled). It is
/// injected because the project has no camera plugin yet; when [onCapture] is
/// null the capture button is disabled and says why. Strings come from the
/// arb files (keys modelPhoto*).
class ModelFromPhotoPanel extends StatefulWidget {
  const ModelFromPhotoPanel({
    super.key,
    required this.matcher,
    this.onCapture,
    this.onPickCandidate,
    this.onCandidates,
  });

  final ModelMatcher matcher;
  final Future<Uint8List?> Function()? onCapture;

  /// Called when the user taps a candidate. Null = candidates are not tappable.
  /// Tapping only asks to confirm; it never adopts the model by itself.
  final void Function(ModelCandidate candidate)? onPickCandidate;

  /// Called with the candidates the panel is showing. The screen sends them to
  /// the host, which refuses to bind a model that is not one of them.
  final void Function(List<ModelCandidate> candidates)? onCandidates;

  @override
  State<ModelFromPhotoPanel> createState() => _ModelFromPhotoPanelState();
}

class _ModelFromPhotoPanelState extends State<ModelFromPhotoPanel> {
  bool _busy = false;
  int? _photoBytes;
  ModelMatchResult? _result;
  String? _errorDetail;

  Future<void> _capture() async {
    final capture = widget.onCapture;
    if (capture == null || _busy) return;
    setState(() {
      _busy = true;
      _errorDetail = null;
    });
    try {
      final photo = await capture();
      if (photo == null) {
        if (mounted) setState(() => _busy = false);
        return;
      }
      if (mounted) setState(() => _photoBytes = photo.length);
      final result = await widget.matcher.match(photo);
      if (mounted) {
        setState(() {
          _result = result;
          _busy = false;
        });
        widget.onCandidates?.call(result.topThree);
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _errorDetail = '$e';
          _result = null;
          _busy = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final result = _result;
    final notYet = widget.matcher is NotYetModelMatcher ||
        result?.status == ModelMatchStatus.notYet;
    final canCapture = widget.onCapture != null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (notYet)
          Container(
            key: const Key('mfp-not-yet'),
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: Colors.red.shade900,
              border: Border.all(color: Colors.yellow, width: 3),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(children: [
                  const Icon(Icons.block, color: Colors.white),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      l10n.modelPhotoNotYetTitle,
                      key: const Key('mfp-not-yet-title'),
                      style: const TextStyle(
                          color: Colors.white,
                          fontSize: 18,
                          fontWeight: FontWeight.w800),
                    ),
                  ),
                ]),
                const SizedBox(height: 8),
                Text(l10n.modelPhotoNotYetBody,
                    style: const TextStyle(color: Colors.white)),
              ],
            ),
          ),
        const SizedBox(height: 12),
        FilledButton(
          key: const Key('mfp-capture'),
          onPressed: canCapture && !_busy ? _capture : null,
          child: Text(_busy ? l10n.modelPhotoWorking : l10n.modelPhotoCapture),
        ),
        if (!canCapture)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text(l10n.modelPhotoNoCamera, key: const Key('mfp-no-camera')),
          ),
        if (_photoBytes != null)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text(l10n.modelPhotoCaptured(_photoBytes!),
                key: const Key('mfp-photo')),
          ),
        if (_errorDetail != null)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text(l10n.modelPhotoError(_errorDetail!), key: const Key('mfp-error')),
          ),
        if (result != null && result.status == ModelMatchStatus.notYet)
          Padding(
            padding: const EdgeInsets.only(top: 12),
            child: Text(l10n.modelPhotoNothingIdentified,
                key: const Key('mfp-nothing-identified'),
                style: const TextStyle(fontWeight: FontWeight.w700)),
          ),
        if (result != null && result.status == ModelMatchStatus.matched)
          _candidates(result, l10n),
        if (result != null && result.status != ModelMatchStatus.notYet) _labelOutcome(result),
      ],
    );
  }

  /// What the label reader and the catalog said, in words that keep "read
  /// nothing", "could not read", "could not load the list" and "read it, not in
  /// the catalog" apart.
  Widget _labelOutcome(ModelMatchResult r) {
    final lang = Localizations.localeOf(context).languageCode == 'ar' ? 'ar' : 'en';
    String t(String k) => cameraText(lang, k);
    final lines = <Widget>[];
    switch (r.status) {
      case ModelMatchStatus.notInCatalog:
        lines.add(Text(t('mfpNotInCatalog'), key: const Key('mfp-not-in-catalog')));
      case ModelMatchStatus.noTextRead:
        lines.add(Text(t('mfpNoText'), key: const Key('mfp-no-text')));
      case ModelMatchStatus.readNotClear:
        lines.add(Text(t('mfpNotClear'), key: const Key('mfp-not-clear')));
      case ModelMatchStatus.readFailed:
        lines.add(Text('${t('mfpReadFailed')} ${r.code}', key: const Key('mfp-read-failed')));
      case ModelMatchStatus.catalogUnavailable:
        lines.add(Text('${t('mfpCatalogUnavailable')} ${r.code}', key: const Key('mfp-catalog-unavailable')));
      case ModelMatchStatus.matched:
      case ModelMatchStatus.notYet:
        break;
    }
    if (r.readText.isNotEmpty) {
      lines.add(Text(t('mfpReadLabel'), style: const TextStyle(fontWeight: FontWeight.w700)));
      lines.add(Text(r.readText, key: const Key('mfp-read-text')));
    }
    if (r.ignoredSerials.isNotEmpty) {
      lines.add(Text('${t('mfpSerialIgnored')} ${r.ignoredSerials.join(', ')}', key: const Key('mfp-serial-ignored')));
    }
    for (var i = 0; i < r.conflicts.length; i++) {
      lines.add(Text('${t('mfpConflict')} ${r.conflicts[i]}', key: Key('mfp-conflict-$i')));
    }
    if (lines.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 12),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: lines),
    );
  }

  String _evidenceLabel(MatchEvidence e) {
    final lang = Localizations.localeOf(context).languageCode == 'ar' ? 'ar' : 'en';
    final k = switch (e.kind) {
      MatchEvidenceKind.modelNumber => 'mfpEvModelNumber',
      MatchEvidenceKind.modelName => 'mfpEvModelName',
      MatchEvidenceKind.vendorName => 'mfpEvVendor',
    };
    return '${cameraText(lang, k)} ${e.value}';
  }

  Widget _candidates(ModelMatchResult result, AppLocalizations l10n) {
    final top = result.topThree;
    if (top.isEmpty) {
      return Padding(
        padding: const EdgeInsets.only(top: 12),
        child: Text(l10n.modelPhotoNoMatch, key: const Key('mfp-empty')),
      );
    }
    return Column(
      key: const Key('mfp-list'),
      children: [
        for (var i = 0; i < top.length; i++)
          ListTile(
            key: Key('mfp-candidate-$i'),
            title: Text(top[i].modelName),
            subtitle: top[i].evidence.isEmpty
                ? null
                : Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    for (var j = 0; j < top[i].evidence.length; j++)
                      Text(_evidenceLabel(top[i].evidence[j]), key: Key('mfp-evidence-$i-$j')),
                  ]),
            trailing: Text('${(top[i].confidence * 100).round()}%'),
            onTap: widget.onPickCandidate == null ? null : () => widget.onPickCandidate!(top[i]),
          ),
      ],
    );
  }
}
