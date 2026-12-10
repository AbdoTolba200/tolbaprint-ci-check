/// What may fill the printer picture slot.
///
/// The owner rejected drawn printers on 2026-12-09: the slot holds a photograph of the model, or it says what we did
/// not get. This is the Dart half of that decision. The host decides which photograph it can vouch for; nothing here
/// can turn a candidate into a voucher, and a picture the host cannot back never reaches the frame.
library;

/// Where Icecat puts a brand's wordmark when it holds no product photo. The Zebra ZD420 and Xerox WorkCentre 6515
/// lookups both "resolved" to this path, and both images were the wordmark, not the printer. A wordmark is not the
/// product, so a slot never shows one in place of the picture.
const String kBrandWordmarkPath = '/img/brand/';

/// True for a brand wordmark asset, whatever the URL's scheme or query string.
bool isBrandWordmarkAsset(String url) {
  final parsed = Uri.tryParse(url.trim());
  final path = (parsed?.path ?? url).toLowerCase();
  return path.contains(kBrandWordmarkPath);
}

/// Sources that can be a photograph of something real: the device's own icon, the owner's own photo of their own
/// machine, and a catalog photo of the model. `none` cannot.
const Set<String> kPhotographicSources = {'official', 'trusted', 'representative', 'device', 'user'};

/// A catalog source describes a model, so it needs the host's vouch before it fills the slot. The device icon and the
/// owner's own photo are the two things the app can point at without one.
bool sourceMayCarryPhoto(String source, {required bool hostVouches}) {
  final normalized = source.trim().toLowerCase();
  if (!kPhotographicSources.contains(normalized)) return false;
  if (normalized == 'device' || normalized == 'user') return true;
  return hostVouches;
}

/// The recorded check date, as epoch milliseconds, from the ISO date the host wrote down.
///
/// Zero means no date was recorded, and a catalogue picture with no date does not render. This reads the
/// record and never invents one: there is deliberately no fallback to the current time, because a date
/// stamped when the picture is drawn says nothing about when its source was checked.
int checkedAtMillisFrom(Object? raw) {
  final text = (raw ?? '').toString().trim();
  if (text.isEmpty) return 0;
  final parsed = DateTime.tryParse(text);
  return parsed == null ? 0 : parsed.millisecondsSinceEpoch;
}

/// The URL a slot may load, or null.
///
/// Three refusals: anything that is not https, a brand wordmark, and a source the app cannot back. A refused URL is
/// the same as no URL: the slot says what we did not get.
/// A picture fetched from a catalogue needs the date it was checked as well as a source. A licence
/// value is deliberately NOT a condition: the owner ruled the picture may be shown licensed or not,
/// so "unknown" is a legitimate record and must never block a render. Do not add one here.
String? showablePrinterPhotoUrl({
  required String? url,
  required String source,
  required bool hostVouches,
  required int checkedAtMs,
}) {
  final candidate = url?.trim() ?? '';
  if (candidate.isEmpty) return null;
  final parsed = Uri.tryParse(candidate);
  if (parsed == null || parsed.scheme.toLowerCase() != 'https') return null;
  if (isBrandWordmarkAsset(candidate)) return null;
  if (!sourceMayCarryPhoto(source, hostVouches: hostVouches)) return null;
  if (checkedAtMs <= 0) return null;
  return candidate;
}

/// The picture a slot may show: a cached local file or an https URL, never both guessed at, and nothing else.
class PrinterPhoto {
  const PrinterPhoto({this.localPath, this.remoteUrl});

  /// No photograph. The slot draws no printer and says what we did not get.
  static const PrinterPhoto none = PrinterPhoto();

  final String? localPath;
  final String? remoteUrl;

  bool get hasPhoto => localPath != null || remoteUrl != null;
}

/// Resolve what one slot may show from what the host sent plus the rules above.
PrinterPhoto decidePrinterPhoto({
  required String? localPath,
  required String? remoteUrl,
  required String source,
  required bool hostVouches,
  required int checkedAtMs,
}) {
  if (!sourceMayCarryPhoto(source, hostVouches: hostVouches)) return PrinterPhoto.none;
  final local = localPath?.trim() ?? '';
  if (local.isNotEmpty) return PrinterPhoto(localPath: local);
  final remote = showablePrinterPhotoUrl(
      url: remoteUrl, source: source, hostVouches: hostVouches, checkedAtMs: checkedAtMs);
  return remote == null ? PrinterPhoto.none : PrinterPhoto(remoteUrl: remote);
}
