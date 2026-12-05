import 'dart:io' show File;

import 'package:flutter/material.dart';

import '../models/still_photo.dart';

/// Shows a saved still with four draggable corners. It only reports the
/// rectangle (in fractions of the photo) through [onChanged]; cropping the file
/// is [cropStillToFile]'s job. [aspect] is the photo's real width / height from
/// the host, so the drawn photo and the rectangle line up without decoding it.
class StillCropper extends StatelessWidget {
  const StillCropper({
    super.key,
    required this.path,
    required this.aspect,
    required this.crop,
    required this.onChanged,
    this.unreadableLabel = '',
  });

  final String path;
  final double aspect;
  final CropRect crop;
  final ValueChanged<CropRect> onChanged;
  final String unreadableLabel;

  static const double _handle = 44;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, c) {
      var w = c.maxWidth;
      var h = w / aspect;
      if (c.hasBoundedHeight && h > c.maxHeight) {
        h = c.maxHeight;
        w = h * aspect;
      }
      Widget corner(CropCorner which, String name, double cx, double cy) {
        return Positioned(
          left: cx * w - _handle / 2,
          top: cy * h - _handle / 2,
          width: _handle,
          height: _handle,
          child: GestureDetector(
            key: Key('cropper.corner.$name'),
            behavior: HitTestBehavior.opaque,
            onPanUpdate: (d) => onChanged(crop.moveCorner(which, d.delta.dx / w, d.delta.dy / h)),
            child: Center(
              child: Container(
                width: 18,
                height: 18,
                decoration: BoxDecoration(
                  color: Colors.white,
                  shape: BoxShape.circle,
                  border: Border.all(color: Theme.of(context).colorScheme.primary, width: 3),
                ),
              ),
            ),
          ),
        );
      }

      return Center(
        child: SizedBox(
          width: w,
          height: h,
          child: Stack(
            clipBehavior: Clip.none,
            children: [
              Positioned.fill(
                child: Image.file(
                  File(path),
                  key: const Key('cropper.image'),
                  fit: BoxFit.fill,
                  errorBuilder: (_, __, ___) => Center(child: Text(unreadableLabel)),
                ),
              ),
              Positioned.fill(
                child: IgnorePointer(
                  child: CustomPaint(
                    painter: _ShadePainter(crop, Theme.of(context).colorScheme.primary),
                  ),
                ),
              ),
              corner(CropCorner.topLeft, 'tl', crop.left, crop.top),
              corner(CropCorner.topRight, 'tr', crop.right, crop.top),
              corner(CropCorner.bottomLeft, 'bl', crop.left, crop.bottom),
              corner(CropCorner.bottomRight, 'br', crop.right, crop.bottom),
            ],
          ),
        ),
      );
    });
  }
}

class _ShadePainter extends CustomPainter {
  _ShadePainter(this.crop, this.color);
  final CropRect crop;
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final r = Rect.fromLTRB(
      crop.left * size.width,
      crop.top * size.height,
      crop.right * size.width,
      crop.bottom * size.height,
    );
    final shade = Path()
      ..addRect(Offset.zero & size)
      ..addRect(r)
      ..fillType = PathFillType.evenOdd;
    canvas.drawPath(shade, Paint()..color = const Color(0x88000000));
    canvas.drawRect(
      r,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2
        ..color = color,
    );
  }

  @override
  bool shouldRepaint(_ShadePainter old) => old.crop != crop || old.color != color;
}
