// Proof run for the generic photo resolver: real device strings in, real Icecat answers out.
//
// This is not app code. It exists so the derivation, the tie and the wordmark refusal can be shown working against the
// live catalogue for models that are not in the catalog, using the same modules the app uses:
//
//   dart run tool/icecat_probe.dart "Brother DCP-L2530DW series" "HP LaserJet Pro M404dn" "Generic Network Printer"
//
// It prints the identity it derived, every code it asked about, the answer it accepted or the reason it refused, and
// writes the accepted photograph to /tmp so a render can show it.

import 'dart:convert';
import 'dart:io';

import 'package:tolbaprint_flutter_ui/src/models/printer_identity.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_photo_resolver.dart';

class IcecatLookup implements PrinterPhotoLookup {
  IcecatLookup({this.log = true});

  final bool log;

  @override
  Future<PrinterPhotoCandidate?> byBrandAndCode({required String brand, required String code}) async {
    final uri = Uri.https('live.icecat.biz', '/api/', {
      'shopname': 'openIcecat-live',
      'lang': 'en',
      'Brand': brand,
      'ProductCode': code,
    });
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 20);
    try {
      final request = await client.getUrl(uri);
      final response = await request.close();
      final body = await response.transform(utf8.decoder).join();
      if (response.statusCode != 200) {
        if (log) stdout.writeln('    $code -> HTTP ${response.statusCode} ${_message(body)}');
        return null;
      }
      final decoded = jsonDecode(body);
      if (decoded is! Map || decoded['data'] is! Map) {
        if (log) stdout.writeln('    $code -> ${_message(body)}');
        return null;
      }
      final data = decoded['data'] as Map;
      final general = (data['GeneralInfo'] as Map?) ?? const {};
      final image = (data['Image'] as Map?) ?? const {};
      final url = (image['HighPic'] ?? image['Pic500x500'])?.toString();
      if (url == null || url.isEmpty) {
        if (log) stdout.writeln('    $code -> hit with no picture');
        return null;
      }
      if (log) {
        stdout.writeln('    $code -> HIT ${general['Title']} (part ${general['BrandPartCode']})');
      }
      return PrinterPhotoCandidate(
        url: url,
        title: (general['Title'] ?? '').toString(),
        partCode: general['BrandPartCode']?.toString(),
        licence: 'Icecat open catalogue, Open Content License Agreement',
      );
    } catch (error) {
      if (log) stdout.writeln('    $code -> error $error');
      return null;
    } finally {
      client.close(force: true);
    }
  }

  String _message(String body) {
    try {
      final decoded = jsonDecode(body);
      if (decoded is Map) return '${decoded['StatusCode']}: ${decoded['Message']}';
    } catch (_) {}
    return body.length > 80 ? '${body.substring(0, 80)}...' : body;
  }
}

Future<void> main(List<String> args) async {
  final strings = args.isEmpty
      ? const [
          'Brother DCP-L2530DW series',
          'Canon PIXMA G3430',
          'HP LaserJet Pro M404dn',
          'Epson EcoTank L3250 Series',
          'Generic Network Printer',
          'Office Printer',
        ]
      : args;

  final lookup = IcecatLookup();
  final outDir = Directory('/tmp/proof')..createSync(recursive: true);

  for (final string in strings) {
    stdout.writeln('\n=== device reports: "$string"');
    final identity = derivePrinterIdentity(model: string);
    stdout.writeln('  brand: ${identity.brand ?? '(none)'}');
    stdout.writeln('  code candidates: ${identity.codeCandidates}');
    final result = await resolvePrinterPhoto(identity: identity, lookup: lookup);
    if (result.found) {
      stdout.writeln('  PHOTO: ${result.url}');
      stdout.writeln('  tied by: ${result.tiedBy} | source: ${result.source}');
      final name = string.replaceAll(RegExp(r'[^A-Za-z0-9]+'), '_');
      final file = File('${outDir.path}/$name.jpg');
      final client = HttpClient();
      try {
        final request = await client.getUrl(Uri.parse(result.url!));
        final response = await request.close();
        await response.pipe(file.openWrite());
        stdout.writeln('  saved: ${file.path} (${file.lengthSync()} bytes)');
      } finally {
        client.close(force: true);
      }
    } else {
      stdout.writeln('  NO PHOTO. slot says: no verified photo of this model');
      if (result.refused != null) stdout.writeln('  last refusal: ${result.refused}');
    }
  }
}
