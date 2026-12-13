import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_defaults.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';

/// Row 50.63: the explicit "use the printer's own defaults" shortcut, on the two surfaces that offer it.
///
/// What it may do: open the confirm step for the printer the person actually chose, when the document, the draft
/// and that printer's own reported capabilities are still the ones the shortcut was offered for. What it may not
/// do: submit anything, replace settings a person changed, or open anything after a fact moved underneath it.
///
/// The cases are split on purpose. A shortcut that is not offered because the device is a candidate is a BLOCKED
/// ELIGIBILITY result - correct behaviour, recorded as such. A shortcut that is offered and then refuses is a
/// NAVIGATION refusal - also correct, but a different fact, and named separately here so a failure in one can
/// never be read as the other.
///
/// Mutation that turns it red: dropping the band test offers the shortcut on a candidate; dropping the
/// draft-empty test starts a cross-printer attempt over an edited draft; dropping the post-await ownership check
/// navigates after the selection or the source moved; seeding the draft before comparing would make an edited
/// draft look like defaults.
const MethodChannel _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  // ---- host fixture ---------------------------------------------------------------------------------------
  Map<String, dynamic> printer(String id, {String band = 'CONFIRMED_PRINTER', String state = 'READY'}) =>
      <String, dynamic>{
        'id': id,
        'displayName': 'Printer $id',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': state,
        'connectionKind': 'network',
        'primaryProtocol': 'IPP',
        'ipAddress': '10.0.0.$id'.replaceAll('p', '1'),
        'confidenceBand': band,
        'confidenceLabel': band,
        'isFavorite': false,
        'isDefault': false,
      };

  Map<String, dynamic> previewMap({String sourceId = 'S1'}) => <String, dynamic>{
        'hasSource': true,
        'known': true,
        'previewKind': 'pdf',
        'fileName': 'doc.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 1024,
        'pageSelectionSupported': true,
        'totalPages': 2,
        'selectedPages': <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'sourceId': sourceId,
      };

  Map<String, dynamic> setupMap({String fileName = 'doc.pdf', bool canSubmit = true}) => <String, dynamic>{
        'fileName': fileName,
        'mimeType': 'application/pdf',
        'pageCount': 2,
        'pageRange': 'All',
        'canSubmit': canSubmit,
        'warnings': <String>[],
        'defaults': <String, dynamic>{'protocol': 'IPP', 'copies': 1},
        'support': <String, dynamic>{},
      };

  Map<String, dynamic> hostOk() => <String, dynamic>{
        'checked': true,
        'ok': true,
        'printerKnown': true,
        'violations': const <Map<String, dynamic>>[],
        'checkedFields': <String>['copies'],
        'notCheckedFields': <String>[],
      };

  late List<Map<String, dynamic>> printers;
  late Map<String, dynamic> preview;
  late Map<String, dynamic> setup;
  late Map<String, dynamic> validate;
  late List<MethodCall> calls;
  Completer<void>? setupGate;

  void host() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
      calls.add(c);
      switch (c.method) {
        case 'getBootstrap':
          return <String, dynamic>{'printers': printers, 'jobs': const [], 'settings': const {}};
        case 'getPrinters':
          return printers;
        case 'getJobs':
          return const <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return preview;
        case 'getPreviewState':
          return preview;
        case 'getPrintSetupState':
          if (setupGate != null) await setupGate!.future;
          return setup;
        case 'validatePrintSettings':
          return validate;
        case 'getDeviceClassifications':
          return <String, dynamic>{'devices': const []};
        case 'getDiscoveryHistory':
          return <String, dynamic>{'events': const []};
        case 'getPreviewSummary':
          return <String, dynamic>{'available': false};
      }
      return null;
    });
  }

  setUp(() {
    printers = [printer('p1')];
    preview = previewMap();
    setup = setupMap();
    validate = hostOk();
    calls = [];
    setupGate = null;
    host();
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null);
  });

  Future<TolbaBridge> bootstrapped({String? select}) async {
    final bridge = TolbaBridge();
    await bridge.refreshData();
    await bridge.pickPrintSource();
    if (select != null) bridge.selectPrinter(select);
    return bridge;
  }

  /// Pumps the real discovery screen and owns the bridge's polling timer.
  Future<void> onDiscovery(WidgetTester t, Future<void> Function(TolbaBridge, List<AppSection>) body,
      {Size size = const Size(900, 2400), double textScale = 1.0, String? select}) async {
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final bridge = await bootstrapped(select: select);
    final sections = <AppSection>[];
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: child!,
        ),
        home: Scaffold(body: DiscoveryResultsScreen(bridge: bridge, setSection: sections.add)),
      ));
      await t.pumpAndSettle();
      await body(bridge, sections);
    } finally {
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  }

  String text(String key) => printerDefaultsText('en', key);

  testWidgets('Row50_63ACandidateDeviceOffersNoShortcutAndKeepsTheManualPath', (t) async {
    // BLOCKED ELIGIBILITY: the host banded this device as a candidate, so the shortcut is not offered. The card's
    // own Print stays, and the manual route to the setup screen is exactly what it was.
    printers = [printer('p1', band: 'PRINTER_CANDIDATE')];
    await onDiscovery(t, (bridge, sections) async {
      expect(find.byKey(const ValueKey('card-use-defaults-p1')), findsNothing);
      expect(find.byKey(const ValueKey('card-print-p1')), findsOneWidget);
      expect(sections, isEmpty);
    });
  });

  testWidgets('Row50_63NoDocumentMeansNoShortcut', (t) async {
    preview = <String, dynamic>{'hasSource': false, 'known': true, 'previewKind': 'none'};
    await onDiscovery(t, (bridge, sections) async {
      expect(find.byKey(const ValueKey('card-use-defaults-p1')), findsNothing);
    });
  });

  testWidgets('Row50_63AConfirmedPrinterOffersTheShortcutAndTheTapOpensConfirm', (t) async {
    await onDiscovery(t, (bridge, sections) async {
      final control = find.byKey(const ValueKey('card-use-defaults-p1'));
      expect(control, findsOneWidget, reason: 'confirmed printer, document loaded, printer ready');
      await t.tap(control);
      await t.pumpAndSettle();
      expect(sections, [AppSection.printConfirm], reason: 'it opens the summary and stops there');
      expect(calls.where((c) => c.method == 'submitPrintPlan'), isEmpty,
          reason: 'the shortcut never submits');
      expect(calls.where((c) => c.method == 'validatePrintSettings'), hasLength(1),
          reason: 'the same pre-flight the setup screen runs');
      expect(find.byKey(const Key('defaults-notice')), findsNothing);
    });
  });

  testWidgets('Row50_63AnEditedDraftOnAnotherPrinterKeepsTheSettingsAndOpensNothing', (t) async {
    // The draft holds a person's edit. Selecting the other printer would clear it, so the attempt must not start:
    // the selection stays, the draft stays, and nothing navigates.
    printers = [printer('p1'), printer('p2')];
    await onDiscovery(t, (bridge, sections) async {
      bridge.updatePrintDraftValue('copies', 7);
      await t.pumpAndSettle();
      final control = find.byKey(const ValueKey('card-use-defaults-p2'));
      expect(control, findsOneWidget, reason: 'the card is eligible; the draft is what stops the attempt');
      await t.tap(control);
      await t.pumpAndSettle();
      expect(sections, isEmpty, reason: 'nothing opened');
      expect(bridge.selectedPrinterId, 'p1', reason: 'the previous selection is untouched');
      expect(bridge.printDraft['copies'], 7, reason: 'the edited draft survives, byte for byte');
      expect(find.byKey(const Key('defaults-notice')), findsOneWidget);
      expect(find.text(text('defaultsKeptSettings')), findsOneWidget);
      expect(calls.where((c) => c.method == 'getPrintSetupState'), isEmpty,
          reason: 'the attempt refused before it selected or asked for a setup');
    }, select: 'p1');
  });

  testWidgets('Row50_63AnEditedDraftOnTheSamePrinterOffersNothing', (t) async {
    // Same printer: nothing would be cleared, but the draft is no longer the printer's defaults, so the shortcut is
    // not the honest way forward and the manual path is left alone.
    await onDiscovery(t, (bridge, sections) async {
      bridge.updatePrintDraftValue('copies', 7);
      await t.pumpAndSettle();
      expect(find.byKey(const ValueKey('card-use-defaults-p1')), findsOneWidget,
          reason: 'eligibility is the band and the document; the draft is checked at the tap');
      await t.tap(find.byKey(const ValueKey('card-use-defaults-p1')));
      await t.pumpAndSettle();
      expect(sections, isEmpty);
      expect(bridge.printDraft['copies'], 7);
      expect(find.text(text('defaultsKeptSettings')), findsOneWidget);
    }, select: 'p1');
  });

  testWidgets('Row50_63TheControlsSurvive320dpAnd200PercentText', (t) async {
    // The card already stacks one full-width action; this is the second. Both narrow and doubled text are where a
    // second control overflows, and an overflow fails the test by itself.
    printers = [printer('p1')];
    await onDiscovery(t, (bridge, sections) async {
      expect(find.byKey(const ValueKey('card-use-defaults-p1')), findsOneWidget);
      expect(find.byKey(const ValueKey('card-print-p1')), findsOneWidget);
      await t.tap(find.byKey(const ValueKey('card-use-defaults-p1')));
      await t.pumpAndSettle();
      expect(sections, [AppSection.printConfirm]);
    }, size: const Size(320, 1400), textScale: 2.0);
  });

  // ---- the preview surface -------------------------------------------------------------------------------
  Future<void> onPreview(WidgetTester t, Future<void> Function(TolbaBridge, List<AppSection>) body,
      {void Function(TolbaBridge)? prepare}) async {
    t.view.physicalSize = const Size(900, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final bridge = await bootstrapped(select: 'p1');
    prepare?.call(bridge);
    final sections = <AppSection>[];
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: PreviewScreen(bridge: bridge, setSection: sections.add)),
      ));
      await t.pumpAndSettle();
      await body(bridge, sections);
    } finally {
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  }

  testWidgets('Row50_63ThePreviewBarOffersTheShortcutAtThePrinterDefaults', (t) async {
    await onPreview(t, (bridge, sections) async {
      expect(find.byKey(const Key('preview-use-defaults')), findsOneWidget);
      // The primary action still goes to the setup screen: nothing about the existing path moved.
      await t.tap(find.byKey(const Key('preview-primary-action')));
      await t.pumpAndSettle();
      expect(sections, [AppSection.printSetup]);
    });
  });

  testWidgets('Row50_63ThePreviewBarHidesTheShortcutWhenTheDraftWasEdited', (t) async {
    // A draft that is no longer the printer's defaults removes the shortcut; the primary action to the setup
    // screen stays exactly where it was.
    await onPreview(t, (bridge, sections) async {
      expect(find.byKey(const Key('preview-use-defaults')), findsNothing);
      expect(find.byKey(const Key('preview-primary-action')), findsOneWidget);
      expect(sections, isEmpty);
    }, prepare: (bridge) => bridge.updatePrintDraftValue('copies', 5));
  });

  testWidgets('Row50_63ThePreviewShortcutOpensConfirmWithoutSubmitting', (t) async {
    await onPreview(t, (bridge, sections) async {
      await t.tap(find.byKey(const Key('preview-use-defaults')));
      await t.pumpAndSettle();
      expect(sections, [AppSection.printConfirm]);
      expect(calls.where((c) => c.method == 'submitPrintPlan'), isEmpty);
    });
  });

  // ---- the race, at the model, where it can be interleaved ------------------------------------------------
  test('Row50_63ASelectionChangedMidFlightIsNeverOverwrittenAndNothingOpens', () async {
    printers = [printer('p1'), printer('p2')];
    final bridge = await bootstrapped(select: 'p1');
    try {
      final gate = Completer<void>();
      setupGate = gate;
      final pending = openConfirmOnPrinterDefaults(
          bridge: bridge, printerId: 'p2', languageCode: 'en');
      await Future<void>.delayed(Duration.zero);
      // The person picks another printer while the setup is in flight.
      bridge.selectPrinter('p1');
      gate.complete();
      final result = await pending;
      expect(result.opened, isFalse);
      expect(result.sentence, text('defaultsMoved'));
      expect(bridge.selectedPrinterId, 'p1', reason: 'a newer choice is never overwritten');
    } finally {
      bridge.dispose();
    }
  });

  test('Row50_63ASourceReplacedMidFlightIsNeverOpened', () async {
    printers = [printer('p1')];
    final bridge = await bootstrapped(select: 'p1');
    try {
      final gate = Completer<void>();
      setupGate = gate;
      final pending = openConfirmOnPrinterDefaults(
          bridge: bridge, printerId: 'p1', languageCode: 'en');
      await Future<void>.delayed(Duration.zero);
      // The same name and the same page count, but the host gave it a new identity.
      preview = previewMap(sourceId: 'S2');
      await bridge.pickPrintSource();
      gate.complete();
      final result = await pending;
      expect(result.opened, isFalse);
      expect(result.sentence, text('defaultsMoved'));
    } finally {
      bridge.dispose();
    }
  });

  test('Row50_63ARefusedPreflightOpensNothingAndSaysWhy', () async {
    printers = [printer('p1')];
    validate = <String, dynamic>{
      'checked': true,
      'ok': false,
      'printerKnown': true,
      'violations': [
        {'field': 'copies', 'key': 'notSupported'}
      ],
      'checkedFields': <String>['copies'],
      'notCheckedFields': <String>[],
    };
    final bridge = await bootstrapped(select: 'p1');
    try {
      final result = await openConfirmOnPrinterDefaults(
          bridge: bridge, printerId: 'p1', languageCode: 'en');
      expect(result.opened, isFalse);
      expect(result.sentence, isNotEmpty);
      expect(result.sentence, isNot(text('defaultsMoved')));
    } finally {
      bridge.dispose();
    }
  });
}
