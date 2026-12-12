import '../navigation/app_destinations.dart';

/// One launch, as the host read it: what the door the user came through asked for.
///
/// The app has eight ways in - the icon, a shared file, an opened document, the scan shortcut, the
/// Quick Settings tile, the home-screen widget, the launcher shortcuts, the `tolbaprint://printer`
/// link and an NFC tag - and every one of them ends in the same print flow. The host reads the
/// intent, and this is the only shape the shell is asked to act on.
///
/// [printerId] is the id of a printer the host has already saved from a tag or a link. The host
/// saves it because a tag names a printer and does not describe one, and that save is the host's
/// (`NfcTagRow` keeps the tag's own facts and invents no capability). The shell only has to select
/// it and open the flow on it.
class LaunchRequestVm {
  const LaunchRequestVm({
    this.section,
    this.printLastDocument = false,
    this.printerId = '',
    this.quickPrintAnswer = '',
    this.quickPrintReason = '',
    this.quickPrintPrinterName = '',
    this.quickPrintCondition = '',
  });

  /// The section the door named, when it named one. Null means it named none the shell has, and a
  /// name the shell does not have opens nothing rather than a default screen.
  final AppSection? section;

  /// The launcher shortcut that says "print the last document". The flow opens on the document
  /// step and takes the same one-tap action the screen's own button takes, not a second copy of it.
  final bool printLastDocument;

  /// A printer the host saved for this launch (a tag or a link). Empty when the door named none.
  final String printerId;

  /// 51.61: what the quick-print door decided before opening the flow - PROCEED, DEFER or REFUSE. Empty for every
  /// other door. The host decided it from the tile's own answer, so the screen shows that decision and does not
  /// ask a second question of its own.
  final String quickPrintAnswer;

  /// The tile's reason name for that answer, and the printer it is about.
  final String quickPrintReason;
  final String quickPrintPrinterName;

  /// 50.53: the condition a refusal is about, when the printer told us - JAMMED, PAPER_EMPTY or ERROR. Empty when
  /// the refusal is about something else.
  final String quickPrintCondition;

  bool get asksForNothing =>
      section == null && !printLastDocument && printerId.isEmpty;

  factory LaunchRequestVm.fromMap(Map<dynamic, dynamic> m) => LaunchRequestVm(
        section: appSectionFromName(m['section']?.toString()),
        printLastDocument: m['printLastDocument'] == true,
        printerId: '${m['printerId'] ?? ''}'.trim(),
        quickPrintAnswer: '${m['quickPrintAnswer'] ?? ''}'.trim(),
        quickPrintReason: '${m['quickPrintReason'] ?? ''}'.trim(),
        quickPrintPrinterName: '${m['quickPrintPrinterName'] ?? ''}'.trim(),
        quickPrintCondition: '${m['quickPrintCondition'] ?? ''}'.trim(),
      );
}

/// 51.61: a launch that names a printer the shell has never read must not decide its landing on the
/// snapshot the shell bootstrapped with. The quick-print door resolves its printer from the host's own
/// store, so a printer saved since that snapshot is one the launch names and the shell cannot find -
/// landingSectionFor would then send the person to the document step with nothing selected and the
/// gate would have no printer to answer for.
///
/// True means: ask the host once, before the landing is decided.
bool launchNeedsPrinterRefresh({
  required String printerId,
  required bool printerKnown,
}) =>
    printerId.isNotEmpty && !printerKnown;

/// Where a launch lands. One rule, in one place, because eight doors landing eight different ways
/// is how one of them ends up on a screen the flow cannot continue from.
///
/// - A printer the host saved for this launch wins: the user tapped that printer's tag or link, so
///   the flow opens on it - at the printer step when a document is already loaded, at the document
///   step otherwise.
/// - "Print the last document" opens the document step and takes its last-document action there.
/// - Anything else lands on the section the door named.
///
/// [hasSource] is whether the app already holds a document, and [printerKnown] whether the shell
/// has read the printer the host saved. A printer it has not read yet still opens the flow: the
/// list catches up on the next tick, and landing nowhere would lose the launch.
AppSection? landingSectionFor({
  required LaunchRequestVm request,
  required bool hasSource,
  required bool printerKnown,
}) {
  if (request.printerId.isNotEmpty) {
    return hasSource && printerKnown
        ? AppSection.printSetup
        : AppSection.printSource;
  }
  if (request.printLastDocument) return AppSection.printSource;
  return request.section;
}
