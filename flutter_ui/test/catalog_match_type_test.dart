import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/catalog_match_type.dart';

void main() {
  test('EveryStoredSourceMapsToItsOwnType', () {
    expect(catalogMatchTypeOf('UNRESOLVED'), 'unresolved');
    expect(catalogMatchTypeOf('EXACT_MODEL'), 'exact_model');
    expect(catalogMatchTypeOf('FAMILY_MATCH'), 'family_match');
    expect(catalogMatchTypeOf('VENDOR_CLASS_MATCH'), 'vendor_class_match');
    expect(catalogMatchTypeOf('GENERIC_FALLBACK'), 'generic_fallback');
    expect(catalogMatchTypeOf('FALLBACK'), 'generic_fallback');
  });

  test('TheSameValueInAnotherCaseOrWithSpaceIsTheSameValue', () {
    expect(catalogMatchTypeOf(' exact_model '), 'exact_model');
    expect(catalogMatchTypeOf('fallback'), 'generic_fallback');
    expect(catalogMatchTypeOf('  unresolved'), 'unresolved');
  });

  test('ANameThatMerelyContainsAWordIsNotThatMatch', () {
    // Each of these was read as a match by the substring test this replaces.
    for (final source in <String>[
      'PAPER_FALLBACK',
      'FAMILY',
      'VENDOR',
      'EXACT_MODEL_V2',
      'LOCAL_CATALOG',
      'ONLINE',
      'ONLINE_CACHE',
      'CATALOG',
      '',
      '   ',
    ]) {
      expect(catalogMatchTypeOf(source), 'unresolved', reason: 'source: "$source"');
    }
    expect(catalogMatchTypeOf(null), 'unresolved');
  });
}
