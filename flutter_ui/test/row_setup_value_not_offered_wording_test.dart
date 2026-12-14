import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';

/// A refused setting's sentence has to read as a sentence whether or not this build has words for
/// the setting's identifier.
///
/// The template used to put the name inline, and refusalFieldName renders an unknown field as
/// nothing - so an unknown setting read "The chosen  is not one this printer offers", with two
/// spaces where the name should have been. The name sits in an optional clause now: a known setting
/// is still named, and an unknown one leaves a sentence that reads.
void main() {
  Map<String, String> params(String field) => {'field': field, 'value': 'A5'};

  test('a known setting is named in the sentence', () {
    final text = refusalText('en', kSetupValueNotOfferedKey, params: params('paperSize'));
    expect(text.contains('paper size'), isTrue, reason: text);
    expect(text.contains('paperSize'), isFalse, reason: 'the identifier is never shown: $text');
  });

  test('an unknown setting still reads as a sentence', () {
    final text = refusalText('en', kSetupValueNotOfferedKey, params: params('stapleEdge'));
    expect(text.contains('stapleEdge'), isFalse, reason: 'no identifier: $text');
    expect(text.contains('  '), isFalse, reason: 'no doubled space where a name was: $text');
    expect(text.startsWith('The chosen value is not one this printer offers'), isTrue, reason: text);
  });

  test('the same holds in Arabic', () {
    final known = refusalText('ar', kSetupValueNotOfferedKey, params: params('paperSize'));
    final unknown = refusalText('ar', kSetupValueNotOfferedKey, params: params('stapleEdge'));
    expect(known.contains('مقاس الورق'), isTrue, reason: known);
    expect(unknown.contains('stapleEdge'), isFalse, reason: unknown);
    expect(unknown.contains('  '), isFalse, reason: unknown);
    expect(unknown.contains('القيمة المختارة'), isTrue, reason: unknown);
  });

  test('no field at all is the same case as an unknown one', () {
    final text = refusalText('en', kSetupValueNotOfferedKey, params: {'value': 'A5'});
    expect(text.contains('  '), isFalse, reason: text);
    expect(text.startsWith('The chosen value'), isTrue, reason: text);
  });
}
