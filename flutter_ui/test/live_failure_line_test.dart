import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_readiness.dart';

/// A failed job's line is a sentence, never the transport's dump.
///
/// The screen used to fall through to the raw reason, which on the IPP path is
/// "IPP Print-Job failed: <reason> [class=..., http=..., ipp=...]": machine text on
/// an Arabic screen for exactly the failures the six-fragment table does not name.
/// The last resort is now the neutral sentence the empty case already used.
void main() {
  final ar = AppLocalizationsAr();

  test('an unrecognised send failure gets the neutral sentence, not the machine text',
      () {
    const raw =
        'IPP Print-Job failed: rejected [class=client-error, http=400, ipp=1023:bad-request, outcome=failed]';
    expect(PrintReadiness.failureLine(raw, ''), LiveFailureLine.unexpected);
    expect(PrintReadiness.failureLineText(ar, raw, ''), ar.liveErrUnexpected);
  });

  test('a named cause keeps its own sentence', () {
    const raw = 'paper jam in tray 1';
    expect(PrintReadiness.failureLine(raw, ''), LiveFailureLine.paperJam);
    expect(PrintReadiness.failureLineText(ar, raw, ''), ar.liveErrPaperJam);
  });

  test('a timeout stays in the transport words', () {
    const raw = 'SocketTimeoutException: Read timed out';
    expect(PrintReadiness.failureLine(raw, ''), LiveFailureLine.transportWords);
    expect(PrintReadiness.failureLineText(ar, raw, ''), raw);
  });
}
