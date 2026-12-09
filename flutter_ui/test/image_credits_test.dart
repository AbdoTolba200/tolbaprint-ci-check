import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/catalogue_credits.dart';
import 'package:tolbaprint_flutter_ui/src/screens/image_credits_screen.dart';

/// The credits surface is a licence condition, not decoration: clause 1 requires the database-right notice published
/// conspicuously on each copy and the licence travelling with the content, and the Fair Use Policy requires the "AS IS"
/// disclaimer explicitly. These tests hold the exact strings and the reachability, so a later tidy-up cannot quietly
/// paraphrase them or bury the screen.
void main() {
  Widget wrap(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: child,
      );

  test('the notice is the exact string the licence asks for', () {
    expect(kIcecatDatabaseRightNotice, 'Database Right data-sheet 2026 Icecat. All rights reserved.');
  });

  test('the licence text is the licence, not a summary', () {
    // Distinctive sentences from clauses 1, 2(b), 5, 7 and 10, and the version line.
    expect(kIcecatOpenContentLicense, contains('You may copy and distribute exact replicas of the OIC'));
    expect(kIcecatOpenContentLicense, contains('to be licensed as a whole at no charge to all third parties'));
    expect(kIcecatOpenContentLicense, contains('THERE IS NO WARRANTY FOR THE OIC'));
    expect(kIcecatOpenContentLicense, contains('you will register for a free Open Icecat account'));
    expect(kIcecatOpenContentLicense, contains('machine learning training'));
    expect(kIcecatOpenContentLicense, contains('Version 1.4, February 11, 2026'));
    // A summary would be short; the licence is not.
    expect(kIcecatOpenContentLicense.length, greaterThan(4000));
  });

  test('the attribution line carries the notice, so a picture and its credit cannot disagree', () {
    final line = icecatPhotoAttribution(
      sourceTitle: 'Icecat open catalogue',
      tiedBy: 'DCP-L2530DW',
      checkedAt: '2026-12-09',
    );
    expect(line, contains('DCP-L2530DW'));
    expect(line, contains('2026-12-09'));
    expect(line, contains(kIcecatDatabaseRightNotice));
    // Nothing is invented when a field is missing: the sentence stays whole, the missing part does not.
    expect(
      icecatPhotoAttribution(sourceTitle: 'Icecat open catalogue', tiedBy: null, checkedAt: null),
      'Icecat open catalogue. $kIcecatDatabaseRightNotice',
    );
  });

  testWidgets('the screen shows the notice, the disclaimer, the licence and the sources', (tester) async {
    // The licence card sits below the fold; a tall surface builds it so the assertions see the real widgets.
    tester.view.physicalSize = const Size(1200, 7000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(wrap(const ImageCreditsScreen()));
    await tester.pump();

    expect(find.text(kIcecatDatabaseRightNotice), findsOneWidget);
    expect(find.textContaining('AS IS'), findsWidgets);
    expect(find.textContaining('Version 1.4, February 11, 2026'), findsOneWidget);
    expect(find.text(kIcecatLicenseSourceUrl), findsOneWidget);
    expect(find.text(kIcecatFairUseSourceUrl), findsOneWidget);
    // It says what this build does not bundle, rather than implying the photographs are inside the app.
    expect(find.textContaining('لا يحمل التطبيق أي صورة'), findsOneWidget);
  });

  testWidgets('the tile opens the screen', (tester) async {
    await tester.pumpWidget(wrap(const Scaffold(body: ImageCreditsTile())));
    await tester.tap(find.text('الصور والتراخيص'));
    await tester.pumpAndSettle();
    expect(find.byType(ImageCreditsScreen), findsOneWidget);
    expect(find.text(kIcecatDatabaseRightNotice), findsOneWidget);
  });
}
