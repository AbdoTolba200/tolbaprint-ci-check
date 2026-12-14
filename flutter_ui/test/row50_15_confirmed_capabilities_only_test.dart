import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';

/// Row 50.15: the sentence is built from CONFIRMED capabilities only.
///
/// The row's own note on the page said the existing witness was weaker than the sentence: it built a payload
/// with one supported capability, so a change that let an unconfirmed one into the sentence stayed green. It was
/// right, and the hole was wider than a test: the host sends a confidence beside every attribute, and two of its
/// own rules produce a SUPPORTED state that nobody confirmed - a LIMITED capability query gives SUPPORTED with
/// confidence REPORTED, and values saved without a recorded sync give SUPPORTED with confidence INFERRED
/// (CapabilityConfidence, R3 and R4). The reader looked only at the state, so both were worded as facts.
///
/// What must turn these red:
///  - dropping the confidence gate: cases 1 and 2 word a partially verified paper list and an unverified colour,
///    and case 3's sentence gains parts it should not have;
///  - gating the explicit negative too: case 4 loses "one-sided printing", which the printer itself said;
///  - requiring a confidence key instead of falling back to the state: case 5 loses every part.
///
/// What this does not do: it does not decide what the card shows when the sentence is empty - that is the
/// summary card's own file - and it does not test the host's classification, only the reader's rule.
Map<String, dynamic> attr(
  String key,
  String state,
  String value, {
  String confidence = 'CONFIRMED',
  String source = 'استعلام مباشر',
  int verifiedAt = 0,
}) =>
    {
      'key': key,
      'label': key,
      'value': value,
      'state': state,
      'source': source,
      'lastVerifiedAt': verifiedAt,
      'confidence': confidence,
    };

void main() {
  final now = DateTime.utc(2026, 12, 14);

  test('row 50.15: a partially verified value is not a confirmed one', () {
    // R3: the capability query was LIMITED, so the values are reported, not confirmed.
    final s = buildCapabilitySummary({
      'attributes': [attr('paper', 'SUPPORTED', 'A4, A5', confidence: 'REPORTED')],
    }, now: now);

    expect(s.parts, isEmpty, reason: 'REPORTED paper must not be worded as a fact');
    expect(summarySentence('en', s), '');
  });

  test('row 50.15: a value saved without a recorded sync is not a confirmed one', () {
    // R4: state SUPPORTED, confidence INFERRED - the overall truth was never confirmed.
    final s = buildCapabilitySummary({
      'attributes': [
        attr('color', 'SUPPORTED', 'Color', confidence: 'INFERRED'),
        attr('duplex', 'SUPPORTED', 'DUPLEX', confidence: 'INFERRED'),
      ],
    }, now: now);

    expect(s.parts, isEmpty, reason: 'INFERRED colour and duplex must not become words');
  });

  test('row 50.15: the same attributes with CONFIRMED confidence do reach the sentence', () {
    // The positive control for the two cases above: the gate is what excludes them, not the payload shape.
    final s = buildCapabilitySummary({
      'attributes': [
        attr('color', 'SUPPORTED', 'Mono'),
        attr('paper', 'SUPPORTED', 'A4, A5'),
        attr('trays', 'SUPPORTED', 'AUTO,tray-1'),
        attr('duplex', 'UNSUPPORTED', '', confidence: 'REPORTED'),
      ],
    }, now: now);

    expect(summarySentence('ar', s), 'أبيض وأسود فقط، ورق A4 وA5، درج واحد، طباعة على وجه واحد');
  });

  test('row 50.15: the printer saying it cannot is still said, whatever its confidence', () {
    // R5a: explicit negative evidence arrives as state UNSUPPORTED with confidence REPORTED. It is the
    // device's own statement, so the sentence keeps it - the confidence gate is for positive claims.
    final s = buildCapabilitySummary({
      'attributes': [attr('duplex', 'UNSUPPORTED', '', confidence: 'REPORTED')],
    }, now: now);

    expect(s.parts.map((p) => p.key), ['simplex']);
    expect(summarySentence('ar', s), 'طباعة على وجه واحد');
  });

  test('row 50.15: a payload with no confidence key at all still reads its state', () {
    // What a payload stored by an older build looks like. The rule may only remove claims, never add one,
    // so falling back to the state cannot invent support.
    final legacy = {
      'attributes': [
        {'key': 'paper', 'value': 'A4', 'state': 'supported'},
      ],
    };
    final s = buildCapabilitySummary(legacy, now: now);
    expect(summarySentence('en', s), 'Paper A4');
  });

  test('row 50.15: an unknown capability is neither worded nor negated', () {
    final s = buildCapabilitySummary({
      'attributes': [
        attr('duplex', 'UNKNOWN', ''),
        attr('paper', 'UNKNOWN', 'A4'),
        attr('color', 'SUPPORTED', 'Color'),
      ],
    }, now: now);

    expect(s.parts.map((p) => p.fact), [CapabilityFact.color]);
    expect(summarySentence('en', s), 'Color and black and white');
  });
}
