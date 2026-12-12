import 'app_models.dart';

/// Row 50.26: two printers can carry the same name, and the card showed only the name.
///
/// In an office or a university the names repeat, so a person choosing a printer had nothing to choose by: the job
/// succeeds on the wrong device and they walk to it. The card already draws a where-line under the name - the address
/// when the host reported one, the connection when that is all it knows - so this file turns the collision into words
/// beside that line, and nothing here renames anything: the row asks for a warning, not a rename.
///
/// Two rules hold every branch. A blank is never allowed to look like a difference, so a device with no address is
/// said to have none rather than left as an empty space beside its twin's address. And the sentence never claims more
/// than the device reported: a printer on the network that reported no address has still reported a connection, so the
/// line says only that it has no address. The connection is mentioned only when the device reported none at all.

/// Where a printer is, as the card says it: its address, else its connection, else nothing.
String printerWhereLabel(PrinterSummaryVm printer) {
  final ip = printer.ipAddress.trim();
  if (ip.isNotEmpty) return ip;
  final kind = printer.connectionKind.trim().toLowerCase();
  if (kind == 'usb') return 'USB';
  return '';
}

/// Whether the device named a connection this app can read, which is the same set of kinds the card titles through
/// connectionFacetLabel (printer_card.dart): anything outside it reads as unknown, and unknown is not a connection the
/// device reported.
bool printerReportsConnection(PrinterSummaryVm printer) {
  const known = {'network', 'lan', 'ethernet', 'wifi', 'wireless', 'usb', 'bluetooth'};
  return known.contains(printer.connectionKind.trim().toLowerCase());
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
  final shown = labels.where((l) => l.isNotEmpty).toList(growable: false);
  final list = shown.join(ar ? '، ' : ', ');
  final head = twins.length == 1
      ? (ar ? 'طابعة أخرى تحمل الاسم نفسه: $name' : 'Another printer has the same name: $name')
      : (ar
          ? '${twins.length} طابعات أخرى تحمل الاسم نفسه: $name'
          : '${twins.length} other printers have the same name: $name');
  final withWhere = list.isEmpty ? head : '$head ($list)';

  // Counted over this card as well as its twins: the pair is only distinguishable when both report an address, so the
  // card that does have one is told the same fact rather than left to read its own line as a difference.
  final addressless = <PrinterSummaryVm>[printer, ...twins]
      .where((p) => printerWhereLabel(p).isEmpty)
      .toList(growable: false);
  if (addressless.isEmpty) return '$withWhere.';

  // The connection is spoken about only when every addressless device reported none. A device on the network that
  // reported no address has reported a connection, and denying it would be the app contradicting the device.
  final alsoNoConnection = addressless.every((p) => !printerReportsConnection(p));
  final n = addressless.length;

  // Every one of them with no address is said as "neither", which is the honest way to say it for a pair; a count is
  // used when there are three or more devices in the collision.
  final everyOne = n == addressless.length && n == 1 + twins.length;
  final what = alsoNoConnection
      ? (ar ? 'عن عنوان ولا عن اتصال' : 'no address or connection')
      : (ar ? 'عن عنوان' : 'no address');
  if (ar) {
    if (everyOne && n == 2) return '$withWhere. ولا واحدة منهما تُبلغ $what، فلا يميّزهما العنوان.';
    final count = switch (n) { 1 => 'وواحدة منها', 2 => 'واثنتان منها', _ => 'و$n منها' };
    final verb = n == 2 ? 'لا تُبلغان' : 'لا تُبلغ';
    final tail = n == 2 ? 'فلا يميّزهما العنوان.' : 'فلا يميّزها العنوان.';
    return '$withWhere. $count $verb $what، $tail';
  }
  if (everyOne && n == 2) {
    // "Neither of them reports no address" would say the opposite, so this branch names the thing they lack.
    final lacking = alsoNoConnection ? 'an address or a connection' : 'an address';
    return '$withWhere. Neither of them reports $lacking, so an address cannot tell them apart.';
  }
  final count = n == 1 ? 'One of them' : '$n of them';
  final verb = n == 1 ? 'reports' : 'report';
  return '$withWhere. $count $verb $what, so an address cannot tell them apart.';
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
  // the row has to say that rather than stay silent beside a name that matches another device. What it may not say is
  // that the device reported no connection when it did.
  final noConnection = !printerReportsConnection(printer);
  if (lang == 'en') {
    return noConnection
        ? 'No address or connection: its name cannot tell it apart from the other one.'
        : 'No address: its name cannot tell it apart from the other one.';
  }
  return noConnection
      ? 'لا تُبلغ عن عنوان ولا عن اتصال، فلا يميّزها اسمها عن الأخرى.'
      : 'لا تُبلغ عن عنوان، فلا يميّزها اسمها عن الأخرى.';
}
