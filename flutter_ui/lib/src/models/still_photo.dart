import 'dart:io' show File;
import 'dart:ui' as ui;


/// The ONE capture contract for every camera feature (printer error screen,
/// model from photo, fault reading). A caller asks the bridge for a photo with
/// `TolbaBridge.captureStillPhoto()` and gets exactly one of three answers:
///
///  * [StillPhotoStatus.saved]     a JPEG in app cache, already rotated upright
///                                 and capped at 2560 px on the long side;
///  * [StillPhotoStatus.cancelled] the user left the camera without a photo;
///  * [StillPhotoStatus.failed]    a [code] saying why (never an empty success).
///
/// Failure codes the host sends: camera_permission_denied,
/// camera_permission_denied_permanently, camera_unavailable, camera_in_progress,
/// camera_failed. The Dart side adds nothing to them except `camera_failed`
/// for an answer that does not hold a usable photo.
enum StillPhotoStatus { saved, cancelled, failed }

class StillPhotoResult {
  const StillPhotoResult._({
    required this.status,
    this.path = '',
    this.width = 0,
    this.height = 0,
    this.byteSize = 0,
    this.code = '',
    this.message = '',
  });

  const StillPhotoResult.cancelled() : this._(status: StillPhotoStatus.cancelled, code: 'camera_cancelled');

  const StillPhotoResult.failed(String code, [String message = ''])
      : this._(status: StillPhotoStatus.failed, code: code, message: message);

  final StillPhotoStatus status;
  final String path;
  final int width;
  final int height;
  final int byteSize;
  final String code;
  final String message;

  bool get isSaved => status == StillPhotoStatus.saved;

  /// Reads the host's map. A success without a path or a size is a failure:
  /// the screen must never be shown a photo that is not there.
  factory StillPhotoResult.fromHost(Map<String, dynamic>? raw) {
    if (raw == null) {
      return const StillPhotoResult.failed('camera_failed', 'The camera gave no answer.');
    }
    if (raw['ok'] == true) {
      final path = raw['path']?.toString() ?? '';
      final w = _int(raw['width']);
      final h = _int(raw['height']);
      if (path.isEmpty || w <= 0 || h <= 0) {
        return const StillPhotoResult.failed('camera_failed', 'The camera answered without a usable photo.');
      }
      return StillPhotoResult._(
        status: StillPhotoStatus.saved,
        path: path,
        width: w,
        height: h,
        byteSize: _int(raw['byteSize']),
      );
    }
    final code = raw['errorCode']?.toString() ?? '';
    if (code == 'camera_cancelled') return const StillPhotoResult.cancelled();
    return StillPhotoResult.failed(
      code.isEmpty ? 'camera_failed' : code,
      raw['errorMessage']?.toString() ?? '',
    );
  }

  static int _int(Object? v) => v is num ? v.toInt() : int.tryParse('$v') ?? 0;
}

enum CropCorner { topLeft, topRight, bottomLeft, bottomRight }

/// A crop rectangle in fractions of the photo (0..1), so it does not depend on
/// the size the photo is drawn at.
class CropRect {
  const CropRect(this.left, this.top, this.right, this.bottom);

  /// The area a user starts from: the photo without a 10% border.
  const CropRect.initial() : this(0.1, 0.1, 0.9, 0.9);

  static const double minSide = 0.08;

  final double left;
  final double top;
  final double right;
  final double bottom;

  double get width => right - left;
  double get height => bottom - top;

  /// Moves one corner by a fraction delta, keeping the rectangle inside the
  /// photo and at least [minSide] wide and high.
  CropRect moveCorner(CropCorner corner, double dx, double dy) {
    var l = left, t = top, r = right, b = bottom;
    switch (corner) {
      case CropCorner.topLeft:
        l = (l + dx).clamp(0.0, r - minSide).toDouble();
        t = (t + dy).clamp(0.0, b - minSide).toDouble();
      case CropCorner.topRight:
        r = (r + dx).clamp(l + minSide, 1.0).toDouble();
        t = (t + dy).clamp(0.0, b - minSide).toDouble();
      case CropCorner.bottomLeft:
        l = (l + dx).clamp(0.0, r - minSide).toDouble();
        b = (b + dy).clamp(t + minSide, 1.0).toDouble();
      case CropCorner.bottomRight:
        r = (r + dx).clamp(l + minSide, 1.0).toDouble();
        b = (b + dy).clamp(t + minSide, 1.0).toDouble();
    }
    return CropRect(l, t, r, b);
  }

  /// Pixel rectangle inside a [w] x [h] image. Never empty, never outside.
  ({int x, int y, int w, int h}) toPixels(int w, int h) {
    final x = (left * w).round().clamp(0, w - 1).toInt();
    final y = (top * h).round().clamp(0, h - 1).toInt();
    final pw = ((right * w).round() - x).clamp(1, w - x).toInt();
    final ph = ((bottom * h).round() - y).clamp(1, h - y).toInt();
    return (x: x, y: y, w: pw, h: ph);
  }
}

class CroppedStill {
  const CroppedStill({required this.path, required this.width, required this.height});
  final String path;
  final int width;
  final int height;
}

class StillCropException implements Exception {
  StillCropException(this.reason);
  final String reason;
  @override
  String toString() => 'StillCropException: $reason';
}

/// Crops [srcPath] to [crop] and saves the result next to it as
/// `<name>-screen.png`. Throws [StillCropException] when the source cannot be
/// read or decoded: a failed crop never returns the uncropped photo, because
/// the screen area is the only thing the later text reading may look at.
Future<CroppedStill> cropStillToFile({required String srcPath, required CropRect crop}) async {
  try {
    final bytes = await File(srcPath).readAsBytes();
    final codec = await ui.instantiateImageCodec(bytes);
    final frame = await codec.getNextFrame();
    final image = frame.image;
    final px = crop.toPixels(image.width, image.height);
    final recorder = ui.PictureRecorder();
    final canvas = ui.Canvas(recorder);
    canvas.drawImageRect(
      image,
      ui.Rect.fromLTWH(px.x.toDouble(), px.y.toDouble(), px.w.toDouble(), px.h.toDouble()),
      ui.Rect.fromLTWH(0, 0, px.w.toDouble(), px.h.toDouble()),
      ui.Paint()..filterQuality = ui.FilterQuality.high,
    );
    final out = await recorder.endRecording().toImage(px.w, px.h);
    final data = await out.toByteData(format: ui.ImageByteFormat.png);
    image.dispose();
    codec.dispose();
    if (data == null) {
      out.dispose();
      throw StillCropException('encode_failed');
    }
    final dot = srcPath.lastIndexOf('.');
    final base = dot > srcPath.lastIndexOf('/') ? srcPath.substring(0, dot) : srcPath;
    final outPath = '$base-screen.png';
    await File(outPath).writeAsBytes(data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes), flush: true);
    out.dispose();
    return CroppedStill(path: outPath, width: px.w, height: px.h);
  } on StillCropException {
    rethrow;
  } catch (e) {
    throw StillCropException('${e.runtimeType}');
  }
}
