import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/quick_print.dart';

/// Option ids this printer lists right now, under the draft's own key names.
Map<String, Iterable<String>> seedAllowedOptions(PrintSetupVm setup) {
  Iterable<String> ids(List<OptionItemVm> l) => l.map((o) => o.id);
  return {
    'orientation': ids(setup.orientations),
    'paperSize': ids(setup.paperSizes),
    'paperSource': ids(setup.inputTrays),
    'quality': ids(setup.qualities),
    'colorMode': ids(setup.colorModes),
    'duplexMode': ids(setup.duplexModes),
    'protocol': ids(setup.protocolOptions),
    'mediaType': ids(setup.mediaTypes),
  };
}

/// 50.4: starts a fresh print from the last print of this file type on this
/// printer that the printer confirmed (host `getLastSuccessfulSettings`), not
/// from the last settings used at all.
///
/// Only options this printer lists now are taken. A value the user changed
/// while the host was answering is never overwritten. Returns true when the
/// draft changed; the caller then rebuilds. A missing answer changes nothing.
Future<bool> seedDraftFromHost(TolbaBridge bridge, PrintSetupVm setup,
    {bool Function()? stillValid}) async {
  final printerId = bridge.selectedPrinterId;
  if (printerId == null) return false;
  final name = setup.fileName.toLowerCase();
  final dot = name.lastIndexOf('.');
  final kind = dot < 0 ? '' : name.substring(dot + 1);
  if (kind.isEmpty) return false;
  final untouched = bridge.printDraft;
  final last = await bridge.getLastSuccessfulSettings(printerId, kind);
  if (last == null) return false;
  if (stillValid != null && !stillValid()) return false;
  if (bridge.selectedPrinterId != printerId) return false;
  final seed = seedFromLastSuccess(last, seedAllowedOptions(setup));
  final current = bridge.printDraft;
  var changed = false;
  seed.forEach((key, value) {
    if (current[key]?.toString() == untouched[key]?.toString() &&
        current[key]?.toString() != value) {
      bridge.updatePrintDraftValue(key, value);
      changed = true;
    }
  });
  return changed;
}
