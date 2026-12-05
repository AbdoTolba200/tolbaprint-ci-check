import 'package:flutter/material.dart';

import '../theme/app_theme.dart';
import 'camera_strings.dart';

/// What the error-screen read came to. Mirrors the native outcome; this widget never decides it.
enum CameraErrorReadKind { needsCrop, notClear, noMatch, match, ocrNotAvailable, textOnly, readFailed, noTextFound }

class CameraErrorReadView {
  const CameraErrorReadView({
    required this.kind,
    this.rawText = '',
    this.explanation,
    this.nextStep,
    this.linkedDiagnostic,
    this.failureCode = '',
  });

  final CameraErrorReadKind kind;
  final String rawText;
  final String? explanation;
  final String? nextStep;
  final String? linkedDiagnostic;

  /// For [CameraErrorReadKind.readFailed]: why the reader did not run.
  final String failureCode;
}

/// Shows the raw text beside the explanation. With no match or an unclear photo it shows no explanation.
class CameraErrorReaderScreen extends StatelessWidget {
  const CameraErrorReaderScreen({
    super.key,
    required this.view,
    required this.lang,
    required this.onRetake,
    this.onOpenDiagnostic,
    this.header,
  });

  final CameraErrorReadView view;
  final String lang;
  final VoidCallback onRetake;
  final void Function(String diagnostic)? onOpenDiagnostic;

  /// Shown above the result, e.g. the saved still the text would be read from.
  final Widget? header;

  String _t(String k) => cameraText(lang, k);

  @override
  Widget build(BuildContext context) {
    final children = <Widget>[if (header != null) header!];
    switch (view.kind) {
      case CameraErrorReadKind.textOnly:
        children
          ..add(_labelled(_t('rawText'), view.rawText, const Key('cameraErr.raw')))
          ..add(_note(_t('textOnlyNote'), const Key('cameraErr.textOnly')));
        break;
      case CameraErrorReadKind.noTextFound:
        children.add(_note(_t('noTextFound'), const Key('cameraErr.noTextFound')));
        break;
      case CameraErrorReadKind.readFailed:
        children.add(_note(
          _t(view.failureCode == 'ocr_model_unavailable' ? 'readFailedModel' : 'readFailedGeneric'),
          const Key('cameraErr.readFailed'),
        ));
        break;
      case CameraErrorReadKind.ocrNotAvailable:
        children.add(_note(_t('ocrNotYet'), const Key('cameraErr.ocrNotYet')));
        break;
      case CameraErrorReadKind.needsCrop:
        children.add(_note(_t('needsCrop'), const Key('cameraErr.needsCrop')));
        break;
      case CameraErrorReadKind.notClear:
        children.add(_note(_t('notClear'), const Key('cameraErr.notClear')));
        break;
      case CameraErrorReadKind.noMatch:
        children
          ..add(_labelled(_t('rawText'), view.rawText, const Key('cameraErr.raw')))
          ..add(_note(_t('noMatch'), const Key('cameraErr.noMatch')));
        break;
      case CameraErrorReadKind.match:
        children.add(_labelled(_t('rawText'), view.rawText, const Key('cameraErr.raw')));
        if (view.explanation != null) {
          children.add(_labelled(_t('explanation'), view.explanation!, const Key('cameraErr.explanation')));
        }
        if (view.nextStep != null) {
          children.add(_labelled(_t('nextStep'), view.nextStep!, const Key('cameraErr.nextStep')));
        }
        final d = view.linkedDiagnostic;
        if (d != null) {
          children.add(
            TextButton(
              key: const Key('cameraErr.diagnostic'),
              onPressed: onOpenDiagnostic == null ? null : () => onOpenDiagnostic!(d),
              child: Text(_t('diagLink')),
            ),
          );
        }
        break;
    }
    children.add(
      OutlinedButton(key: const Key('cameraErr.retake'), onPressed: onRetake, child: Text(_t('retake'))),
    );
    return Directionality(
      textDirection: lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: Scaffold(
        appBar: AppBar(title: Text(_t('errTitle'))),
        body: ListView(padding: const EdgeInsets.all(16), children: children),
      ),
    );
  }

  Widget _note(String text, Key key) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 8),
        child: Text(text, key: key, style: const TextStyle(color: TolbaColors.textSecondary)),
      );

  Widget _labelled(String label, String value, Key key) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 8),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label, style: const TextStyle(fontWeight: FontWeight.w600)),
            const SizedBox(height: 4),
            Text(value, key: key),
          ],
        ),
      );
}
