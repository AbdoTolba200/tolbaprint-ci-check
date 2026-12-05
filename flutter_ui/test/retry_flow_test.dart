import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/retry_flow.dart';

void main() {
  group('RetryOutcome.fromMap', () {
    test('ok true / ok false / absent keeps historical semantics', () {
      expect(RetryOutcome.fromMap({'ok': true}).ok, isTrue);
      expect(RetryOutcome.fromMap({'ok': false}).ok, isFalse);
      expect(RetryOutcome.fromMap({'job': {}}).ok, isTrue);
      expect(RetryOutcome.fromMap(null).ok, isTrue);
    });

    test('INTERRUPTED_SEND_DECISION_REQUIRED carries the key and is not ok', () {
      final o = RetryOutcome.fromMap({
        'ok': false,
        'error': kInterruptedSendDecisionRequired,
        'submissionKey': 'IPP|p1|k',
      });
      expect(o.ok, isFalse);
      expect(o.interruptedSubmissionKey, 'IPP|p1|k');
    });

    test('decision required without a key is a plain failure', () {
      final o = RetryOutcome.fromMap({'ok': false, 'error': kInterruptedSendDecisionRequired});
      expect(o.ok, isFalse);
      expect(o.interruptedSubmissionKey, isNull);
    });
  });

  group('runRetryFlow', () {
    const interrupted = RetryOutcome(ok: false, interruptedSubmissionKey: 'k1');
    const sent = RetryOutcome(ok: true);
    const failed = RetryOutcome(ok: false);

    test('plain success never opens the dialog', () async {
      var asked = 0;
      final end = await runRetryFlow(
        attempt: () async => sent,
        resolveResendAll: (_) async => true,
        askUser: () async {
          asked++;
          return null;
        },
      );
      expect(end, RetryEnd.sent);
      expect(asked, 0);
    });

    test('plain failure never opens the dialog', () async {
      var asked = 0;
      final end = await runRetryFlow(
        attempt: () async => failed,
        resolveResendAll: (_) async => true,
        askUser: () async {
          asked++;
          return null;
        },
      );
      expect(end, RetryEnd.failed);
      expect(asked, 0);
    });

    test('decision required: declining sends nothing and resolves nothing', () async {
      var attempts = 0;
      var resolved = 0;
      final end = await runRetryFlow(
        attempt: () async {
          attempts++;
          return interrupted;
        },
        resolveResendAll: (_) async {
          resolved++;
          return true;
        },
        askUser: () async => null,
      );
      expect(end, RetryEnd.declined);
      expect(attempts, 1);
      expect(resolved, 0);
    });

    test('decision required: resend all resolves the original key then retries once', () async {
      final outcomes = [interrupted, sent];
      String? resolvedKey;
      var attempts = 0;
      final end = await runRetryFlow(
        attempt: () async => outcomes[attempts++],
        resolveResendAll: (k) async {
          resolvedKey = k;
          return true;
        },
        askUser: () async => const InterruptedChoice(InterruptedChoiceKind.resendAll),
      );
      expect(end, RetryEnd.sent);
      expect(resolvedKey, 'k1');
      expect(attempts, 2);
    });

    test('a second refusal is reported as failure, never looped', () async {
      var attempts = 0;
      final end = await runRetryFlow(
        attempt: () async {
          attempts++;
          return interrupted;
        },
        resolveResendAll: (_) async => true,
        askUser: () async => const InterruptedChoice(InterruptedChoiceKind.resendAll),
      );
      expect(end, RetryEnd.failed);
      expect(attempts, 2);
    });

    test('engine refusing to record the choice means no second attempt', () async {
      var attempts = 0;
      final end = await runRetryFlow(
        attempt: () async {
          attempts++;
          return interrupted;
        },
        resolveResendAll: (_) async => false,
        askUser: () async => const InterruptedChoice(InterruptedChoiceKind.resendAll),
      );
      expect(end, RetryEnd.failed);
      expect(attempts, 1);
    });

    test('continue-from-page is not honoured by a retry (full replay only)', () async {
      var attempts = 0;
      final end = await runRetryFlow(
        attempt: () async {
          attempts++;
          return interrupted;
        },
        resolveResendAll: (_) async => true,
        askUser: () async => const InterruptedChoice(InterruptedChoiceKind.continueFromPage, page: 4),
      );
      expect(end, RetryEnd.declined);
      expect(attempts, 1);
    });
  });
}
