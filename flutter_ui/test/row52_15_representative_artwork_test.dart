import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// Row 52.15: generic artwork is never presented as this model's own picture.
///
/// The row's letter asked for a drawing labelled as a representative drawing.
/// The owner then rejected drawn printers outright on 2026-12-09, so the rule
/// this test holds is the later one: a representative image is not renderable at
/// all, whatever path came with it, and a host that said no image keeps it off
/// screen. The label path that remains is the host's own placeholder label,
/// which is what the slot says instead of a picture.
///
/// What must turn these red: removing `!isRepresentative` or `showImage != false`
/// from PviImageVm.hasRenderableImage, or making the placeholder label prefer the
/// wrong language.
void main() {
  PviImageVm image({
    String? localPath,
    String? remoteUrl,
    String source = 'representative',
    bool representative = false,
    bool? showImage,
    String? labelAr,
    String? labelEn,
  }) =>
      PviImageVm(
        localPath: localPath,
        remoteUrl: remoteUrl,
        source: source,
        matchConfidence: null,
        isVerifiedModel: false,
        isRepresentative: representative,
        label: '',
        showImage: showImage,
        placeholderLabelAr: labelAr,
        placeholderLabelEn: labelEn,
      );

  group('nothing generic reaches the frame', () {
    test('a representative image is not renderable even with a local file', () {
      final vm = image(localPath: '/cache/zd420-generic.png', representative: true);
      expect(vm.hasRenderableImage, isFalse);
    });

    test('a host that said no image keeps it off screen whatever path came with it', () {
      final vm = image(localPath: '/cache/zd420.png', remoteUrl: 'https://x.example/a.png', showImage: false);
      expect(vm.hasRenderableImage, isFalse);
    });

    test('a verified model photo is renderable, so the rule above is a refusal and not a blank slot', () {
      expect(image(localPath: '/cache/zd420.png', source: 'official').hasRenderableImage, isTrue);
      expect(image(remoteUrl: 'https://x.example/a.png', source: 'official').hasRenderableImage, isTrue);
    });

    test('no path and no url is no picture', () {
      expect(image(source: 'official').hasRenderableImage, isFalse);
      expect(image(localPath: '', remoteUrl: '', source: 'official').hasRenderableImage, isFalse);
    });
  });

  group('what the slot says instead', () {
    test('the host label is used in the language the app is in', () {
      final vm = image(labelAr: 'رسم توضيحي', labelEn: 'Representative drawing');
      expect(vm.placeholderLabelFor('ar'), 'رسم توضيحي');
      expect(vm.placeholderLabelFor('en'), 'Representative drawing');
    });

    test('a host that sent one language is still readable in the other', () {
      expect(image(labelEn: 'Representative drawing').placeholderLabelFor('ar'), 'Representative drawing');
      expect(image(labelAr: 'رسم توضيحي').placeholderLabelFor('en'), 'رسم توضيحي');
    });

    test('no label from the host is null, never an invented word', () {
      expect(image().placeholderLabelFor('ar'), isNull);
      expect(image(labelAr: '  ', labelEn: ' ').placeholderLabelFor('en'), isNull);
    });
  });
}
