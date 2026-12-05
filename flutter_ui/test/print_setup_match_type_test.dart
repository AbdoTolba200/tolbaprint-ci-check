import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('APayloadWithNoMatchTypeIsUnresolvedNotAFallback', () {
    final setup = PrintSetupVm.fromMap(const <String, dynamic>{
      'catalog': <String, dynamic>{'displayLabel': 'Unknown 100'},
    });
    expect(setup.catalogMatchType, 'unresolved');
  });

  test('APayloadWithNoCatalogAtAllIsUnresolved', () {
    final setup = PrintSetupVm.fromMap(const <String, dynamic>{});
    expect(setup.catalogMatchType, 'unresolved');
  });

  test('AMatchTypeTheHostSendsIsKept', () {
    final setup = PrintSetupVm.fromMap(const <String, dynamic>{
      'catalog': <String, dynamic>{'matchType': 'generic_fallback'},
    });
    expect(setup.catalogMatchType, 'generic_fallback');
  });

  test('ASetupThatCouldNotBeBuiltMatchedNothing', () async {
    // No printer selected: the bridge answers with its own empty setup and never asks the host.
    final setup = await TolbaBridge().currentPrintSetup();
    expect(setup.catalogMatchType, 'unresolved');
    expect(setup.canSubmit, isFalse);
  });
}
