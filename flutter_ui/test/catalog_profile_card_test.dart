import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/catalog_profile_vm.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/catalog_profile_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/derived_identity_card.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Map<String, Object?> _field(String key, String value, {String origin = 'catalog', Object? fromDevice = false}) =>
    {'key': key, 'value': value, 'origin': origin, 'fromDevice': fromDevice};

Map<String, Object?> _payload({String state = 'model_profile', Object? fromDevice = false, List<Object?>? fields}) => {
      'state': state,
      'fromDevice': fromDevice,
      'source': 'OpenPrinting foomatic-db',
      'licenceNote': 'facts only; PPD files not redistributed',
      'profileId': 'epson-xp-4100-series',
      'trayMapAllowed': false,
      'fields': fields ?? [_field('technology', 'laser'), _field('colour', 'yes')],
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('CatalogValueNeverClaimsToBeFromTheDevice', () {
    // A field the host labelled as coming from the device, or without a label, is not kept.
    final vm = CatalogProfileVm.fromMap(_payload(fields: [
      _field('technology', 'laser'),
      _field('colour', 'yes', fromDevice: true),
      _field('duplex', 'yes', origin: 'device'),
      {'key': 'trays', 'value': 'Upper'},
    ]));
    expect(vm.fields.length, 1);
    expect(vm.fields.single.key, 'technology');
  });

  test('CatalogPayloadThatClaimsTheDeviceSaidItIsDroppedToGeneric', () {
    final vm = CatalogProfileVm.fromMap(_payload(fromDevice: true));
    expect(vm.badge, CatalogBadge.generic);
    expect(vm.fields.isEmpty, true);
    expect(CatalogProfileVm.fromMap(_payload()..remove('fromDevice')).badge, CatalogBadge.generic);
  });

  test('GenericStateCarriesNoValuesAndTrayMapNeedsAModelProfile', () {
    final g = CatalogProfileVm.fromMap(_payload(state: 'generic'));
    expect(g.fields.isEmpty, true);
    expect(g.trayMapAllowed, false);
    final m = CatalogProfileVm.fromMap({..._payload(), 'trayMapAllowed': true});
    expect(m.trayMapAllowed, true);
    expect(CatalogProfileVm.fromMap({..._payload(state: 'generic'), 'trayMapAllowed': true}).trayMapAllowed, false);
  });

  testWidgets('CatalogValuesAreLabelledFromCatalogAndNeverAsWhatTheDeviceProved', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
      if (c.method == 'getCatalogProfile') return _payload();
      if (c.method == 'getDerivedIdentity') return {'isEmpty': true};
      return null;
    });
    final bridge = TolbaBridge();
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: Column(children: [
            DerivedIdentityCard(bridge: bridge, printerId: 'p', lang: 'en'),
            CatalogProfileCard(bridge: bridge, printerId: 'p', lang: 'en'),
          ]),
        ),
      ),
    ));
    await t.pumpAndSettle();
    expect(find.text('From the model catalog (not read from your printer)'), findsOneWidget);
    expect(find.text('Model profile: not tested on your unit'), findsOneWidget);
    // "laser" appears once, and only inside the catalog card with the catalog label next to it.
    final laser = find.textContaining('laser');
    expect(laser, findsOneWidget);
    expect(find.descendant(of: find.byType(CatalogProfileCard), matching: laser), findsOneWidget);
    expect(find.textContaining('from catalog'), findsNWidgets(2));
    // The device card still says the device proved nothing. The count follows the card's own field list
    // rather than a literal, so adding or removing a device field moves this with it instead of breaking it.
    // The reach fields carry a different empty label on purpose: an address the app never had was never the
    // device's to report, so they are not counted here.
    expect(find.text('not reported by this device'), findsNWidgets(DerivedIdentityVm.deviceKeys.length));
  });

  testWidgets('GenericShowsOnlyTheBadgeAndNoCatalogValues', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
        _ch, (c) async => _payload(state: 'generic', fields: [_field('technology', 'laser')]));
    await t.pumpWidget(MaterialApp(home: Scaffold(body: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Generic: from your printer'), findsOneWidget);
    expect(find.textContaining('laser'), findsNothing);
    expect(find.textContaining('from catalog'), findsNothing);
  });

  testWidgets('NoHostAnswerShowsNothing', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Generic: from your printer'), findsNothing);
    expect(find.textContaining('catalog'), findsNothing);
  });

  testWidgets('ArabicBadgeAndLabelsRender', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => _payload());
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'ar')))));
    await t.pumpAndSettle();
    expect(find.text('ملف الموديل: لم يُختبر على جهازك'), findsOneWidget);
    expect(find.textContaining('من الكتالوج'), findsWidgets);
  });

  testWidgets('AnIdentityOnlyAnswerNamesTheModelAndShowsNoValues', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => {
          'state': 'identity_only',
          'fromDevice': false,
          'source': 'OpenPrinting foomatic-db',
          'identity': {'make': 'Epson', 'model': 'XP-4100 Series', 'origin': 'catalog', 'fromDevice': false},
          'fields': [],
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Generic: from your printer'), findsOneWidget);
    expect(find.text('Catalog match: Epson XP-4100 Series. The model profile has not been downloaded yet.'), findsOneWidget);
    // Identity only: no capability row of any kind.
    expect(find.byType(ListTile), findsNothing);
    expect(find.textContaining('from catalog'), findsNothing);
  });

  testWidgets('AnIdentityThatClaimsTheDeviceSaidItIsIsDropped', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => {
          'state': 'identity_only',
          'fromDevice': false,
          'identity': {'make': 'Epson', 'model': 'XP-4100 Series', 'origin': 'catalog', 'fromDevice': true},
          'fields': [],
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.textContaining('XP-4100'), findsNothing);
    expect(find.text('Generic: from your printer'), findsOneWidget);
  });

  testWidgets('ArabicIdentityLineRenders', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async => {
          'state': 'identity_only',
          'fromDevice': false,
          'identity': {'make': 'Epson', 'model': 'XP-4100 Series', 'origin': 'catalog', 'fromDevice': false},
          'fields': [],
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: CatalogProfileCard(bridge: TolbaBridge(), printerId: 'p', lang: 'ar'))));
    await t.pumpAndSettle();
    expect(find.text('مطابقة الكتالوج: Epson XP-4100 Series. لم يُنزَّل ملف الموديل بعد.'), findsOneWidget);
  });
}
