import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';

/// Row 50.95: a named preset's refusal is a key, not an Arabic sentence in the host.
///
/// The host used to throw `اسم الإعداد لا يمكن أن يكون فارغًا` from PrinterPresetStore, which could only ever speak
/// Arabic. It now throws PRESET_NAME_EMPTY, and the screen words it in the language on screen - this is that wording.
void main() {
  test('Row50_95TheEmptyPresetNameRefusalIsWordedInBothLanguages', () {
    final ar = refusalText('ar', 'PRESET_NAME_EMPTY');
    final en = refusalText('en', 'PRESET_NAME_EMPTY');
    expect(ar, isNotEmpty);
    expect(en, isNotEmpty);
    expect(ar, isNot(equals(en)));
    // The entry, not the fallback: a missing entry would hand back the generic line instead.
    expect(ar, isNot(equals(refusalFallback('ar'))));
    expect(en, isNot(equals(refusalFallback('en'))));
    // And never the raw token.
    expect(ar, isNot(contains('PRESET_NAME_EMPTY')));
    expect(en, isNot(contains('PRESET_NAME_EMPTY')));
  });
}
