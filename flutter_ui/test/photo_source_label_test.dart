import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/photo_source_label.dart';

void main() {
  test('every known source has distinct Arabic and English wording', () {
    const sources = ['user', 'official', 'trusted', 'device', 'representative', 'none'];
    final en = sources.map((s) => photoSourceLabel(ar: false, source: s)).toSet();
    final ar = sources.map((s) => photoSourceLabel(ar: true, source: s)).toSet();
    expect(en.length, sources.length);
    expect(ar.length, sources.length);
  });

  test('unknown source reads as no image, never as verified', () {
    expect(photoSourceLabel(ar: false, source: 'weird'), 'No image yet');
  });

  test('representative image is labeled as not the exact model', () {
    expect(photoSourceLabel(ar: false, source: 'representative'), contains('not your exact model'));
  });

  test('clear is only available for a user photo', () {
    expect(canClearUserPhoto('user'), isTrue);
    expect(canClearUserPhoto('USER'), isTrue);
    expect(canClearUserPhoto('official'), isFalse);
    expect(canClearUserPhoto('none'), isFalse);
  });
}
