import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// 46.1: the host decides whether an image may be drawn at all, and which image that is. Before this the panel
/// decided for itself from the path it was handed, so a photo the host could not vouch for was drawn anyway.
void main() {
  PrinterSummaryVm printer() => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'imageUrl': '',
      });

  VisualProfileVm profileWith(Map<String, dynamic> image) => VisualProfileVm.fromMap({
        'ok': true,
        'printerId': 'p1',
        'image': image,
        'components': const [],
      });

  test('an image the host will not vouch for is not renderable, whatever path came with it', () {
    final vm = PviImageVm.fromMap({
      'localPath': '/tmp/model.png',
      'remoteUrl': 'https://example.test/model.png',
      'source': 'official',
      'showImage': false,
      'placeholder': 'generic_printer_silhouette',
      'placeholderLabelAr': 'لا توجد صورة موثّقة لهذا الطراز',
      'placeholderLabelEn': 'No verified photo of this model',
    });
    expect(vm.showImage, isFalse);
    expect(vm.hasRenderableImage, isFalse);
    expect(vm.placeholder, 'generic_printer_silhouette');
  });

  test('a host that predates the flag keeps its images', () {
    final vm = PviImageVm.fromMap({'localPath': '/tmp/model.png', 'source': 'official'});
    expect(vm.showImage, isNull);
    expect(vm.hasRenderableImage, isTrue);
  });

  test('the placeholder label follows the language the app is in', () {
    final vm = PviImageVm.fromMap({
      'showImage': false,
      'placeholderLabelAr': 'لا توجد صورة موثّقة لهذا الطراز',
      'placeholderLabelEn': 'No verified photo of this model',
    });
    expect(vm.placeholderLabelFor('ar'), 'لا توجد صورة موثّقة لهذا الطراز');
    expect(vm.placeholderLabelFor('en'), 'No verified photo of this model');
    expect(PviImageVm.fromMap({'showImage': false}).placeholderLabelFor('ar'), isNull);
  });

  testWidgets('the canvas shows the host placeholder instead of the image it was told to hide', (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: ListView(
            children: [
              PrinterVisualPanel(
                printer: printer(),
                profile: profileWith({
                  'localPath': '/tmp/model.png',
                  'source': 'official',
                  'showImage': false,
                  'placeholder': 'generic_printer_silhouette',
                  'placeholderLabelEn': 'No verified photo of this model',
                  'placeholderLabelAr': 'لا توجد صورة موثّقة لهذا الطراز',
                }),
              ),
            ],
          ),
        ),
      ),
    );
    await tester.pump();
    expect(find.text('No verified photo of this model'), findsOneWidget);
    expect(find.byType(Image), findsNothing);
    expect(find.text('No verified photo of this model'), findsOneWidget);
  });
}
