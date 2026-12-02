import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_readiness.dart';

void main() {
  final ready = PrintSetupVm.fromMap({'canSubmit': true});
  final notReady = PrintSetupVm.fromMap({'canSubmit': false});

  test('no blockers when printer selected and capability ready', () {
    expect(PrintReadiness.blockers(hasPrinter: true, setup: ready), isEmpty);
  });

  test('reports missing printer and capability separately', () {
    final b = PrintReadiness.blockers(hasPrinter: false, setup: notReady);
    expect(b, contains(ReadinessBlocker.noPrinter));
    expect(b, contains(ReadinessBlocker.capabilityNotReady));
  });

  test('a picked document with no page count explains itself', () {
    final unknownCount = PrintSetupVm.fromMap({
      'canSubmit': false,
      'fileName': 'invoice.pdf',
      'pageCount': 0,
    });
    final b = PrintReadiness.blockers(hasPrinter: true, setup: unknownCount);
    expect(b, contains(ReadinessBlocker.pageCountUnknown));
  });

  test('a ready setup never reports the page-count blocker', () {
    final b = PrintReadiness.blockers(
      hasPrinter: true,
      setup: PrintSetupVm.fromMap({'canSubmit': true, 'fileName': 'a.pdf'}),
    );
    expect(b, isEmpty);
  });

  test('optionLabel falls back to id', () {
    const options = [OptionItemVm(id: 'MONO', label: 'أبيض وأسود')];
    expect(PrintReadiness.optionLabel(options, 'MONO'), 'أبيض وأسود');
    expect(PrintReadiness.optionLabel(options, 'COLOR'), 'COLOR');
  });

  test('auth failure detection', () {
    expect(PrintReadiness.looksLikeAuthFailure('Endpoint responded with HTTP status 401.'), isTrue);
    expect(
        PrintReadiness.looksLikeAuthFailure(
            'Printer requires a username and password (HTTP 401). Save credentials for this printer.'),
        isTrue);
    expect(PrintReadiness.looksLikeAuthFailure('Connection timed out'), isFalse);
  });
}
