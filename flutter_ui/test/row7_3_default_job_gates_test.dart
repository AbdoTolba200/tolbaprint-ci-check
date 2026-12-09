import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_presets.dart';
import 'package:tolbaprint_flutter_ui/src/models/setup_validation.dart';

/// The confirm gate swept as one class, after three gates of the same kind cost three runs.
///
/// The class: something absent is read as a refusal. A value the printer did not report, a limit it
/// never listed, a pages-per-sheet nobody chose - each was treated as evidence against the print,
/// and each one stopped a healthy printer from printing. The rule that replaces it, in one place
/// ([confirmRefusal]): only explicit negative evidence refuses.
///
/// What this file holds, and what it does not: every item below is one argument or one answer in the
/// validate-to-send chain, and each test says whether an ordinary default job - a shared PDF, a
/// saved printer, no choices made - passes it. The hop between this side and the host is a channel
/// call, so it is proven by the simulator run rather than here; the host's own half of the sweep is
/// PagesPerSheetNotRequiredTest and CapabilitySubmissionGateTest on the JVM side.
void main() {
  const setup = PrintSetupVm(
    fileName: 'report.pdf',
    mimeType: 'application/pdf',
    pageCount: 10,
    pageRange: '1-2',
    selectedPages: <int>[1, 2],
    supportsPageSelection: true,
    protocolOptions: <OptionItemVm>[],
    paperSizes: <OptionItemVm>[OptionItemVm(id: 'A4', label: 'A4')],
    colorModes: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
    duplexModes: <OptionItemVm>[OptionItemVm(id: 'SIMPLEX', label: 'Simplex')],
    qualities: <OptionItemVm>[OptionItemVm(id: 'NORMAL', label: 'Normal')],
    inputTrays: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
    orientations: <OptionItemVm>[OptionItemVm(id: 'PORTRAIT', label: 'Portrait')],
    mediaTypes: <OptionItemVm>[OptionItemVm(id: 'Auto', label: 'Auto')],
    support: <String, String>{},
    defaults: <String, String>{},
    warnings: <String>[],
    canSubmit: true,
    catalogMatchType: '',
    catalogDisplayLabel: '',
    catalogImageAssetKey: '',
    catalogImageUrl: '',
    capabilityTruth: '',
    capabilitySource: '',
  );

  /// The draft a person who made no choices sends: what initializePrintDraft seeds from the
  /// printer's own defaults, and nothing else. pagesPerSheet is deliberately absent, because the app
  /// only ever seeds it when someone picks one.
  Map<String, dynamic> defaultDraft() => {
        'copies': 1,
        'protocol': 'AUTO',
        'orientation': 'PORTRAIT',
        'paperSize': 'A4',
        'paperSource': 'AUTO',
        'quality': 'NORMAL',
        'colorMode': 'AUTO',
        'duplexMode': 'SIMPLEX',
        'scalingMode': 'Fit',
        'mediaType': 'Auto',
        'pageRange': '1-2',
      };

  /// The host's answer for a printer it could check and found nothing wrong with.
  Map<String, dynamic> hostCheckedOk() => {
        'checked': true,
        'ok': true,
        'printerKnown': true,
        'violations': const <Map<String, dynamic>>[],
        'checkedFields': const <String>['copies', 'pagesPerSheet', 'collate'],
        'notCheckedFields': const <String>[],
      };

  /// The host's answer for a printer that reported no limits at all: nothing was checked, and that
  /// is a gap, not a verdict. This shape is what refused gate run 48209415241's send.
  Map<String, dynamic> hostNotChecked() => {
        'checked': false,
        'ok': null,
        'printerKnown': true,
        'violations': const <Map<String, dynamic>>[],
        'checkedFields': const <String>[],
        'notCheckedFields': const <String>['copies', 'pagesPerSheet', 'collate'],
      };

  /// The host's answer when the call itself was incomplete (PrintPresetsPayload.missingArguments).
  Map<String, dynamic> hostMissingArguments() => {
        'checked': false,
        'ok': null,
        'error': 'MISSING_ARGUMENT',
        'missing': const <String>['printerId'],
        'checkedFields': const <String>[],
        'notCheckedFields': const <String>['copies', 'pagesPerSheet', 'collate'],
      };

  test('the default job passes the local gate with no choices made', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    expect(local.blocked, isEmpty, reason: 'nothing in a default draft is refused');
    expect(local.allowsSend, isTrue);
  });

  test('the default job passes the whole gate when the host checked and agreed', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final host = SettingsValidationVm.fromMap(hostCheckedOk());
    final refusal = confirmRefusal(local: local, host: host);
    expect(refusal.refuses, isFalse);
    expect(refusal.reasons, isEmpty);
  });

  test('a host that checked nothing does not refuse a default job', () {
    // The defect of run 48209415241, stated as a test: "not checked" is a gap. The screen used to
    // require checked && ok == true, so this answer held the print for a printer that had answered.
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final host = SettingsValidationVm.fromMap(hostNotChecked());
    expect(host.allowsSend, isFalse, reason: 'the old rule is still there for other callers to see');
    expect(confirmRefusal(local: local, host: host).refuses, isFalse);
  });

  test('a host that could not answer at all refuses, and says so', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final refusal = confirmRefusal(local: local, host: null);
    expect(refusal.refuses, isTrue);
    expect(refusal.couldNotCheck, isTrue);
    expect(refusal.reasons, isEmpty, reason: 'nothing to name: the screen says it could not check');
  });

  test('an incomplete call still refuses: a missing printer is not a default job', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final host = SettingsValidationVm.fromMap(hostMissingArguments());
    final refusal = confirmRefusal(local: local, host: host);
    expect(refusal.refuses, isTrue);
  });

  test('a printer the host does not know refuses', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final host = SettingsValidationVm.fromMap({
      ...hostNotChecked(),
      'printerKnown': false,
    });
    expect(confirmRefusal(local: local, host: host).refuses, isTrue);
  });

  test('a violation the host names refuses, in the host\'s own words', () {
    final local = validateSetupDraft(setup: setup, draft: defaultDraft());
    final host = SettingsValidationVm.fromMap({
      ...hostCheckedOk(),
      'ok': false,
      'violations': [
        {'field': 'copies', 'reason': 'الحد الأقصى لعدد النسخ في هذه الطابعة هو 9.'},
      ],
    });
    final refusal = confirmRefusal(local: local, host: host);
    expect(refusal.refuses, isTrue);
    expect(refusal.reasons.single, contains('copies'));
    expect(refusal.reasons.single, contains('9'));
  });

  test('a draft value the printer does not offer refuses', () {
    final local = validateSetupDraft(setup: setup, draft: {...defaultDraft(), 'paperSize': 'A5'});
    expect(local.blocked, isNotEmpty);
    final host = SettingsValidationVm.fromMap(hostCheckedOk());
    final refusal = confirmRefusal(local: local, host: host);
    expect(refusal.refuses, isTrue);
    expect(refusal.reasons.any((r) => r.contains('paperSize')), isTrue);
  });
}
