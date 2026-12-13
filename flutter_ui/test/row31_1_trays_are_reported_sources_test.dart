import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/setup_validation.dart';

/// Row 31.1: the input trays the app offers are the paper sources the printer
/// actually reported, by the printer's own names, and a printer that reported
/// none offers none.
///
/// What is witnessed here: the setup payload the host answers with is read by
/// the same factory the bridge uses (PrintSetupVm.fromMap), and the trays it
/// yields are exactly the reported sources, in the reported order, with the
/// reported labels; nothing is added for a printer that reported none; and the
/// draft check refuses a paper source that was never reported while accepting
/// one that was, so an id the printer did not report cannot reach a job even if
/// something else put it in the draft.
///
/// What this does NOT witness, stated so it is not read as total coverage: the
/// physical report. The list is what the host said the printer has, read from
/// IPP/IPP attributes upstream; a printer that lies about its trays is outside
/// this test. The SNMP prtInput path is not driven here either, only the payload
/// the setup state carries. And the widget that draws the choices is not pumped:
/// it reads this same list (print_request_field.dart:126, print_setup_screen
/// .dart:1310), and that wiring is asserted only through the list it is handed.

Map<String, Object?> setupPayload({List<Object?>? trays}) => {
      'fileName': 'doc.pdf',
      'paperSizes': [
        {'id': 'A4', 'label': 'A4'},
        {'id': 'A3', 'label': 'A3'},
      ],
      'colorModes': [
        {'id': 'mono', 'label': 'Mono'},
      ],
      'duplexModes': [
        {'id': 'simplex', 'label': 'One sided'},
      ],
      'qualities': [
        {'id': 'normal', 'label': 'Normal'},
      ],
      'orientations': [
        {'id': 'portrait', 'label': 'Portrait'},
      ],
      'mediaTypes': [
        {'id': 'plain', 'label': 'Plain'},
      ],
      'finishings': [
        {'id': 'none', 'label': 'None'},
      ],
      if (trays != null) 'inputTrays': trays,
    };

void main() {
  group('row 31.1: the offered sources are the reported sources', () {
    test('the trays are exactly what the printer reported, in its order and its words', () {
      final setup = PrintSetupVm.fromMap(setupPayload(trays: [
        // The printer's own keywords: Manual Feed and Bypass, plus a vendor tray.
        {'id': 'tray-1', 'label': 'Manual Feed'},
        {'id': 'tray-2', 'label': 'Bypass Tray'},
        {'id': 'tray-5', 'label': 'Tray 5'},
      ]));

      expect(setup.inputTrays.map((t) => t.id), ['tray-1', 'tray-2', 'tray-5'],
          reason: 'the offered source ids are not the reported ones, in the reported order');
      expect(setup.inputTrays.map((t) => t.label),
          ['Manual Feed', 'Bypass Tray', 'Tray 5'],
          reason: "the offered names are not the printer's own keywords");
      // Nothing else is invented alongside them: the list is the list.
      expect(setup.inputTrays.length, 3);
    });

    test('a printer that reported no source offers none', () {
      final none = PrintSetupVm.fromMap(setupPayload(trays: const []));
      expect(none.inputTrays, isEmpty,
          reason: 'a printer that reported no source was given a default tray');

      final absent = PrintSetupVm.fromMap(setupPayload());
      expect(absent.inputTrays, isEmpty,
          reason: 'a payload with no source list produced a tray out of nothing');
    });

    test('a source the printer did not report cannot reach a job through the draft', () {
      final setup = PrintSetupVm.fromMap(setupPayload(trays: [
        {'id': 'tray-1', 'label': 'Manual Feed'},
      ]));

      final reported = validateSetupDraft(
          setup: setup, draft: const {'paperSource': 'tray-1'});
      expect(reported.blocked, isEmpty,
          reason: 'a source the printer reported was refused');

      final unreported = validateSetupDraft(
          setup: setup, draft: const {'paperSource': 'tray-9'});
      expect(unreported.blocked, contains('paperSource: tray-9'),
          reason: 'a source the printer never reported passed the draft check');
    });
  });
}
