import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

/// The assertion this file exists for: the Print button must not claim the
/// document was sent while the submit is still in flight. The engine probes the
/// printer before it can answer, and a refused Print-Job never sends anything,
/// so "Sending..." is false for however long the probe takes.

void main() {
  test('the in-flight label says what is happening, not what was done', () {
    for (final lang in ['ar', 'en']) {
      expect(pfs(lang, 'confirmTalkingToPrinter').trim(), isNotEmpty,
          reason: lang);
    }

    final en = pfs('en', 'confirmTalkingToPrinter').toLowerCase();
    expect(en, contains('printer'));
    expect(en, isNot(contains('sending')));
    expect(en, isNot(contains('sent')));

    // Same rule in Arabic: no claim that anything was sent.
    final ar = pfs('ar', 'confirmTalkingToPrinter');
    expect(ar, isNot(contains('إرسال')));
  });
}
