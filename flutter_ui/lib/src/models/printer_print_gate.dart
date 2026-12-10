import 'app_models.dart';

/// Whether a printer the app can see may be sent a job right now (row 50.99).
///
/// One rule for every door that starts a print, so the card's button, the confirm screen's button and the controller's
/// own submit cannot disagree. The rule reads both halves the host reports:
///  - the connection state, which says whether the printer answers at all;
///  - the readiness state, which says whether it will print.
/// A printer can be ONLINE and still refuse - ERROR, FAILED, a jam, a stopped state - and a door that goes live on the
/// connection half alone accepts a press the device was never going to honour.
///
/// Silence is not a refusal: a printer that reported nothing about readiness is allowed, because that is the state
/// every door has always accepted and this row is about the opposite case.
enum PrinterPrintGate {
  /// The printer answers and did not name a blocking state.
  allowed,

  /// The printer does not answer at all.
  offline,

  /// The printer answers and says it will not print.
  notReady,
}

/// Words a readiness state uses when the printer is answering but will not print. Both languages, because the host
/// forwards the printer's own status summary and does not always translate it.
const List<String> printerBlockedReadinessWords = [
  'error',
  'fail',
  'jam',
  'stop',
  'paused',
  'offline',
  'unreachable',
  'خطأ',
  'فشل',
  'عطل',
  'انحشار',
  'متوقف',
];

PrinterPrintGate printerPrintGate(PrinterSummaryVm printer) {
  final online = printer.onlineState.toUpperCase();
  final readiness = printer.readinessState.toLowerCase();
  if (online.contains('OFFLINE') || online.contains('UNREACHABLE')) {
    return PrinterPrintGate.offline;
  }
  // Only a printer that said it is reachable can be printed to. Anything else - UNKNOWN, an empty state, a state this
  // app does not know - is the printer not having reported, which is a refusal here and has always been one.
  if (online != 'ONLINE' && online != 'READY') {
    return PrinterPrintGate.notReady;
  }
  if (printerBlockedReadinessWords.any(readiness.contains)) {
    return PrinterPrintGate.notReady;
  }
  return PrinterPrintGate.allowed;
}
