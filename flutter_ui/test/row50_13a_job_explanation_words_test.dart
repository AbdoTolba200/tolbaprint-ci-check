import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_explanation_words.dart';

/// Row 50.13.a, the card half: two cancels must not read alike, and a job with no key must read exactly as it
/// did before the key existed.
///
/// The cases, in the order the row cares about them:
///  1. keyed, English UI: the warning, with the byte count, and not the Arabic one;
///  2. keyed, Arabic UI: the Arabic warning, and not the English one;
///  3. unkeyed: the host's sentence, unchanged, character for character - the case that catches a card that
///     quietly reformats every other job while the new one is being added.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Map<String, dynamic> row({String key = '', String params = '', String explanation = 'أُلغيت المهمة أثناء الإرسال.'}) =>
      <String, dynamic>{
        'id': 'job-1',
        'traceId': 'trace-1',
        'documentName': 'letter.pdf',
        'printerName': 'Office HP',
        'status': 'canceled',
        'protocol': 'RAW',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 1,
        'progress': null,
        'explanation': explanation,
        'failureReason': '',
        'explanationKey': key,
        'explanationParams': params,
      };

  test('51.x: a cancel after data is a warning with the count, in the screen language', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));
    final job = JobVm.fromMap(row(key: 'CANCELED_AFTER_DATA', params: '{"bytes":"16384"}'));

    final english = jobExplanationText(en, job);
    expect(english.contains('16384'), isTrue, reason: 'the count is the fact that makes the line useful: $english');
    expect(english.toLowerCase().contains('cancelled'), isTrue, reason: english);
    expect(english.contains('طُبعت'), isFalse, reason: 'an English screen drew the Arabic warning: $english');

    final arabic = jobExplanationText(ar, job);
    expect(arabic.contains('16384'), isTrue, reason: arabic);
    expect(arabic.contains('طُبعت'), isTrue, reason: 'the Arabic warning must say the pages may have printed: $arabic');
    expect(arabic.contains('cancelled'), isFalse, reason: 'an Arabic screen drew the English warning: $arabic');
  });

  test('51.x: a job with no key keeps the host sentence, character for character', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final job = JobVm.fromMap(row());
    expect(jobExplanationText(en, job), 'أُلغيت المهمة أثناء الإرسال.');
    expect(job.explanationKey, '');
  });

  test('51.x: a job message key and its values reach the row, and an absent one is no key', () {
    final none = JobVm.fromMap(row());
    expect(none.messageKey, '');
    expect(none.messageParams, isEmpty);

    final keyed = JobVm.fromMap(<String, dynamic>{
      ...row(),
      'messageKey': 'IPP_REPORTING_STOPPED',
      'messageParams': '{"at":"12:04"}',
    });
    expect(keyed.messageKey, 'IPP_REPORTING_STOPPED');
    expect(keyed.messageParams['at'], '12:04');
    // The plumbing only: the screen that words these three lines is the interface lane's, and this test does not
    // reach into it. What it holds is that the value gets here at all.
    expect(keyed.explanation, 'أُلغيت المهمة أثناء الإرسال.');
  });

  test('51.x: an unknown key is not shown as a key, and falls back to the host sentence', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final job = JobVm.fromMap(row(key: 'SOME_FUTURE_KEY', params: '{}'));
    final text = jobExplanationText(en, job);
    expect(text.contains('SOME_FUTURE_KEY'), isFalse, reason: text);
    expect(text, 'أُلغيت المهمة أثناء الإرسال.');
  });
}
