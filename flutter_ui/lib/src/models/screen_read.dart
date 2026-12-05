/// What the on-device text reader said about a saved screen crop (spec 52.3,
/// 52.6). Four answers, and they are different on purpose:
///  * [ScreenReadKind.read]     text was found; [text] is exactly what was read.
///  * [ScreenReadKind.noText]   the reader ran and found no text in the area.
///  * [ScreenReadKind.notClear] text was found but the reader's own confidence
///                              is low; no text is passed on.
///  * [ScreenReadKind.failed]   the reader did not run or crashed (model not
///                              ready, bad file, host without the method).
///                              This is NOT "no text": [code] says why.
/// Failure codes: ocr_unavailable (host has no reader), ocr_model_unavailable,
/// ocr_failed, ocr_bad_path, ocr_bad_image.
enum ScreenReadKind { read, noText, notClear, failed }

class ScreenReadLine {
  const ScreenReadLine(this.text, this.confidence);
  final String text;

  /// 0..1 from the reader; 0 when the reader gave none.
  final double confidence;
}

class ScreenReadResult {
  const ScreenReadResult._(this.kind, {this.text = '', this.lines = const [], this.code = ''});

  const ScreenReadResult.noText() : this._(ScreenReadKind.noText);
  const ScreenReadResult.notClear() : this._(ScreenReadKind.notClear);
  const ScreenReadResult.failed(String code) : this._(ScreenReadKind.failed, code: code);

  final ScreenReadKind kind;
  final String text;
  final List<ScreenReadLine> lines;
  final String code;

  /// A "read" answer with no text, or an outcome this app does not know, is a
  /// failure: the screen is never shown an empty read as if it were a result.
  factory ScreenReadResult.fromHost(Map<String, dynamic>? raw) {
    if (raw == null) return const ScreenReadResult.failed('ocr_failed');
    if (raw['ok'] != true) {
      final code = raw['errorCode']?.toString() ?? '';
      return ScreenReadResult.failed(code.isEmpty ? 'ocr_failed' : code);
    }
    switch (raw['outcome']?.toString()) {
      case 'read':
        final text = raw['text']?.toString().trim() ?? '';
        if (text.isEmpty) return const ScreenReadResult.failed('ocr_failed');
        final lines = <ScreenReadLine>[
          for (final l in (raw['lines'] as List?) ?? const [])
            if (l is Map) ScreenReadLine(l['text']?.toString() ?? '', (l['confidence'] as num?)?.toDouble() ?? 0),
        ];
        return ScreenReadResult._(ScreenReadKind.read, text: text, lines: lines);
      case 'no_text':
        return const ScreenReadResult.noText();
      case 'not_clear':
        return const ScreenReadResult.notClear();
      default:
        return const ScreenReadResult.failed('ocr_failed');
    }
  }
}
