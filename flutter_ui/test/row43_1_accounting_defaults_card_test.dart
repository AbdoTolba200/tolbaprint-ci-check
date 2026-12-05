import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_credentials_card.dart';

/// Row 43.1, accounting half: the two strings a job-accounting printer asks for with every job are
/// saved per printer, so they are not retyped per job. Nothing here touches the secure-print PIN.
///
/// The store is Kotlin and covered by Row43_1PrinterAccountingDefaultsTest (blank printer id, trimming,
/// refusal codes, per-printer isolation, unreadable entries). These tests cover the other half: the card
/// in printer details loads what the printer has, saves what the user typed, and never reports a save
/// the host refused.
void main() {
  const map = <String, dynamic>{
    'id': 'p1',
    'authRequired': true,
    'hasSavedCredentials': false,
    'authUser': 'admin',
  };

  Future<void> pump(WidgetTester tester, _Bridge bridge, {String lang = 'en'}) async {
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrinterCredentialsCard(
            bridge: bridge,
            printer: PrinterSummaryVm.fromMap(map),
          ),
        ),
      ),
    ));
    // First pump builds the card, second lands the load it starts in initState.
    await tester.pump();
    await tester.pump();
  }

  String fieldText(WidgetTester tester, String key) =>
      tester.widget<TextField>(find.byKey(ValueKey(key))).controller!.text;

  Future<void> tapSave(WidgetTester tester) async {
    await tester.ensureVisible(find.byKey(const ValueKey('accounting-save')));
    await tester.tap(find.byKey(const ValueKey('accounting-save')));
    await tester.pump();
    await tester.pump();
  }

  testWidgets('saved defaults are prefilled from the printer', (tester) async {
    final bridge = _Bridge(
      saved: const PrinterAccountingVm(
        printerId: 'p1',
        hasDefaults: true,
        accountId: 'ACCT-9',
        accountingUserId: 'user-7',
      ),
    );
    await pump(tester, bridge);

    expect(bridge.loads, <String>['p1']);
    expect(fieldText(tester, 'accounting-account-id'), 'ACCT-9');
    expect(fieldText(tester, 'accounting-user-id'), 'user-7');
    // Loading is not saving: nothing announces a save the user did not make.
    expect(find.byKey(const ValueKey('accounting-saved')), findsNothing);
  });

  testWidgets('a printer with nothing saved shows empty fields and claims no default', (tester) async {
    final bridge = _Bridge();
    await pump(tester, bridge);

    expect(fieldText(tester, 'accounting-account-id'), isEmpty);
    expect(fieldText(tester, 'accounting-user-id'), isEmpty);
    expect(find.byKey(const ValueKey('accounting-saved')), findsNothing);
  });

  testWidgets('saving sends both values, trimmed', (tester) async {
    final bridge = _Bridge();
    await pump(tester, bridge);

    await tester.enterText(find.byKey(const ValueKey('accounting-account-id')), '  ACCT-9 ');
    await tester.enterText(find.byKey(const ValueKey('accounting-user-id')), ' user-7  ');
    await tapSave(tester);

    expect(bridge.saves, <Map<String, String>>[
      <String, String>{'printerId': 'p1', 'accountId': 'ACCT-9', 'accountingUserId': 'user-7'},
    ]);
    expect(find.byKey(const ValueKey('accounting-saved')), findsOneWidget);
  });

  testWidgets('a blank half is refused here and nothing is sent', (tester) async {
    final bridge = _Bridge();
    await pump(tester, bridge);

    await tester.enterText(find.byKey(const ValueKey('accounting-account-id')), 'ACCT-9');
    await tapSave(tester);

    expect(bridge.saves, isEmpty);
    expect(find.byKey(const ValueKey('accounting-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('accounting-saved')), findsNothing);
  });

  testWidgets('a host refusal is shown as a refusal, not as a save', (tester) async {
    final bridge = _Bridge(saveCode: 'ACCOUNT_ID_INVALID');
    await pump(tester, bridge);

    await tester.enterText(find.byKey(const ValueKey('accounting-account-id')), 'bad id');
    await tester.enterText(find.byKey(const ValueKey('accounting-user-id')), 'user-7');
    await tapSave(tester);

    expect(find.textContaining('not accepted'), findsOneWidget);
    expect(find.byKey(const ValueKey('accounting-saved')), findsNothing);
  });

  testWidgets('the card carries no PIN field: the PIN stays per job', (tester) async {
    await pump(tester, _Bridge());
    for (final field in tester.widgetList<TextField>(find.byType(TextField))) {
      final key = (field.key as ValueKey<String>?)?.value ?? '';
      expect(key.toLowerCase(), isNot(contains('pin')));
    }
  });
}

/// Only the two accounting members are used by the card; every other member is a Fake that throws if
/// touched, so a stray bridge call in this card shows up as a failure rather than a silent pass.
class _Bridge extends Fake implements TolbaBridge {
  _Bridge({this.saved, this.saveCode});

  final PrinterAccountingVm? saved;
  final String? saveCode;
  final List<String> loads = <String>[];
  final List<Map<String, String>> saves = <Map<String, String>>[];

  @override
  Future<PrinterAccountingVm?> loadPrinterAccounting(String printerId) async {
    loads.add(printerId);
    return saved;
  }

  @override
  Future<String?> savePrinterAccounting({
    required String printerId,
    required String accountId,
    required String accountingUserId,
  }) async {
    saves.add(<String, String>{
      'printerId': printerId,
      'accountId': accountId,
      'accountingUserId': accountingUserId,
    });
    return saveCode;
  }
}
