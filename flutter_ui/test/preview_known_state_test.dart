import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// Review finding 1: a print source the app has not asked about is not the same as no print
/// source, and the screen must be able to tell them apart.
class _FakeBridge extends TolbaBridge {}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('a bridge that has not bootstrapped reports the source as not known', () {
    final bridge = _FakeBridge();
    expect(bridge.previewKnown, isFalse);
    expect(bridge.preview.hasSource, isFalse);
  });

  test('a state that came from the core is known, even when it holds no file', () {
    final preview = PreviewStateVm.fromMap({
      'hasSource': false,
      'previewKind': 'none',
      'fileName': '',
    });
    expect(preview.known, isTrue);
    expect(preview.hasSource, isFalse);
  });

  test('a state built by hand is not known unless it says so', () {
    const preview = PreviewStateVm(
      hasSource: true,
      previewKind: 'pdf',
      fileName: 'a.pdf',
      mimeType: 'application/pdf',
      sizeBytes: 10,
      pageSelectionSupported: true,
      totalPages: 1,
      selectedPages: [],
      pageRange: 'All',
      canSubmit: true,
      previewAvailable: true,
      userMessage: '',
      technicalMessage: '',
    );
    expect(preview.known, isFalse);
  });

  test('the initial preview carries no user-facing copy of its own', () {
    final bridge = _FakeBridge();
    expect(bridge.preview.userMessage, isEmpty);
    expect(bridge.preview.technicalMessage, isEmpty);
  });
}
