import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/tls_pin_status.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/secure_print_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_strings.dart';

/// The assertions this file exists for:
///  1. The Print-Job refusal is its own step. It is never folded into the generic
///     submit failure (which tells the user the job may have printed) and never
///     borrows the secure-print wording.
///  2. It always has words on screen, in both languages, and those words say the
///     document was not sent.

TlsPinStatusVm _status({String presented = 'AA:BB', String pinned = ''}) =>
    TlsPinStatusVm(
      state:
          presented.isEmpty ? TlsPinState.pinnedNotSeen : TlsPinState.notPinned,
      host: '10.0.0.5',
      port: 631,
      pinnedFingerprint: pinned,
      presentedFingerprint: presented,
    );

void main() {
  group('the Print-Job refusal is its own code', () {
    test('the gate code is recognised', () {
      expect(kPrintTrustRequiredCodes, contains('TLS_PIN_REQUIRED_FOR_PRINT'));
    });

    test('it is not in the secure-print refusal set', () {
      // Otherwise a plain print shows the secure-print sentence, which talks
      // about a PIN the user never set.
      expect(kSecurePrintRefusalCodes, isNot(contains(kTlsPinRequiredForPrint)));
    });

    test('unrelated answers are left alone', () {
      expect(printTrustStepFor(null, statusRead: true, status: _status()),
          PrintTrustStep.notRequired);
      expect(
          printTrustStepFor('OUTCOME_UNCERTAIN',
              statusRead: true, status: _status()),
          PrintTrustStep.notRequired);
    });
  });

  group('what the refusal renders', () {
    test('a recorded fingerprint is shown and trusted from the same screen', () {
      expect(
          printTrustStepFor(kTlsPinRequiredForPrint,
              statusRead: true, status: _status()),
          PrintTrustStep.showFingerprint);
    });

    test('a failed status read is its own case, not an untrusted certificate',
        () {
      expect(
          printTrustStepFor(kTlsPinRequiredForPrint,
              statusRead: false, status: null),
          PrintTrustStep.couldNotRead);
      expect(
          printTrustStepFor(kTlsPinRequiredForPrint,
              statusRead: true, status: null),
          PrintTrustStep.couldNotRead);
    });

    test('a refusal with nothing recorded falls through, never an empty box',
        () {
      // The engine probes as part of the refusal, so this should be rare - but
      // it must never render as a blank space under the sentence.
      expect(
          printTrustStepFor(kTlsPinRequiredForPrint,
              statusRead: true, status: _status(presented: '')),
          PrintTrustStep.couldNotRead);
    });
  });

  group('the words', () {
    test('both cases have words in both languages', () {
      for (final key in ['printNeedsTrust', 'printNoFingerprint']) {
        for (final lang in ['ar', 'en']) {
          expect(tlsPinText(lang, key).trim(), isNotEmpty,
              reason: '$key/$lang');
        }
      }
    });

    test('they say nothing was sent and never claim a failure', () {
      for (final key in ['printNeedsTrust', 'printNoFingerprint']) {
        final en = tlsPinText('en', key).toLowerCase();
        expect(en, contains('not been trusted'), reason: key);
        expect(en, contains('not sent'), reason: key);
        // A refusal that provably sent nothing must not borrow the failure or
        // the may-have-printed vocabulary.
        expect(en, isNot(contains('failed')), reason: key);
        expect(en, isNot(contains('may have printed')), reason: key);
      }
    });
  });
}
