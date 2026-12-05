import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// The Printers list and the printer's details header describe the same saved
/// printer from the same stored fields. These tests pin the one case where they
/// drifted: a printer with no confirmed state read "Needs attention" in the
/// list while the details header showed it "Online".
void main() {
  final l10n = AppLocalizationsEn();

  test(
    'an unconfirmed state reads the same in the list and in the details header',
    () {
      for (final raw in <String>[
        '',
        'unknown',
        'UNKNOWN',
        'NOT_REPORTED',
        ' ',
      ]) {
        final list = printerReadinessLabel(l10n, raw);
        final details = printerOnlineLabelFor(false, raw);
        expect(list, l10n.liveStatusUnknown, reason: 'list row for "$raw"');
        expect(
          details,
          l10n.liveStatusUnknown,
          reason: 'details header for "$raw"',
        );
        expect(
          list,
          isNot(l10n.pcStatusNeedsAttention),
          reason: 'list row for "$raw" is not a fault',
        );
        expect(
          details,
          isNot('Online'),
          reason: 'details header for "$raw" claims no connection',
        );
      }
    },
  );

  test('a confirmed state keeps its own word on both surfaces', () {
    expect(printerReadinessLabel(l10n, 'ONLINE'), l10n.pcStatusReady);
    expect(printerOnlineLabelFor(false, 'ONLINE'), 'Online');
    expect(printerReadinessLabel(l10n, 'READY'), l10n.pcStatusReady);
    expect(printerReadinessLabel(l10n, 'OFFLINE'), l10n.pcStatusUnavailable);
    expect(printerOnlineLabelFor(false, 'OFFLINE'), 'Offline');
    expect(printerReadinessLabel(l10n, 'ERROR'), l10n.pcStatusNeedsAttention);
    expect(printerOnlineLabelFor(false, 'BUSY'), 'Busy');
  });

  test('the Arabic unknown word is the same on both surfaces', () {
    expect(printerOnlineLabelFor(true, 'unknown'), 'حالة غير معروفة');
    expect(printerOnlineLabelFor(true, 'ONLINE'), 'متصل');
  });
}
