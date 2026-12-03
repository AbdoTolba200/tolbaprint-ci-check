/// Row 3.1: print services installed on the phone, and NFC tag reads.
///
/// Two limits the UI must not paper over:
///  * Android has no API that lists the printers a print service knows. The only route is to open
///    the service's own add-printers screen ([PrintServiceVm.advertisesAddPrinters]).
///  * Only a foreground Activity can receive an NFC tap, so listening is start/stop around a screen.
class PrintServiceVm {
  const PrintServiceVm({
    required this.id,
    required this.name,
    required this.packageName,
    required this.advertisesAddPrinters,
    required this.isSelf,
  });

  final String id;
  final String name;
  final String packageName;
  final bool advertisesAddPrinters;
  final bool isSelf;

  factory PrintServiceVm.fromMap(Map<dynamic, dynamic> m) => PrintServiceVm(
        id: '${m['id'] ?? ''}',
        name: '${m['name'] ?? ''}',
        packageName: '${m['packageName'] ?? ''}',
        advertisesAddPrinters: m['advertisesAddPrinters'] == true,
        isSelf: m['isSelf'] == true,
      );
}

/// Whether the add-printers screen actually opened. `opened == false` always carries a reason code.
class PrintServiceOpenResult {
  const PrintServiceOpenResult({required this.opened, required this.reason});
  final bool opened;
  final String reason;

  factory PrintServiceOpenResult.fromMap(Map<dynamic, dynamic>? m) => m == null
      ? const PrintServiceOpenResult(opened: false, reason: 'BRIDGE_UNAVAILABLE')
      : PrintServiceOpenResult(opened: m['opened'] == true, reason: '${m['reason'] ?? ''}');
}

/// `listening`, `noHardware`, `disabled` or `unavailable` (no bridge). Never guessed.
enum NfcListenStatus { listening, noHardware, disabled, stopped, unavailable }

NfcListenStatus nfcListenStatusFromCode(String? code) {
  switch (code) {
    case 'LISTENING':
      return NfcListenStatus.listening;
    case 'NO_NFC_HARDWARE':
      return NfcListenStatus.noHardware;
    case 'NFC_DISABLED':
      return NfcListenStatus.disabled;
    case 'STOPPED':
      return NfcListenStatus.stopped;
    default:
      return NfcListenStatus.unavailable;
  }
}

class NfcTagVm {
  const NfcTagVm({
    required this.uri,
    required this.text,
    required this.mimeType,
    required this.recordsJson,
  });

  final String uri;
  final String text;
  final String mimeType;
  final String recordsJson;

  /// The first URI, else the first text. An address to probe, never evidence of a printer.
  String get discoveryTarget => uri.trim().isNotEmpty ? uri.trim() : text.trim();

  factory NfcTagVm.fromMap(Map<dynamic, dynamic> m) => NfcTagVm(
        uri: '${m['uri'] ?? ''}',
        text: '${m['text'] ?? ''}',
        mimeType: '${m['mimeType'] ?? ''}',
        recordsJson: '${m['recordsJson'] ?? '[]'}',
      );
}

/// Host (and port when written) from an NFC tag target such as ipp://10.0.0.5:631/ipp/print or a bare
/// address. Null when nothing usable is there. The caller only prefills a field; nothing is probed.
({String host, int? port})? nfcHostPort(String target) {
  final t = target.trim();
  if (t.isEmpty) return null;
  final withScheme = t.contains('://') ? t : 'ipp://$t';
  final u = Uri.tryParse(withScheme);
  if (u == null || u.host.isEmpty) return null;
  return (host: u.host, port: u.hasPort ? u.port : null);
}
