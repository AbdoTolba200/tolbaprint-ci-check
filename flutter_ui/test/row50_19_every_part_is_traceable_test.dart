import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';

/// Row 50.19: every sentence in the summary traces to a property with a known source and verification time,
/// and an Unknown property appears neither as supported nor as unsupported.
///
/// The page's own note on the row: the existing cases read one part at a time, and nothing read a COMPLETE
/// summary - so "every sentence" was never the thing under test. These cases read whole summaries: four facts
/// at once, then the same summary with one part's provenance removed, then a summary made only of unknowns.
///
/// What must turn these red:
///  - making traceable an aggregate that passes when any part is traceable: case 2 has one part without a
///    source and the other three traceable, and asserts per part;
///  - dropping the attribute the part came from: case 1 requires every part to name its own attribute;
///  - reporting the newest verification instead of the oldest: case 1 pins the summary's time to the oldest;
///  - worded an Unknown as either direction: case 3 has all four facts unknown and asserts the summary is
///    empty rather than carrying a negation.
///
/// What this does not do: it does not prove the engine SENDS a source and a time - the row's named gap stays
/// that the engine may not send them, and this file proves the naming wherever they arrive.
Map<String, dynamic> attr(
  String key,
  String state,
  String value, {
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
      'confidence': 'CONFIRMED',
    };

void main() {
  final now = DateTime.utc(2026, 12, 14);
  final newest = now.subtract(const Duration(days: 1)).millisecondsSinceEpoch;
  final oldest = now.subtract(const Duration(days: 3)).millisecondsSinceEpoch;

  test('row 50.19: every part of a complete summary names its own attribute, source and time', () {
    final s = buildCapabilitySummary({
      'attributes': [
        attr('color', 'SUPPORTED', 'Color', verifiedAt: newest),
        attr('paper', 'SUPPORTED', 'A4', verifiedAt: oldest),
        attr('trays', 'SUPPORTED', 'AUTO,tray-1', verifiedAt: newest),
        attr('duplex', 'SUPPORTED', 'DUPLEX', verifiedAt: newest),
      ],
    }, now: now);

    expect(s.parts.length, 4, reason: 'a complete summary has one part per confirmed fact');
    for (final p in s.parts) {
      expect(p.attributeId, isNotEmpty, reason: 'a part that names no attribute cannot be traced');
      expect(p.source, isNotNull, reason: 'part ${p.key} carries no source');
      expect(p.verifiedAt, isNotNull, reason: 'part ${p.key} carries no verification time');
      expect(p.traceable, isTrue, reason: 'part ${p.key} is not traceable');
    }
    // The summary's own time is the oldest verification it rests on: a sentence is no fresher than its
    // stalest part.
    expect(s.verifiedAt, DateTime.fromMillisecondsSinceEpoch(oldest, isUtc: true));
    expect(s.stale, isFalse);
  });

  test('row 50.19: one part without a source is that part\'s failure, not the summary\'s pass', () {
    final s = buildCapabilitySummary({
      'attributes': [
        attr('color', 'SUPPORTED', 'Color', verifiedAt: newest),
        attr('paper', 'SUPPORTED', 'A4', source: '', verifiedAt: oldest),
      ],
    }, now: now);

    final byKey = {for (final p in s.parts) p.key: p};
    expect(byKey['color']!.traceable, isTrue);
    expect(byKey['paper']!.traceable, isFalse, reason: 'no source means the phrase cannot be traced');
  });

  test('row 50.19: an Unknown property appears as neither supported nor unsupported', () {
    final s = buildCapabilitySummary({
      'attributes': [
        attr('color', 'UNKNOWN', ''),
        attr('paper', 'UNKNOWN', 'A4'),
        attr('trays', 'UNKNOWN', ''),
        attr('duplex', 'UNKNOWN', ''),
      ],
    }, now: now);

    expect(s.parts, isEmpty, reason: 'an unknown attribute is not a phrase in either direction');
    expect(s.isEmpty, isTrue);
    expect(summarySentence('en', s), '');
    expect(s.verifiedAt, isNull, reason: 'nothing was verified, so no time is claimed');
  });
}
