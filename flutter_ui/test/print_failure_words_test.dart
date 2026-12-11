// 51.71 / 51.69 / 51.70 / 19.18: one witness per family of failed submit, driven the way the screen drives
// it - a response map or a thrown PlatformException in, the sentence the person reads out. The last test is
// the one that matters most: it fails if the screen goes back to keeping its own list, which is how a code
// with no list entry became "the job may have printed".
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

void main() {
  test('an app refusal reaches the screen with its own sentence, not a print claim', () {
    final words = printFailureWords('en', <String, dynamic>{
      'error': 'NO_PROTOCOL_KNOWN',
      'message': 'لم تُعرف طريقة اتصال تعمل مع هذه الطابعة.',
    });
    expect(words.text, contains('No working connection method'));
    expect(words.mayHavePrinted, isFalse);
    expect(words.needsPrinterAck, isFalse);
  });

  test('an Office refusal arriving as a response is worded, not called unconfirmed', () {
    final words = printFailureWords('en', <String, dynamic>{
      'error': 'flutter_bridge_error',
      'noteKey': 'OFFICE_NOTE_NO_EXTRACTOR',
      'message': 'host sentence',
    });
    expect(words.mayHavePrinted, isFalse);
    expect(words.text, isNot(undoHoldText('en', 'submitUnconfirmed')));
    expect(words.text.length, greaterThan('Nothing was sent to the printer. '.length));
  });

  test('the document-identity refusal says the job did not print', () {
    final words = printFailureWords('en', <String, dynamic>{
      'error': 'DOCUMENT_PAGES_MISSING',
      'params': <String, String>{'found': '3', 'expected': '5'},
    });
    // The numbers go in as isolated runs (U+2068 ... U+2069) so an Arabic line keeps them on the right side,
    // which is why the plain literal "3 of 5 pages" never appears in this sentence. Assert the structure
    // instead, and assert the two numbers are separate runs, so this cannot pass by accident in either
    // direction: not with the numbers fused into the surrounding text, and not with the sentence reworded.
    expect(words.text, contains('\u20683\u2069 of \u20685\u2069 pages were rendered.'));
    expect(
      RegExp(r'\u2068\d+\u2069').allMatches(words.text).map((m) => m.group(0)).toList(),
      <String>['\u20683\u2069', '\u20685\u2069'],
    );
    expect(words.text, contains('did not print'));
    expect(words.text, isNot(contains('3 of 5 pages')));
    expect(words.mayHavePrinted, isFalse);
  });

  test('a document-identity warning keeps its own sentence and does not claim nothing was sent', () {
    final words = printFailureWords('en', <String, dynamic>{'error': 'DOCUMENT_NOT_CHECKED'});
    expect(words.text, contains('could not tell which pages'));
    expect(words.text, isNot(contains('Nothing was sent')));
    expect(words.mayHavePrinted, isTrue);
  });

  test('a document that never became bytes says nothing was sent, under its own code', () {
    final words = printFailureWords('en', <String, dynamic>{
      'error': 'DOCUMENT_UNREADABLE_BEFORE_SEND',
    });
    expect(words.text, contains('Nothing was sent to the printer'));
    expect(words.text, contains('could not read the document'));
    expect(words.mayHavePrinted, isFalse);
  });

  test('the same refusal as a thrown PlatformException gets the same words', () {
    final words = printFailureWords(
      'ar',
      PlatformException(code: 'flutter_bridge_error', message: 'DOCUMENT_PAGES_MISSING'),
    );
    expect(words.text, contains('لم تُطبع هذه المهمة'));
    expect(words.mayHavePrinted, isFalse);
  });

  test('a code this build does not know says it may have printed and does not guess why', () {
    final words = printFailureWords('en', <String, dynamic>{'error': 'SOMETHING_NEW'});
    expect(words.text, undoHoldText('en', 'submitUnconfirmed'));
    expect(words.mayHavePrinted, isTrue);
    expect(words.needsPrinterAck, isTrue);
  });

  test('every not-sent code has a sentence of its own in both languages', () {
    for (final code in notSentCodes) {
      for (final lang in <String>['en', 'ar']) {
        final text = notSentText(lang, code);
        final prefix = lang == 'en'
            ? 'Nothing was sent to the printer. '
            : 'لم يُرسل شيء إلى الطابعة. ';
        expect(text, startsWith(prefix), reason: code);
        expect(text.trim(), isNot(prefix.trim()), reason: '$code has a prefix and no sentence ($lang)');
      }
    }
  });

  test('the screen has no list of its own: it asks this file', () {
    final src = File('lib/src/screens/print_confirm_screen.dart').readAsStringSync();
    expect(src, contains('printFailureWords('));
    expect(src.contains('notSentCodeOf('), isFalse,
        reason: 'the screen is keeping a not-sent list again; it shadows printFailureWords');
    expect(src.contains('printRefusalCodeOf('), isFalse,
        reason: 'the screen is keeping a refusal list again; it shadows printFailureWords');
  });

  // 51.69: the condition is not that a string appears - it is that this code never reaches the generic line.
  // A test that only looked for a sentence would pass on the old code whenever the sentence happened to be
  // the fallback itself, and the old code said "may have printed" about a plan the host never sent.
  test('a plan refused before sending does not claim the job may have printed', () {
    final words = printFailureWords('en', <String, dynamic>{
      'submitted': false,
      'error': 'PRINT_SETTINGS_INCOMPATIBLE',
      'message': 'PLAN_INCOMPATIBLE: DUPLEX_UNSUPPORTED: the printer cannot print two-sided',
      'review': <String, dynamic>{
        'refusal': <String, dynamic>{
          'reason': 'PLAN_INCOMPATIBLE',
          'params': <String, String>{
            'findingCount': '1',
            'finding0Code': 'DUPLEX_UNSUPPORTED',
          },
        },
      },
    });
    expect(words.mayHavePrinted, isFalse, reason: 'nothing left the app for a refused plan');
    expect(words.needsPrinterAck, isFalse);
    expect(words.text, isNot(undoHoldText('en', 'submitUnconfirmed')));
    expect(words.text, startsWith('Nothing was sent to the printer'));
    expect(words.text, contains('cannot be printed'));
    expect(words.text, contains('DUPLEX_UNSUPPORTED'));
    expect(words.text, isNot(contains('PLAN_INCOMPATIBLE:')));
  });

  test('the same refusal is worded in Arabic from the same key', () {
    final words = printFailureWords('ar', <String, dynamic>{
      'error': 'PRINT_SETTINGS_INCOMPATIBLE',
      'review': <String, dynamic>{
        'refusal': <String, dynamic>{
          'reason': 'PLAN_INCOMPATIBLE',
          'params': <String, String>{'findingCount': '1', 'finding0Code': 'DUPLEX_UNSUPPORTED'},
        },
      },
    });
    expect(words.mayHavePrinted, isFalse);
    expect(words.text, contains('لا يمكن طباعة هذه الخطة'));
    expect(words.text, contains('DUPLEX_UNSUPPORTED'));
  });
}
