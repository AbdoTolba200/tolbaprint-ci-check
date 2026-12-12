import 'app_models.dart';

/// Row 50.26: two printers can carry the same name, and the card showed only the name.
///
/// In an office or a university the names repeat, so a person choosing a printer had nothing to choose by: the job
/// succeeds on the wrong device and they walk to it. The card already draws a where-line under the name - the address
/// when the host reported one, the connection when that is all it knows - so this file turns the collision into words
/// beside that line, and nothing here renames anything: the row asks for a warning, not a rename.
///
/// The rule for every branch, including the mixed one: a blank is never allowed to look like a difference. If a
/// colliding printer reports no address and no connection, the line says so, because "one of them has no address" is
/// the fact - and a person who sees one address beside one blank would otherwise read the blank as another room.

/// Where a printer is, as the card says it: its address, else its connection, else nothing.
String printerWhereLabel(PrinterSummaryVm printer) {
  final ip = printer.ipAddress.trim();
  if (ip.isNotEmpty) return ip;
  final kind = printer.connectionKind.trim().toLowerCase();
  if (kind == 'usb') return 'USB';
  return '';
}

/// The other printers that carry the same name as [printer], ignoring case and surrounding spaces.
///
/// Compared on the name alone on purpose: the row's case is two devices a person cannot tell apart, and a second
/// printer with a different name is not that case however close its address is.
List<PrinterSummaryVm> printerNameTwins(PrinterSummaryVm printer, List<PrinterSummaryVm> all) {
  final name = printer.displayName.trim().toLowerCase();
  if (name.isEmpty) return const <PrinterSummaryVm>[];
  return all
      .where((p) => p.id != printer.id && p.displayName.trim().toLowerCase() == name)
      .toList(growable: false);
}

/// The collision line for [printer], or null when no other printer carries its name.
String? printerNameCollisionText(String lang, PrinterSummaryVm printer, List<PrinterSummaryVm> all) {
  final twins = printerNameTwins(printer, all);
  if (twins.isEmpty) return null;
  final ar = lang != 'en';
  final name = printer.displayName.trim();
  final labels = twins.map(printerWhereLabel).toList(growable: false);
  // A twin with no address and no connection cannot be told apart by where it is, so the sentence says that instead
  // of leaving a gap a person would read as a difference.
  // Counted over this card too: the pair is indistinguishable when *either* device reports nothing, so the card that
  // does have an address is told the same fact rather than being left to read its own line as a difference.
  final unknown = labels.where((l) => l.isEmpty).length + (printerWhereLabel(printer).isEmpty ? 1 : 0);
  final shown = labels.where((l) => l.isNotEmpty).toList(growable: false);
  final list = shown.join(ar ? '، ' : ', ');
  final head = twins.length == 1
      ? (ar ? 'طابعة أخرى تحمل الاسم نفسه: $name' : 'Another printer has the same name: $name')
      : (ar
          ? '${twins.length} طابعات أخرى تحمل الاسم نفسه: $name'
          : '${twins.length} other printers have the same name: $name');
  final withWhere = list.isEmpty ? head : '$head ($list)';
  if (unknown == 0) return '$withWhere.';
  final tail = ar
      ? 'وواحدة منها لا تُبلغ عن عنوان ولا عن اتصال، فلا يميّزها العنوان.'
      : 'One of them reports no address and no connection, so an address cannot tell them apart.';
  return '$withWhere. $tail';
}

/// Row 50.26, the second surface of the same fact: the print flow's own "printing to ..." row.
///
/// The chooser can only warn before the tap. Once the tap is made the person is one step from printing, and the row
/// that says which printer the job goes to showed the name alone - the one thing the collision makes useless. So when
/// the chosen printer's name is shared, the row says where it is too, by the same rule the card uses. Null when the
/// name is unique, so a name that needs no help gets no extra line.
String? selectedPrinterWhereLine(String lang, PrinterSummaryVm printer, List<PrinterSummaryVm> all) {
  if (printerNameTwins(printer, all).isEmpty) return null;
  final where = printerWhereLabel(printer);
  if (where.isNotEmpty) return where;
  // Nothing to show is not the same as nothing to say: this device cannot be told from its twin by where it is, and
  // the row has to say that rather than stay silent beside a name that matches another device.
  return lang == 'en'
      ? 'No address and no connection: its name cannot tell it apart from the other one.'
      : 'لا تُبلغ عن عنوان ولا عن اتصال، فلا يميّزها اسمها عن الأخرى.';
}
