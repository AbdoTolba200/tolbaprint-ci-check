import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// A printer the catalog identified but whose profile is not downloaded. The panel must say what it knows, show the
/// silhouette, and not borrow anything to look richer: no photo, no hotspot dots, no part number.
void main() {
  PrinterSummaryVm identityOnlyPrinter() => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'HP Smart Tank 7301',
        'vendor': 'HP',
        'model': 'HP Smart Tank 7301',
        'catalogMatchType': 'identity_only',
        'catalogDisplayLabel': 'HP Smart Tank 7301',
        'catalogMatchConfidence': 0,
        'imageUrl': '',
      });

  VisualProfileVm noProfile() => VisualProfileVm.fromMap({
        'ok': true,
        'printerId': 'p1',
        'image': {
          'localPath': null,
          'remoteUrl': null,
          'source': 'none',
          'isVerifiedModel': false,
          'isRepresentative': false,
          'label': 'HP Smart Tank 7301',
          'showImage': false,
          'placeholder': 'generic_printer_silhouette',
          'placeholderLabelEn': 'No verified photo of this model',
          'placeholderLabelAr': 'لا توجد صورة موثّقة لهذا الطراز',
        },
        'modelProfile': {
          'id': '',
          'matched': false,
          'matchMethod': 'none',
          'layoutQuality': 'none',
          'dataQuality': 'generic',
        },
        'components': const [],
      });

  testWidgets('the profile-less canvas shows the silhouette and invents nothing', (tester) async {
    tester.view.physicalSize = const Size(900, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(
        body: ListView(children: [
          PrinterVisualPanel(printer: identityOnlyPrinter(), profile: noProfile()),
        ]),
      ),
    ));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    expect(find.text('No verified photo of this model'), findsOneWidget);
    expect(find.textContaining('%'), findsNothing, reason: 'no score and no percentage may appear');
  });

  testWidgets('the legacy path for the same row invents nothing either', (tester) async {
    tester.view.physicalSize = const Size(900, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(
        body: ListView(children: [
          PrinterVisualPanel(printer: identityOnlyPrinter()),
        ]),
      ),
    ));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    expect(find.textContaining('لم يصلنا جواب عن صورة'), findsOneWidget);
  });
}
