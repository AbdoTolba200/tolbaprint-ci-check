/// Scan choices derived from what the scanner reported in `getScannerCapabilities`.
/// Nothing is offered that the scanner did not advertise, with one exception: when it
/// advertises no page size at all the request still goes out as A4, so the paper control
/// shows that default (plus Letter) instead of hiding a choice the user never saw. The
/// engine refuses a size the scanner cannot do and the screen states the reason (see
/// [scanReasonKey]), so a wrong pick is visible rather than silent.
/// What the paper control offers when the scanner reports no page size. A4 first: it is
/// the size the scan request has always defaulted to.
const List<String> kScanFallbackPaperSizes = ['A4', 'Letter'];

class ScanChoices {
  const ScanChoices({
    this.flatbed = false,
    this.adf = false,
    this.adfDuplex = false,
    this.colorTokens = const [],
    this.paperSizes = const [],
    this.dpis = const [],
    this.formats = const [],
    this.feederCapacity,
  });

  final bool flatbed;
  final bool adf;
  final bool adfDuplex; // two-sided scanning, only through the feeder
  final List<String> colorTokens; // eSCL tokens to send, e.g. RGB24
  final List<String> paperSizes;
  final List<int> dpis;
  final List<String> formats;
  final int? feederCapacity;

  /// Glass and feeder both advertised: the user chooses where the page is.
  bool get canChooseSource => flatbed && adf;

  /// The sizes the paper control offers: the advertised ones, or the standard pair when the
  /// scanner reported none, so the default the request uses is visible and changeable.
  List<String> get paperSizeOptions => paperSizes.isEmpty ? kScanFallbackPaperSizes : paperSizes;

  factory ScanChoices.fromCapabilities(Map<String, dynamic>? caps) {
    List<String> strings(String key) {
      final v = caps?[key];
      if (v is! List) return const [];
      return [for (final i in v) if ('$i'.trim().isNotEmpty) '$i'.trim()];
    }

    List<int> ints(String key) {
      final v = caps?[key];
      if (v is! List) return const [];
      final out = <int>[];
      for (final i in v) {
        final n = i is num ? i.toInt() : int.tryParse('$i');
        if (n != null && n > 0 && !out.contains(n)) out.add(n);
      }
      return out;
    }

    final cap = caps?['feederCapacity'];
    final capInt = cap is num ? cap.toInt() : int.tryParse('$cap');
    return ScanChoices(
      flatbed: caps?['flatbed'] == true,
      adf: caps?['adf'] == true,
      adfDuplex: caps?['adfDuplexer'] == true,
      colorTokens: strings('colorModeTokens'),
      paperSizes: strings('pageSizes'),
      dpis: ints('resolutionsDpi'),
      formats: strings('supportedFormats'),
      feederCapacity: (capInt != null && capInt > 0) ? capInt : null,
    );
  }
}

/// The user's current pick. Defaults only choose among advertised values.
class ScanSelection {
  const ScanSelection({
    required this.useAdf,
    this.duplex = false,
    this.colorMode,
    this.paperSize,
    this.dpi,
  });

  final bool useAdf;
  final bool duplex;
  final String? colorMode; // null: do not send one, the engine default applies
  final String? paperSize;
  final int? dpi;

  factory ScanSelection.defaults(ScanChoices c) => ScanSelection(
        // Glass unless the scanner only has a feeder.
        useAdf: c.adf && !c.flatbed,
        // RGB24 when the scanner advertises it: taking the first token could
        // pick BlackAndWhite1 and give a black-and-white scan nobody chose.
        colorMode: c.colorTokens.isEmpty
            ? null
            : (c.colorTokens.contains('RGB24') ? 'RGB24' : c.colorTokens.first),
        // Never null: a null paper size still went out as A4, and the control showed nothing.
        paperSize: c.paperSizes.isEmpty
            ? kScanFallbackPaperSizes.first
            : (c.paperSizes.contains('A4') ? 'A4' : c.paperSizes.first),
        dpi: c.dpis.isEmpty ? null : (c.dpis.contains(300) ? 300 : c.dpis.first),
      );

  ScanSelection copyWith({bool? useAdf, bool? duplex, String? colorMode, String? paperSize, int? dpi}) =>
      ScanSelection(
        useAdf: useAdf ?? this.useAdf,
        duplex: duplex ?? this.duplex,
        colorMode: colorMode ?? this.colorMode,
        paperSize: paperSize ?? this.paperSize,
        dpi: dpi ?? this.dpi,
      );

  /// Duplex only applies through the feeder, and only when advertised.
  bool effectiveDuplex(ScanChoices c) => duplex && useAdf && c.adfDuplex;
}

/// Maps the scan result's `reason` to a scan_strings key. Success reasons give
/// null. Unknown failure codes give 'refGeneric' (never shown raw). HTTP_<n>
/// gives 'refHttp'; the caller may append the number.
String? scanReasonKey(String? reason) {
  final code = (reason ?? '').trim();
  if (code.isEmpty) return null;
  if (code == 'SCAN_COMPLETE' || code == 'SCAN_COMPLETE_PAGE_LIMIT') return null;
  if (code.startsWith('HTTP_')) return 'refHttp';
  return switch (code) {
    'ADF_NOT_ADVERTISED' => 'refAdf',
    'DUPLEX_REQUIRES_ADF' => 'refDuplexAdf',
    'DUPLEX_NOT_ADVERTISED' => 'refDuplex',
    'PAPER_SIZE_UNKNOWN' => 'refPaperUnknown',
    'PAPER_SIZE_EXCEEDS_SCANNER' => 'refPaper',
    'COLOR_MODE_NOT_SUPPORTED' => 'refColor',
    'RESOLUTION_NOT_SUPPORTED' => 'refDpi',
    'FORMAT_NOT_SUPPORTED' => 'refFormat',
    'MULTIPAGE_NEEDS_JPEG' => 'refMultiJpeg',
    'PDF_ASSEMBLY_FAILED' => 'refPdfFail',
    'NO_PAGES_RECEIVED' => 'refNoPages',
    'EMPTY_DOCUMENT' => 'refEmpty',
    'NO_JOB_LOCATION' => 'refNoJob',
    'JOB_LOCATION_OFF_DEVICE' => 'refOffDevice',
    'HOST_NOT_ON_PRIVATE_NETWORK' => 'refNotPrivate',
    'TIMEOUT' => 'refTimeout',
    // 16a16: the transport's own timeout, which used to fall to refGeneric, and a device that was
    // still working when the deadline passed, which is a different thing to say.
    'SCAN_TIMEOUT' => 'refTimeout',
    'SCAN_DEVICE_STILL_WORKING' => 'refStillWorking',
    _ => 'refGeneric',
  };
}

/// True when the scan stopped at the engine's page cap but still produced a file.
bool scanHitPageLimit(String? reason) => reason == 'SCAN_COMPLETE_PAGE_LIMIT';

/// The HTTP status number in an HTTP_<n> reason, else null.
String? scanHttpStatus(String? reason) {
  final r = reason ?? '';
  if (!r.startsWith('HTTP_')) return null;
  final n = r.substring(5);
  return RegExp(r'^\d{3}$').hasMatch(n) ? n : null;
}

/// Display key for an eSCL colour token; unknown tokens show as received.
String? scanColorKey(String token) => switch (token) {
      'RGB24' => 'colorRgb',
      'Grayscale8' => 'colorGray',
      'BlackAndWhite1' => 'colorBw',
      _ => null,
    };
