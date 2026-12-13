import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 34.26.b, the witness: the output order the person picks reaches the host under its own key and
/// unchanged.
///
/// The harness is the one the 34.26 witness uses: the real bridge, a mock host on the platform channel, and the
/// assertions read the arguments the bridge actually put on the channel - not the pixels, and not the draft map
/// the bridge keeps for itself. A control that renders and sends nothing is the same defect wearing a costume.
///
/// Three facts, and the third is the one the row's standard asks for:
/// 1. each of the three keywords reaches `getDocumentPlanReview` as `outputOrder`, exactly as chosen;
/// 2. no choice sends nothing - the key is absent or empty, so the printer prints in the file's own order,
///    which is what it did before this control existed;
/// 3. a printer that reported no output orders gets no choice, and the setup state says so, so the screen can
///    tell the person its connection cannot carry one instead of offering a control that would do nothing.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final planArgs = <Map<dynamic, dynamic>>[];
  var reportedOrders = <String>['standard', 'reverse-order', 'same-order-reverse'];

  setUp(() {
    planArgs.clear();
    reportedOrders = <String>['standard', 'reverse-order', 'same-order-reverse'];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrintSetupState':
          return _setupState(reportedOrders);
        case 'getDocumentPlanReview':
          planArgs.add(Map<dynamic, dynamic>.from(call.arguments as Map));
          return <String, dynamic>{'lines': <dynamic>[], 'findings': <dynamic>[]};
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Future<TolbaBridge> bridgeWithDraft() async {
    final bridge = TolbaBridge();
    bridge.selectPrinter('p1');
    bridge.initializePrintDraft(await bridge.currentPrintSetup());
    return bridge;
  }

  test('34.26.b each order reaches the host as outputOrder, unchanged', () async {
    final bridge = await bridgeWithDraft();
    for (final order in const ['standard', 'reverse-order', 'same-order-reverse']) {
      bridge.updatePrintDraftValue('outputOrder', order);
      await bridge.documentPlanReview();
      expect(planArgs.last['outputOrder'], order,
          reason: 'the host must receive the keyword itself, not a label or a normalised form');
    }
    expect(planArgs.length, 3);
  });

  test('34.26.b no choice sends nothing, which is the file order', () async {
    final bridge = await bridgeWithDraft();
    await bridge.documentPlanReview();
    final sent = planArgs.last['outputOrder'];
    expect(sent == null || (sent is String && sent.isEmpty), isTrue,
        reason: 'an untouched draft must not become "standard": absent is the printer default');

    // Choosing and then clearing the choice puts the job back to nothing sent.
    bridge.updatePrintDraftValue('outputOrder', 'reverse-order');
    bridge.updatePrintDraftValue('outputOrder', '');
    await bridge.documentPlanReview();
    final cleared = planArgs.last['outputOrder'];
    expect(cleared == null || (cleared as String).isEmpty, isTrue);
  });

  test('34.26.b a printer that reported no orders gets no choice, and the state says so', () async {
    reportedOrders = <String>[];
    final noChoice = TolbaBridge()..selectPrinter('p1');
    final setup = await noChoice.currentPrintSetup();
    expect(setup.pageDeliveryOptions, isEmpty,
        reason: 'the screen reads an empty list as "this connection cannot express output order"');

    reportedOrders = <String>['standard', 'reverse-order'];
    final twoOrders = TolbaBridge()..selectPrinter('p1');
    final second = await twoOrders.currentPrintSetup();
    expect(second.pageDeliveryOptions.map((o) => o.id).toList(),
        <String>['standard', 'reverse-order'],
        reason: 'the control offers exactly what the printer reported, in the order it was reported');
  });

  test('34.26.b a stale choice is never shown as selected, and never sent', () async {
    // The draft says reverse-order. The printer now advertises only standard, so the chip list is rebuilt from
    // the advertised keywords and the stale value must not survive as a selection: the sheet shows nothing
    // selected and the host is sent nothing, rather than a chip selected for an order that is not going out.
    const advertised = <OptionItemVm>[
      OptionItemVm(id: 'standard', label: 'standard'),
    ];
    expect(outputOrderFromDraft('reverse-order', advertised), '',
        reason: 'the state is rebuilt from the capabilities, not read from the draft');

    // A draft the printer still honours is kept, so the guard is a membership test and not a blanket clear.
    expect(outputOrderFromDraft('standard', advertised), 'standard');
    // And nothing chosen stays nothing chosen.
    expect(outputOrderFromDraft(null, advertised), '');
    expect(outputOrderFromDraft('', advertised), '');

    // The chip's own predicate: no advertised chip can be selected for a value the sheet does not carry.
    final bridge = TolbaBridge()..selectPrinter('p1');
    bridge.updatePrintDraftValue('outputOrder', outputOrderFromDraft('reverse-order', advertised));
    await bridge.documentPlanReview();
    final sent = planArgs.last['outputOrder'];
    expect(sent == null || (sent as String).isEmpty, isTrue,
        reason: 'a stale order must reach the host as nothing at all');
  });

  test('34.26.b the draft seeds from the host defaults only when the host names one', () async {
    final seeded = TolbaBridge();
    seeded.selectPrinter('p1');
    seeded.initializePrintDraft(await seeded.currentPrintSetup());
    expect(seeded.printDraft['outputOrder'], isNull,
        reason: 'a host that names no default leaves the draft empty, so nothing is sent');

    defaults['outputOrder'] = 'reverse-order';
    final named = TolbaBridge();
    named.selectPrinter('p1');
    named.initializePrintDraft(await named.currentPrintSetup());
    expect(named.printDraft['outputOrder'], 'reverse-order');
    defaults.remove('outputOrder');
  });
}

final defaults = <String, dynamic>{};

Map<String, dynamic> _setupState(List<String> orders) => <String, dynamic>{
      'fileName': 'doc.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 3,
      'pageRange': 'All',
      'selectedPages': <int>[1, 2, 3],
      'supportsPageSelection': true,
      'protocolOptions': <dynamic>[
        {'id': 'IPP', 'label': 'IPP'},
      ],
      'paperSizes': <dynamic>[
        {'id': 'A4', 'label': 'A4'},
      ],
      'colorModes': <dynamic>[
        {'id': 'MONO', 'label': 'Mono'},
      ],
      'duplexModes': <dynamic>[
        {'id': 'SIMPLEX', 'label': 'One side'},
      ],
      'qualities': <dynamic>[
        {'id': 'NORMAL', 'label': 'Normal'},
      ],
      'inputTrays': <dynamic>[
        {'id': 'AUTO', 'label': 'Auto'},
      ],
      'orientations': <dynamic>[
        {'id': 'PORTRAIT', 'label': 'Portrait'},
      ],
      'mediaTypes': <dynamic>[
        {'id': 'stationery', 'label': 'Stationery'},
      ],
      'pageDeliveryOptions': <dynamic>[
        for (final order in orders) {'id': order, 'label': order},
      ],
      'support': <String, dynamic>{},
      'defaults': <String, dynamic>{...defaults},
      'warnings': <dynamic>[],
      'canSubmit': true,
      'catalogMatchType': '',
      'catalogDisplayLabel': '',
      'catalogImageAssetKey': '',
      'catalogImageUrl': '',
      'capabilityTruth': 'AVAILABLE',
      'capabilitySource': 'IPP',
    };
