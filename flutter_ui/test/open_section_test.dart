import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';

/// Spec 50.51: a launch shortcut opens a real journey - «كل اختصار يفتح رحلة حقيقية قابلة للتنفيذ، ولا يوجد اختصار بلا
/// وظيفة أو اختصار يفتح شاشة فارغة».
///
/// The scan shortcut carries a section name; this asserts the shell resolves the name it actually sends, and that
/// anything else resolves to nothing rather than to a default screen.
void main() {
  test('the scan shortcut names a section the shell has', () {
    expect(appSectionFromName('scanCenter'), AppSection.scanCenter);
  });

  test('an unknown or empty name opens nothing', () {
    expect(appSectionFromName('notASection'), isNull);
    // "SCAN" is the Compose activity's network discovery, not a document scan. It must not resolve here either.
    expect(appSectionFromName('SCAN'), isNull);
    expect(appSectionFromName(''), isNull);
    expect(appSectionFromName('   '), isNull);
    expect(appSectionFromName(null), isNull);
  });
}
