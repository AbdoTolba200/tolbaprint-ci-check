/// The order in which the app looks for a printer's photograph, and the rules that decide whether an answer is the
/// right machine.
///
/// Owner's requirement, 2026-12-09: a photograph of the model, or a slot that says what we did not get. No drawing, in
/// any state. This module is the Dart half of that resolver: it takes what the device reports, asks a catalogue in a
/// fixed order, and refuses every answer that cannot be tied back to the device's own string.
///
/// Two refusals carry the whole thing:
///  - the tie. The answer's title or part code has to carry the code we asked about, or the device's own model string.
///    A guessed code returned the HP LaserJet Enterprise M507dn when we asked about an M404dn, and the tie is what
///    stops that picture from ever reaching the frame.
///  - the wordmark. Icecat serves a brand's logo from /img/brand/ when it holds no product photo, which is a wordmark
///    where a printer belongs: the same lie as a drawing.
library;

import 'printer_identity.dart';
import 'printer_image_policy.dart';

/// One catalogue answer, as the lookup returns it.
class PrinterPhotoCandidate {
  const PrinterPhotoCandidate({
    required this.url,
    required this.title,
    this.partCode,
    this.licence,
  });

  final String url;
  final String title;
  final String? partCode;
  final String? licence;
}

/// What the app may show, and where it came from.
class PrinterPhotoResult {
  const PrinterPhotoResult({
    this.url,
    this.source,
    this.licence,
    this.tiedBy,
    this.checkedAt,
    this.modelKey,
    this.refused,
  });

  static const PrinterPhotoResult none = PrinterPhotoResult();

  /// The https URL of the photograph. Null means there is none, and the slot says so.
  final String? url;

  /// Where it came from, in words the screen can show: the catalogue name, or the catalog file it was checked into.
  final String? source;

  /// The licence string that came with it. Never invented: when the source names no licence, this is null.
  final String? licence;

  /// The evidence that this photograph is this model: the code or title fragment the answer carried back.
  final String? tiedBy;

  /// When the answer was checked, ISO date. Null for a live answer that has not been cached yet.
  final String? checkedAt;

  /// The device string the answer belongs to. The cache key.
  final String? modelKey;

  /// Why the last candidate was refused, for a test or a diagnostic. Never shown as if it were a result.
  final String? refused;

  bool get found => url != null;
}

/// The lookup the resolver asks. Implemented by the host, which owns the network, the cache and the licence record.
abstract class PrinterPhotoLookup {
  /// One lookup by brand and part code. Returns null when the catalogue holds no such product.
  Future<PrinterPhotoCandidate?> byBrandAndCode({required String brand, required String code});
}

/// Whether an answer may stand for this device.
///
/// The answer's own title or part code has to carry the code we asked about, or the device's own model string. Both
/// sides are reduced to lowercase alphanumerics first, so "HL-L2350DW" and "hll2350dw" are the same evidence.
bool answerTiesToDevice(PrinterPhotoCandidate candidate, PrinterIdentity identity, String code) {
  final haystack = normalizedModelToken('${candidate.title} ${candidate.partCode ?? ''}');
  if (haystack.isEmpty) return false;
  final asked = normalizedModelToken(code);
  if (asked.isNotEmpty && haystack.contains(asked)) return true;
  final device = normalizedModelToken(identity.deviceModel);
  if (device.length >= 4 && haystack.contains(device)) return true;
  return false;
}

/// Look for the photograph of one printer.
///
/// Order: an answer already checked by hand (the catalog), then the catalogue by each derived code. The first answer
/// that ties to the device and passes the picture rules wins; everything else is skipped, and an empty result is a
/// real answer that the caller must present as such.
Future<PrinterPhotoResult> resolvePrinterPhoto({
  required PrinterIdentity identity,
  required PrinterPhotoLookup lookup,
  PrinterPhotoResult? checkedByHand,
  String? checkedAt,
}) async {
  final modelKey = identity.deviceModel;

  if (checkedByHand != null && checkedByHand.found) {
    // A catalog entry is a catalog photo of the model, so it passes the rules as 'official'; the entry's own words for
    // where it came from ride along in [PrinterPhotoResult.source] and are what the screen shows.
    final url = showablePrinterPhotoUrl(
      url: checkedByHand.url,
      source: 'official',
      hostVouches: true,
    );
    if (url != null) {
      return PrinterPhotoResult(
        url: url,
        source: checkedByHand.source,
        licence: checkedByHand.licence,
        tiedBy: checkedByHand.tiedBy,
        checkedAt: checkedByHand.checkedAt,
        modelKey: modelKey,
      );
    }
  }

  if (!identity.canLookUp) {
    return PrinterPhotoResult(modelKey: modelKey);
  }

  String? lastRefusal;
  for (final code in identity.codeCandidates) {
    final candidate = await lookup.byBrandAndCode(brand: identity.brand!, code: code);
    if (candidate == null) continue;
    if (!answerTiesToDevice(candidate, identity, code)) {
      lastRefusal = 'title does not carry $code';
      continue;
    }
    final url = showablePrinterPhotoUrl(
      url: candidate.url,
      source: 'official',
      hostVouches: true,
    );
    if (url == null) {
      lastRefusal = isBrandWordmarkAsset(candidate.url)
          ? 'brand wordmark, not a product photo'
          : 'picture failed the source rules';
      continue;
    }
    return PrinterPhotoResult(
      url: url,
      source: 'Icecat open catalogue',
      licence: candidate.licence,
      tiedBy: candidate.partCode ?? candidate.title,
      checkedAt: checkedAt,
      modelKey: modelKey,
    );
  }

  return PrinterPhotoResult(modelKey: modelKey, refused: lastRefusal);
}
