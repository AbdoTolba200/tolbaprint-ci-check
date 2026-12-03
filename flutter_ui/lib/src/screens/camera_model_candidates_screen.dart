import 'package:flutter/material.dart';

import 'camera_strings.dart';

class CameraModelCandidate {
  const CameraModelCandidate({required this.modelId, required this.name, required this.confidence});

  final String modelId;
  final String name;

  /// 0..1. Shown as a percentage next to the suggestion.
  final double confidence;
}

/// Up to three suggestions. Nothing is called confirmed until the user taps it.
class CameraModelCandidatesScreen extends StatelessWidget {
  const CameraModelCandidatesScreen({
    super.key,
    required this.candidates,
    required this.lang,
    required this.onConfirm,
    this.confirmedModelId,
  });

  final List<CameraModelCandidate> candidates;
  final String lang;
  final void Function(String modelId) onConfirm;
  final String? confirmedModelId;

  String _t(String k) => cameraText(lang, k);

  @override
  Widget build(BuildContext context) {
    final shown = (List<CameraModelCandidate>.of(candidates)
          ..sort((a, b) => b.confidence.compareTo(a.confidence)))
        .take(3)
        .toList();
    return Directionality(
      textDirection: lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: Scaffold(
        appBar: AppBar(title: Text(_t('candTitle'))),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text(_t('candHint')),
            const SizedBox(height: 12),
            if (shown.isEmpty) Text(_t('noCandidates'), key: const Key('cameraModel.none')),
            for (final c in shown)
              Card(
                key: Key('cameraModel.${c.modelId}'),
                child: ListTile(
                  title: Text(c.name),
                  subtitle: Text('${_t('confidence')}: ${(c.confidence.clamp(0.0, 1.0) * 100).round()}%'),
                  trailing: confirmedModelId == c.modelId
                      ? Text(_t('confirmed'), key: Key('cameraModel.confirmed.${c.modelId}'))
                      : TextButton(
                          key: Key('cameraModel.confirm.${c.modelId}'),
                          onPressed: () => onConfirm(c.modelId),
                          child: Text(_t('confirm')),
                        ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
