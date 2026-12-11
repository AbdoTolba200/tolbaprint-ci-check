// Row 19.18: every refusal the Office engine can produce finds its sentence in both languages, and the
// list of them is counted from the code rather than written here.
//
// The row's second half is the part that gets forgotten. A refusal crosses the bridge as a code with the
// file extension glued on (NO_TEXT_IN_DOCX), while BridgeErrors declares the bare family (NO_TEXT_IN) -
// so a sentence keyed on the declared constant would never fire, and the one keyed on the extended form
// would need a hand list of every extension the app can open. Neither is how this works: the sentence is
// keyed on the note key the plan sends beside the code, the extension travels as a value, and one
// sentence serves every format. This file is what keeps that true when a fifth refusal is added.
//
// Everything below is read out of the Kotlin source. A hand-written list is how a seventh code ships
// silently, which is why the same shape was used for the extract failure codes.
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart' as vocab;
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';

String _readSource(String relative) {
  for (final prefix in const ['../', '']) {
    final f = File('$prefix$relative');
    if (f.existsSync()) return f.readAsStringSync();
  }
  fail('$relative was not found from ${Directory.current.path}; this ratchet cannot read the code, '
      'so it cannot guard anything');
}

final _planPath = 'app/src/main/java/com/mtolba/printerhubpro/printing/OfficePrintPlan.kt';
final _errorsPath = 'app/src/main/java/com/mtolba/printerhubpro/flutter/BridgeErrors.kt';

/// Every place the plan builds a refusal, as the source text that follows it. The two `data class
/// Refused(` declarations are the shape, not a site, so they are not counted.
/// The slice stops at the next site on purpose. A fixed window would run into the refusal that follows
/// and read its key as this one's, which is how a keyless refusal would pass this test - the first
/// version of this file did exactly that until the removal proof showed it.
List<String> _refusalSites(String plan) {
  final marks = <int>[];
  for (final marker in const ['Route.Refused(', 'Plan.Refused(']) {
    var from = 0;
    while (true) {
      final i = plan.indexOf(marker, from);
      if (i < 0) break;
      marks.add(i);
      from = i + marker.length;
    }
  }
  marks.sort();
  return [
    for (var i = 0; i < marks.length; i++)
      plan.substring(marks[i], i + 1 < marks.length ? marks[i + 1] : plan.length),
  ];
}

/// The four codes the plan builds by gluing the extension on, as declared in the source.
Set<String> _extendedPrefixes(String plan) => RegExp(r'"([A-Z][A-Z0-9_]*_)"\s*\+')
    .allMatches(plan)
    .map((m) => m.group(1)!)
    .toSet();

void main() {
  late String plan;
  late String errors;
  setUpAll(() {
    plan = _readSource(_planPath);
    errors = _readSource(_errorsPath);
  });

  group('the plan, read from its source', () {
    test('the refusal sites were actually found', () {
      final sites = _refusalSites(plan);
      expect(sites.length, greaterThanOrEqualTo(4),
          reason: 'only ${sites.length} refusal sites were read, which means the parse is wrong');
    });

    test('every refusal the plan builds carries a note key', () {
      final keyless = <String>[];
      for (final site in _refusalSites(plan)) {
        // A site either names its key or forwards the one it was given; either way the key travels.
        final names = site.contains('noteKey = "OFFICE_NOTE_');
        final forwards = site.contains('decided.noteKey');
        if (!names && !forwards) keyless.add(site.split('\n').first.trim());
      }
      expect(keyless, isEmpty,
          reason: 'these refusals cross the bridge with no key, so no screen can word them: $keyless');
    });

    test('every note key the plan sends is one this table words, in both languages', () {
      final keys = RegExp(r'noteKey\s*=\s*"(OFFICE_NOTE_[A-Z0-9_]+)"')
          .allMatches(plan)
          .map((m) => m.group(1)!)
          .toSet();
      expect(keys.length, greaterThanOrEqualTo(4), reason: 'only ${keys.length} refusal keys were read');
      final missing = <String>[];
      final broken = <String>[];
      for (final key in keys) {
        if (!OfficeNoteText.keys.contains(key)) missing.add(key);
        for (final locale in const ['ar', 'en']) {
          final sentence = OfficeNoteText.forNote(locale, key, {'ext': 'DOCX'});
          if (sentence == null || sentence.trim().isEmpty) {
            broken.add('$key ($locale): no sentence');
          } else if (sentence.contains('{')) {
            broken.add('$key ($locale): placeholder left unfilled in "$sentence"');
          }
        }
      }
      expect(missing, isEmpty, reason: 'the host sends keys this table does not word: $missing');
      expect(broken, isEmpty, reason: broken.join('; '));
    });

    test('no note key carries a file extension', () {
      // The extension is a value, not part of the key: a key with the format glued on would need one
      // sentence per format, and the fifth format would ship without one.
      final extended = RegExp(r'noteKey\s*=\s*"(OFFICE_NOTE_[A-Z0-9_]+)"')
          .allMatches(plan)
          .map((m) => m.group(1)!)
          .where((k) => RegExp(r'_(DOC|DOCX|DOCM|DOTX|XLS|XLSX|XLSM|PPT|PPTX|PPTM|ODT|ODS|ODP|EPUB|RTF)$')
              .hasMatch(k))
          .toList();
      expect(extended, isEmpty, reason: 'these keys carry the format: $extended');
    });

    test('every key this table words is a key the plan can send', () {
      // The other direction: a sentence for a case the host never sends is dead copy that reads as
      // coverage. The plan's literals are the authority on what can be sent.
      final dead = <String>[];
      for (final key in OfficeNoteText.keys) {
        if (!plan.contains('"$key"')) dead.add(key);
      }
      expect(dead, isEmpty, reason: 'these keys are worded but never sent: $dead');
    });
  });

  group('the crossing shape the host really sends', () {
    test('the four extended codes are the four bare families BridgeErrors declares', () {
      final prefixes = _extendedPrefixes(plan);
      expect(prefixes.length, 4,
          reason: 'expected the four refusals that glue an extension on, read $prefixes');
      // A bare family is the extended code with its last segment cut, which is exactly what
      // OfficeRefused does (reason.substringBeforeLast('_')) before the code crosses the bridge.
      for (final extended in prefixes) {
        final bare = extended.substring(0, extended.length - 1);
        expect(errors.contains('"$bare"'), isTrue,
            reason: 'BridgeErrors declares no $bare, but the plan builds ${extended}DOCX');
      }
    });

    test('a refusal worded from its key is the same sentence whatever the code says', () {
      // What crosses is the bare code and the key on the details. The sentence must come from the key:
      // it is the same in both shapes, and it is never the generic "one of the job settings" fallback.
      final cases = <String, String>{
        'NO_EXTRACTOR_FOR': 'OFFICE_NOTE_NO_EXTRACTOR',
        'POLICY_REFUSES_TEXT_ONLY': 'OFFICE_NOTE_POLICY_REFUSES_TEXT',
        'TEXT_ROUTE_NOT_APPROVED': 'OFFICE_NOTE_TEXT_NOT_APPROVED',
        'NO_TEXT_IN': 'OFFICE_NOTE_NO_TEXT',
      };
      for (final entry in cases.entries) {
        for (final locale in const ['ar', 'en']) {
          final params = <String, String>{'ext': 'DOCX', 'why': 'EMPTY_FILE'};
          final fromBareCode = officeRefusalTextFromError(
            locale,
            PlatformException(
              code: entry.key,
              message: 'ARABIC-HOST-SENTENCE',
              details: {'noteKey': entry.value, 'noteParams': params},
            ),
          );
          final expected = OfficeNoteText.forNote(locale, entry.value, params);
          expect(fromBareCode, expected, reason: '${entry.key} ($locale)');
          expect(fromBareCode, isNotNull);
          expect(fromBareCode!.contains('ARABIC-HOST-SENTENCE'), isFalse,
              reason: 'the host sentence reached the screen: ${entry.key} ($locale)');
          expect(fromBareCode, isNot(vocab.refusalFallback(locale)),
              reason: 'the refusal fell through to the generic sentence: ${entry.key} ($locale)');
        }
      }
    });
  });
}
