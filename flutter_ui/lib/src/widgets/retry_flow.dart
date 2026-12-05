import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import 'interrupted_send_dialog.dart';

/// How a retry attempt ended, as far as the user needs to know.
enum RetryEnd { sent, failed, declined }

/// Pure retry flow (no widgets, so it is unit-testable).
///
/// 1. Try the retry. The engine refuses with INTERRUPTED_SEND_DECISION_REQUIRED when the
///    original send may already have printed. Nothing is sent in that case.
/// 2. Ask the user with the existing interrupted-send dialog ([askUser] returns null when
///    the user chooses to do nothing).
/// 3. Only an explicit "send the whole document again" re-arms the original send and retries once.
///
/// Continue-from-page is not offered here: a retry replays the cached document in full, and the
/// dialog says so when [askUser] is called with canContinue false.
Future<RetryEnd> runRetryFlow({
  required Future<RetryOutcome> Function() attempt,
  required Future<bool> Function(String submissionKey) resolveResendAll,
  required Future<InterruptedChoice?> Function() askUser,
}) async {
  final first = await attempt();
  final key = first.interruptedSubmissionKey;
  if (key == null) return first.ok ? RetryEnd.sent : RetryEnd.failed;

  final choice = await askUser();
  if (choice == null) return RetryEnd.declined;
  if (choice.kind != InterruptedChoiceKind.resendAll) return RetryEnd.declined;

  if (!await resolveResendAll(key)) return RetryEnd.failed;
  final second = await attempt();
  // A second refusal is a failure to report, never a loop.
  return second.ok && second.interruptedSubmissionKey == null ? RetryEnd.sent : RetryEnd.failed;
}

/// Widget-bound retry used by the jobs list and the live job screen.
Future<RetryEnd> retryJobWithChoice(
  BuildContext context,
  TolbaBridge bridge,
  String jobId,
) async {
  // Tells the engine the choice dialog exists, which switches off the legacy "press twice" path.
  await bridge.setInterruptedSendDialogAvailable(true);
  return runRetryFlow(
    attempt: () => bridge
        .retryJobOutcome(jobId)
        .timeout(const Duration(seconds: 20), onTimeout: () => const RetryOutcome(ok: false)),
    resolveResendAll: (key) => bridge.resolveInterruptedSend(submissionKey: key, choice: 'resendAll'),
    askUser: () async {
      if (!context.mounted) return null;
      return showInterruptedSendDialog(context, canContinue: false);
    },
  );
}
