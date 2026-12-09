/// Who a printer is, derived from the string the device reports about itself.
///
/// The owner's requirement, 2026-12-09: the app searches for the printer's photo and shows it, for any printer, not
/// for eleven rows in a table. This module is the part that turns a make-and-model string nobody wrote for us into a
/// brand and a list of part codes worth asking a catalogue about.
///
/// The strings this accepts are the ones a device reports: IPP `printer-make-and-model`, DNS-SD `ty`, and the
/// structured IEEE 1284 fields (`MFG:`/`MDL:`, also surfaced as `usb_MFG`/`usb_MDL`). It deliberately does not accept
/// `printer-info` or the Bonjour service name: those are usually the owner's own name for the machine, and searching
/// on "Office Printer" would return a picture of somebody else's printer. A string with no brand and no code yields no
/// lookup at all, which is the honest outcome for "Generic Network Printer", not a failure to work around.
library;

/// Words a device may report in the brand field when it has no brand to report.
const Set<String> kPlaceholderBrands = {
  'generic',
  'unknown',
  'oem',
  'printer',
  'none',
  'default',
  'unbranded',
  'other',
  'n/a',
};

/// Vendor names as devices report them, mapped to the name the catalog and the catalogue use. Longest first when
/// matching, so "konica minolta" wins over a bare "minolta" and "hewlett-packard" over "hp".
const Map<String, String> kVendorAliases = {
  'hewlett-packard': 'HP',
  'hewlett packard': 'HP',
  'hp inc': 'HP',
  'hp': 'HP',
  'brother industries': 'Brother',
  'brother': 'Brother',
  'seiko epson': 'Epson',
  'epson': 'Epson',
  'canon': 'Canon',
  'xerox': 'Xerox',
  'lexmark': 'Lexmark',
  'zebra technologies': 'Zebra',
  'zebra': 'Zebra',
  'kyocera': 'Kyocera',
  'ricoh': 'Ricoh',
  'konica minolta': 'Konica Minolta',
  'samsung': 'Samsung',
  'sharp': 'Sharp',
  'oki': 'OKI',
  'okidata': 'OKI',
  'dell': 'Dell',
  'toshiba': 'Toshiba',
  'pantum': 'Pantum',
  'sindoh': 'Sindoh',
  'utax': 'UTAX',
  'develop': 'Develop',
};

/// Words that belong to a marketing name and never to a part code. Dropped before a code is derived, so
/// "PIXMA G3410" asks about G3410 and not about PIXMAG3410 first.
const Set<String> kFamilyWords = {
  'laserjet',
  'officejet',
  'deskjet',
  'envy',
  'smart',
  'tank',
  'ecotank',
  'workforce',
  'expression',
  'pixma',
  'maxify',
  'imagerunner',
  'imageclass',
  'workcentre',
  'workcenter',
  'versalink',
  'bizhub',
  'pagewide',
  'colour',
  'color',
  'mono',
  'multifunction',
  'all-in-one',
  'aio',
  'pro',
  'plus',
};

/// Suffixes a device appends to its own model string and that never appear in a part number.
const Set<String> kModelSuffixes = {'series', 'series.', 'سلسلة'};

/// Short letter prefixes that are part of the code when the code follows them: HL-L2350DW, MFC-L2710DW, DCP-L2530DW.
/// Two to four letters, which is what every vendor in the list above uses.
bool _isCodePrefix(String token) {
  if (token.length < 2 || token.length > 4) return false;
  return RegExp(r'^[A-Za-z]+$').hasMatch(token);
}

bool _hasDigit(String token) => RegExp(r'[0-9]').hasMatch(token);
bool _hasLetter(String token) => RegExp(r'[A-Za-z]').hasMatch(token);

/// A token that looks like a model or part code: letters and digits together, or a plain number of three or more.
bool _looksLikeCode(String token) {
  final cleaned = token.replaceAll(RegExp(r'[^A-Za-z0-9]'), '');
  if (cleaned.length < 3) return false;
  if (_hasDigit(cleaned) && _hasLetter(cleaned)) return true;
  return !_hasLetter(cleaned) && cleaned.length >= 3;
}

/// Lowercase, alphanumerics only. The comparison form for a tie between a device's string and a catalogue's answer.
String normalizedModelToken(String value) => value.toLowerCase().replaceAll(RegExp(r'[^a-z0-9]'), '');

/// The result of reading one device string.
class PrinterIdentity {
  const PrinterIdentity({
    required this.deviceModel,
    required this.brand,
    required this.codeCandidates,
  });

  /// The string exactly as the device reported it. The cache key, and the thing an answer is tied back to.
  final String deviceModel;

  /// The vendor, normalized to the name the catalogue uses, or null when the string carries none.
  final String? brand;

  /// Part codes to ask about, in the order worth asking. Empty when the string carries no code.
  final List<String> codeCandidates;

  bool get hasBrand => brand != null;

  /// Whether there is anything to look up at all. A generic device string gives false, and the caller must show the
  /// slot that says no photograph was found rather than search for something to put in it.
  bool get canLookUp => brand != null && codeCandidates.isNotEmpty;

  @override
  String toString() =>
      'PrinterIdentity(deviceModel: $deviceModel, brand: $brand, codeCandidates: $codeCandidates)';
}

/// Strip the noise a device adds to its own name: a parenthesised note, a trailing "series", stray punctuation.
String _cleanDeviceModel(String raw) {
  var value = raw.replaceAll(RegExp(r'\([^)]*\)'), ' ');
  value = value.replaceAll(RegExp(r'[;,]+'), ' ');
  value = value.replaceAll(RegExp(r'\s+'), ' ').trim();
  var changed = true;
  while (changed) {
    changed = false;
    for (final suffix in kModelSuffixes) {
      final pattern = RegExp('\\s+${RegExp.escape(suffix)}\$', caseSensitive: false);
      if (pattern.hasMatch(value)) {
        value = value.replaceAll(pattern, '').trim();
        changed = true;
      }
    }
  }
  return value.replaceAll(RegExp(r'[-_/]+$'), '').trim();
}

String? _brandFromField(String? field) {
  final value = field?.trim().toLowerCase() ?? '';
  if (value.isEmpty) return null;
  if (kPlaceholderBrands.contains(value)) return null;
  final alias = kVendorAliases[value];
  if (alias != null) return alias;
  // "Brother Industries, Ltd." and similar: the first alias that the field starts with.
  for (final entry in kVendorAliases.entries) {
    if (value.startsWith(entry.key)) return entry.value;
  }
  // A brand the list does not know is still a brand the device reported, as long as it reads like a name.
  if (RegExp(r'^[a-z][a-z0-9 .&-]{1,40}$').hasMatch(value) && !kPlaceholderBrands.contains(value)) {
    return field!.trim();
  }
  return null;
}

/// The longest known vendor name that appears in [haystack] as whole words, longest first.
String? _brandFromModelString(String haystack) {
  final padded = ' ${haystack.toLowerCase()} ';
  String? best;
  for (final entry in kVendorAliases.entries) {
    final needle = ' ${entry.key} ';
    if (padded.contains(needle)) {
      if (best == null || entry.key.length > best.length) best = entry.key;
    }
  }
  return best == null ? null : kVendorAliases[best];
}

/// Derive brand and code candidates from what the device reports.
///
/// [model] is the make-and-model string. [mfg] and [mdl] are the IEEE 1284 fields when the device exposes them, which
/// is the only structured form we ever get and the one that removes the guesswork.
PrinterIdentity derivePrinterIdentity({
  required String model,
  String? mfg,
  String? mdl,
}) {
  final raw = model.trim().isNotEmpty ? model.trim() : (mdl ?? '').trim();
  final cleaned = _cleanDeviceModel(raw);

  final brand = _brandFromField(mfg) ?? _brandFromModelString(cleaned) ?? _brandFromField(mdl);

  // What is left once the brand is taken out: the marketing name and the code.
  var remainder = cleaned;
  if (brand != null) {
    remainder = remainder.replaceAll(RegExp(RegExp.escape(brand), caseSensitive: false), ' ');
    for (final entry in kVendorAliases.entries) {
      if (entry.value != brand) continue;
      remainder = remainder.replaceAll(RegExp(RegExp.escape(entry.key), caseSensitive: false), ' ');
    }
    remainder = remainder.replaceAll(RegExp(r'\s+'), ' ').trim();
    remainder = remainder.replaceAll(RegExp(r'^[-_/\s]+|[-_/\s]+$'), '').trim();
  }
  if (remainder.isEmpty) remainder = cleaned;

  final tokens = remainder.split(RegExp(r'\s+')).where((t) => t.isNotEmpty).toList();
  final candidates = <String>[];
  void add(String? value) {
    final code = value?.replaceAll(RegExp(r'^[-_/\s]+|[-_/\s]+$'), '').trim() ?? '';
    if (code.isEmpty) return;
    if (!_looksLikeCode(code)) return;
    if (candidates.any((c) => c.toLowerCase() == code.toLowerCase())) return;
    candidates.add(code);
  }

  // The code itself: the last token that reads like one.
  var codeIndex = -1;
  for (var i = tokens.length - 1; i >= 0; i--) {
    if (_looksLikeCode(tokens[i])) {
      codeIndex = i;
      break;
    }
  }
  if (codeIndex >= 0) {
    final code = tokens[codeIndex];
    add(code);
    // HL + L2350DW, MFC + L2710DW, DCP + L2530DW: the vendor's part code is the joined form. Probed at Icecat on
    // 2026-12-09: "L2350DW" misses while "HL-L2350DW" hits, and "L2710DW" misses while "MFC-L2710DW" hits, so the
    // join is load-bearing and not a nicety.
    if (codeIndex > 0 && _isCodePrefix(tokens[codeIndex - 1])) {
      add('${tokens[codeIndex - 1]}-$code');
    }
    // The family word joined to the code, for catalogues that index the marketing name: EcoTankL3250.
    if (codeIndex > 0 && kFamilyWords.contains(tokens[codeIndex - 1].toLowerCase())) {
      add('${tokens[codeIndex - 1]}$code');
    }
  }
  // The whole remainder, for a device that reports its model as one run of characters.
  add(remainder.replaceAll(RegExp(r'\s+'), ''));
  if (candidates.isEmpty && _looksLikeCode(remainder)) add(remainder);

  return PrinterIdentity(deviceModel: raw, brand: brand, codeCandidates: candidates);
}
