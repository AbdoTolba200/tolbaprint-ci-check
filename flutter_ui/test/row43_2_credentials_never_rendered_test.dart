import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_credentials_card.dart';

/// Row 43.2: a printer credential is stored encrypted and never rendered back.
///
/// The storage half is Kotlin and already covered: CredentialVaultTest (prefix format, randomised
/// ciphertext, legacy plaintext passthrough, key invalidation), ExportRedactionTest (no plaintext
/// and no ciphertext in a backup, credential re-encrypted on restore), Row22_1VaultAndLogTest.
///
/// What nothing covered is the other half of the sentence: the screen. The card is the only place a
/// credential is typed, and it must show a saved state rather than the value, even if a host payload
/// ever carried one. app_models.dart:122 states the rule ("the password itself never crosses the
/// bridge"); these tests hold the card to it.
void main() {
  const secret = 'hunter2-plaintext';
  const cipher = 'enc:v1:AAAABBBBCCCCDDDD';

  Future<void> pump(WidgetTester tester, Map<String, dynamic> map, String lang) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrinterCredentialsCard(
            bridge: TolbaBridge(),
            printer: PrinterSummaryVm.fromMap(map),
          ),
        ),
      ),
    ));
    await tester.pump();
  }

  /// Nothing on screen may carry [needle], in a Text or inside a field's controller.
  void expectNothingRendered(WidgetTester tester, String needle) {
    for (final text in tester.widgetList<Text>(find.byType(Text))) {
      final rendered = text.data ?? text.textSpan?.toPlainText() ?? '';
      expect(rendered, isNot(contains(needle)));
    }
    for (final field in tester.widgetList<EditableText>(find.byType(EditableText))) {
      expect(field.controller.text, isNot(contains(needle)));
    }
  }

  String passwordFieldText(WidgetTester tester) => tester
      .widget<TextField>(find.byKey(const ValueKey('credentials-password')))
      .controller!
      .text;

  testWidgets('a saved credential shows a saved state, and the field stays empty', (tester) async {
    await pump(
      tester,
      {
        'id': 'p1',
        'authRequired': true,
        'hasSavedCredentials': true,
        'authUser': 'admin',
        // A host that ever sent these would be the leak. The card must render neither.
        'authPassword': secret,
        'encryptedPassword': cipher,
      },
      'en',
    );

    expect(passwordFieldText(tester), isEmpty);
    // The username is not a secret, and seeing it proves the fields are wired: the empty password
    // is a decision, not a field that failed to populate.
    expect(
      tester.widget<TextField>(find.byKey(const ValueKey('credentials-user'))).controller!.text,
      'admin',
    );
    expect(find.textContaining('A login is saved (encrypted)'), findsOneWidget);
    expect(find.textContaining('New password (leave empty to keep the saved one)'), findsOneWidget);
    expectNothingRendered(tester, secret);
    expectNothingRendered(tester, 'enc:v1:');
  });

  testWidgets('the same holds in Arabic', (tester) async {
    await pump(
      tester,
      {
        'id': 'p1',
        'authRequired': true,
        'hasSavedCredentials': true,
        'authUser': 'admin',
        'authPassword': secret,
      },
      'ar',
    );

    expect(passwordFieldText(tester), isEmpty);
    expect(find.textContaining('في بيانات محفوظة'), findsOneWidget);
    expectNothingRendered(tester, secret);
  });

  testWidgets('the saved state follows hasSavedCredentials, not the payload carrying a password',
      (tester) async {
    await pump(
      tester,
      {
        'id': 'p1',
        'authRequired': true,
        'hasSavedCredentials': false,
        // Same payload as the saved case, minus the flag: the screen must not claim a login exists.
        'authPassword': secret,
        'authUser': '',
      },
      'en',
    );

    expect(passwordFieldText(tester), isEmpty);
    expect(find.textContaining('No login saved'), findsOneWidget);
    expect(find.textContaining('A login is saved'), findsNothing);
    expectNothingRendered(tester, secret);
  });
}
