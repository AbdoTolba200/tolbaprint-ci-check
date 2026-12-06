/// Where a printer is, and how far (spec 50.26 to 50.31). Pure Dart.
library;

import 'dart:math' as math;

/// Straight-line distance in metres (haversine). An estimate, never a route.
double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
  const r = 6371000.0;
  double rad(double d) => d * math.pi / 180;
  final dLat = rad(lat2 - lat1);
  final dLon = rad(lon2 - lon1);
  final a = math.pow(math.sin(dLat / 2), 2) +
      math.cos(rad(lat1)) * math.cos(rad(lat2)) * math.pow(math.sin(dLon / 2), 2);
  return 2 * r * math.asin(math.min(1, math.sqrt(a)));
}

/// Walking time from a straight-line distance at about 4.8 km/h. Real routes
/// are longer, so the UI always labels this as an estimate (50.28).
class WalkEstimate {
  const WalkEstimate(this.meters);
  final double meters;

  int get minutes => meters < 1 ? 0 : (meters / 80).ceil();
  bool get veryClose => meters < 30;

  /// Rounded so it does not look more exact than it is.
  int get roundedMeters => meters < 100 ? (meters / 10).round() * 10 : (meters / 50).round() * 50;
}

/// The note on a printer as the user typed it. Empty means show nothing.
class PrinterNote {
  const PrinterNote(this.text);
  factory PrinterNote.from(String? raw) => PrinterNote((raw ?? '').trim());
  final String text;
  bool get isEmpty => text.isEmpty;
}

/// For 50.26 and 50.31: ids of printers that share a vendor and model, so the
/// UI can lead with the note for exactly those. Printers with no model never
/// match each other.
Set<String> sameModelIds(
    Iterable<({String id, String vendor, String model})> printers) {
  final groups = <String, List<String>>{};
  for (final p in printers) {
    final model = p.model.trim().toLowerCase();
    if (model.isEmpty) continue;
    groups
        .putIfAbsent('${p.vendor.trim().toLowerCase()}|$model', () => [])
        .add(p.id);
  }
  return {
    for (final g in groups.values)
      if (g.length > 1) ...g,
  };
}

enum LocationAskState { notAsked, denied, granted }

/// 50.30: the location permission is asked only when the user first uses the
/// distance feature, and the reason is shown in that same moment. [use] says
/// what the UI must do next.
class LocationPermissionGate {
  LocationPermissionGate({this.state = LocationAskState.notAsked});

  LocationAskState state;
  bool _explained = false;

  /// `explain`: show the reason, then call [accept] or [decline].
  /// `use`: permission is already granted. `skip`: user said no, do not nag.
  String use() {
    switch (state) {
      case LocationAskState.granted:
        return 'use';
      case LocationAskState.denied:
        return 'skip';
      case LocationAskState.notAsked:
        _explained = true;
        return 'explain';
    }
  }

  /// The user accepted the reason. Only now may the system prompt open.
  /// [request] returns whether the OS granted it.
  Future<bool> accept(Future<bool> Function() request) async {
    if (!_explained) return false;
    final ok = await request();
    state = ok ? LocationAskState.granted : LocationAskState.denied;
    return ok;
  }

  void decline() {
    state = LocationAskState.denied;
  }
}

/// Where the user set one printer (spec 50.27). Saved on the host, so the
/// distance survives the screen it was set on.
class DevicePlace {
  const DevicePlace({
    required this.printerId,
    required this.lat,
    required this.lon,
    this.label,
  });

  factory DevicePlace.fromMap(Map<String, dynamic> m) => DevicePlace(
        printerId: m['printerId']?.toString() ?? '',
        lat: (m['lat'] as num?)?.toDouble() ?? 0,
        lon: (m['lon'] as num?)?.toDouble() ?? 0,
        label: (m['label']?.toString().trim().isEmpty ?? true)
            ? null
            : m['label'].toString().trim(),
      );

  final String printerId;
  final double lat;
  final double lon;
  final String? label;

  /// A coordinate outside the real range is not a place, and a distance
  /// measured from it would be a number the user believes.
  bool get isValid =>
      printerId.isNotEmpty &&
      lat.isFinite &&
      lon.isFinite &&
      lat.abs() <= 90 &&
      lon.abs() <= 180;
}

/// The phone's own last known fix, with how rough it is (spec 50.28).
class DeviceLocation {
  const DeviceLocation({
    required this.lat,
    required this.lon,
    this.accuracyM,
    this.atMs,
  });

  factory DeviceLocation.fromMap(Map<String, dynamic> m) => DeviceLocation(
        lat: (m['lat'] as num?)?.toDouble() ?? 0,
        lon: (m['lon'] as num?)?.toDouble() ?? 0,
        accuracyM: (m['accuracyM'] as num?)?.toDouble(),
        atMs: (m['atMs'] as num?)?.toInt(),
      );

  final double lat;
  final double lon;
  final double? accuracyM;
  final int? atMs;

  bool get isValid => lat.isFinite && lon.isFinite && lat.abs() <= 90 && lon.abs() <= 180;
}
