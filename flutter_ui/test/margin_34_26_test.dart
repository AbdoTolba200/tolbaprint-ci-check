import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/margin_policy.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/margin_field.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_ch, h);

/// The host's answer for one printer/path, exactly as resolveMargin returns it. Both notes are the
/// host's own sentences; nothing here translates or shortens them.
Map<String, Object?> _facts({
  String path = 'IPP',
  bool canCarry = true,
  String limitSource = 'APP_CHOSEN',
  String noteAr = '',
  String noteEn = '',
  bool absentCollapsesToZero = false,
  Object? printerMinMarginMm,
  Object? requestedMm,
  Object? appliedMm,
  bool clamped = false,
}) =>
    {
      'path': path,
      'canCarry': canCarry,
      'limitSource': limitSource,
      'noteAr': noteAr,
      'noteEn': noteEn,
      'absentCollapsesToZero': absentCollapsesToZero,
      'printerMinMarginMm': printerMinMarginMm,
      'requestedMm': requestedMm,
      'appliedMm': appliedMm,
      'clamped': clamped,
    };

Future<void> _pump(
  WidgetTester t,
  Map<String, Object?> answer, {
  int? value,
  ValueChanged<int?>? onChanged,
  String protocol = 'IPP',
  String lang = 'en',
}) async {
  _host((c) async => c.method == 'resolveMargin' ? answer : null);
  await t.pumpWidget(MaterialApp(
    home: Scaffold(
      body: MarginField(
        bridge: TolbaBridge(),
        printerId: 'p1',
        protocol: protocol,
        value: value,
        onChanged: onChanged ?? (_) {},
        lang: lang,
      ),
    ),
  ));
  await t.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_ch, null));

  // ---- the model: nothing is invented, and absent is not zero -------------------------------

  test('Margin_34_26_FactsAreTheHostsAndAnUnreadableNumberIsNotZero', () {
    final facts = MarginFactsVm.fromMap(_facts(
      printerMinMarginMm: 5,
      requestedMm: 2,
      appliedMm: 5,
      clamped: true,
      limitSource: 'PRINTER_ADVERTISED',
      noteAr: 'الجملة العربية',
      noteEn: 'the english sentence',
    ));
    expect(facts.path, 'IPP');
    expect(facts.canCarry, isTrue);
    expect(facts.printerMinMarginMm, 5);
    expect(facts.requestedMm, 2);
    expect(facts.appliedMm, 5);
    expect(facts.clamped, isTrue);
    expect(facts.showsClamp, isTrue);
    expect(facts.noteIn('en'), 'the english sentence');
    expect(facts.noteIn('ar'), 'الجملة العربية');

    // A host that answered nothing is not a host that said "no limit": every number stays null.
    final empty = MarginFactsVm.fromMap(const {});
    expect(empty.canCarry, isFalse);
    expect(empty.printerMinMarginMm, isNull);
    expect(empty.appliedMm, isNull);
    expect(empty.clamped, isFalse);
    expect(empty.noteIn('en'), isEmpty);

    // A number sent as text is not silently read as that number, and never as 0.
    final unreadable = MarginFactsVm.fromMap(const {'appliedMm': '5', 'printerMinMarginMm': ''});
    expect(unreadable.appliedMm, isNull);
    expect(unreadable.printerMinMarginMm, isNull);
  });

  test('Margin_34_26_TheArgumentIsAlwaysPresentAndNullIsTheClear', () {
    // Absent on the host means "keep the job's current value", so the key must be there even when
    // there is no margin: null is how the user clears one.
    final cleared = withMarginArg(<String, dynamic>{}, null);
    expect(cleared.containsKey('marginMillimetres'), isTrue);
    expect(cleared['marginMillimetres'], isNull);

    // A real zero is a request for edge-to-edge and travels as 0, not as null.
    expect(withMarginArg(<String, dynamic>{}, 0)['marginMillimetres'], 0);
    expect(withMarginArg(<String, dynamic>{}, 12)['marginMillimetres'], 12);
  });

  test('Margin_34_26_TheDraftDistinguishesNoMarginFromZero', () {
    expect(draftMarginMm(const {}), isNull);
    expect(draftMarginMm(const {'marginMillimetres': null}), isNull);
    expect(draftMarginMm(const {'marginMillimetres': 0}), 0);
    expect(draftMarginMm(const {'marginMillimetres': 12}), 12);
    // Text from an older draft is read when it is a number, and is "not asked" when it is not.
    expect(draftMarginMm(const {'marginMillimetres': '12'}), 12);
    expect(draftMarginMm(const {'marginMillimetres': ''}), isNull);
    expect(draftMarginMm(const {'marginMillimetres': 'abc'}), isNull);
  });

  // ---- the control: the host's sentence, in the language on screen --------------------------

  testWidgets('Margin_34_26_APathThatCannotCarryOffersNoControlAndSaysWhy', (t) async {
    const noteEn = 'the path carries no print attributes, so no margin can be set';
    const noteAr = 'المسار لا يحمل خصائص طباعة، فلا يمكن ضبط الهامش';
    await _pump(
      t,
      _facts(
        canCarry: false,
        path: 'BYTES_ONLY',
        limitSource: 'PATH_CANNOT_CARRY',
        noteAr: noteAr,
        noteEn: noteEn,
      ),
    );

    expect(find.byKey(const ValueKey('margin-mm-field')), findsNothing);
    expect(find.byKey(const ValueKey('margin-path-note')), findsOneWidget);
    // The host's own words, unchanged, in the language on screen.
    expect(find.text(noteEn), findsOneWidget);
    expect(find.text(noteAr), findsNothing);
  });

  testWidgets('Margin_34_26_TheNoteFollowsTheLocaleAndIsNeverTranslatedHere', (t) async {
    const noteAr = 'طُبِّق هامش 5 مم بدل 2 مم التي طلبتها.';
    const noteEn = 'Applied a 5 mm margin instead of the 2 mm you asked for.';
    final answer = _facts(
      printerMinMarginMm: 5,
      requestedMm: 2,
      appliedMm: 5,
      clamped: true,
      limitSource: 'PRINTER_ADVERTISED',
      noteAr: noteAr,
      noteEn: noteEn,
    );

    await _pump(t, answer, value: 2, lang: 'ar');
    expect(find.text(noteAr), findsOneWidget);
    expect(find.text(noteEn), findsNothing);

    // The same answer, an English screen: the other sentence, still the host's own.
    await _pump(t, answer, value: 2, lang: 'en');
    expect(find.text(noteEn), findsOneWidget);
    expect(find.text(noteAr), findsNothing);
  });

  testWidgets('Margin_34_26_AHeldHostIsNotNoLimit', (t) async {
    _host((c) async => null);
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: MarginField(
          bridge: TolbaBridge(),
          printerId: 'p1',
          protocol: 'IPP',
          value: null,
          onChanged: (_) {},
          lang: 'en',
        ),
      ),
    ));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('margin-mm-field')), findsNothing);
    expect(find.byKey(const ValueKey('margin-path-note')), findsNothing);
  });

  testWidgets('Margin_34_26_AClampShowsBothNumbersAndKeepsTheRequestedOneInTheField', (t) async {
    const noteEn = 'Applied a 5 mm margin instead of the 2 mm you asked for.';
    await _pump(
      t,
      _facts(
        printerMinMarginMm: 5,
        requestedMm: 2,
        appliedMm: 5,
        clamped: true,
        limitSource: 'PRINTER_ADVERTISED',
        noteEn: noteEn,
      ),
      value: 2,
    );

    expect(find.byKey(const ValueKey('margin-mm-field')), findsOneWidget);
    expect(find.byKey(const ValueKey('margin-note')), findsOneWidget);
    expect(find.text(noteEn), findsOneWidget);
    // The printer's number appears as a limit it reported, never as the value the user chose.
    expect(find.text('smallest margin the printer reported: 5 mm'), findsOneWidget);
    // The field still holds what the user asked for: it is their number, not the applied one.
    expect(t.widget<TextField>(find.byKey(const ValueKey('margin-mm-field'))).controller!.text, '2');
  });

  testWidgets('Margin_34_26_TypingASetsItAndClearingSendsNullNotZero', (t) async {
    final seen = <int?>[];
    await _pump(t, _facts(), onChanged: seen.add);

    await t.enterText(find.byKey(const ValueKey('margin-mm-field')), '12');
    await t.pumpAndSettle();
    expect(seen.last, 12);

    // Clearing the field is "no margin", which is null, never 0: a zero is a real request.
    await t.enterText(find.byKey(const ValueKey('margin-mm-field')), '');
    await t.pumpAndSettle();
    expect(seen.last, isNull);
    expect(seen.contains(0), isFalse);

    // A real zero typed by the user does travel as 0.
    await t.enterText(find.byKey(const ValueKey('margin-mm-field')), '0');
    await t.pumpAndSettle();
    expect(seen.last, 0);
  });
}
