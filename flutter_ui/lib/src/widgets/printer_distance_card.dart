import 'package:flutter/material.dart';

import '../models/printer_location.dart';
import 'printer_location_widgets.dart';

/// Spec 50.26 to 50.31: where this printer is, and how far away that is.
///
/// The user's place is the anchor and the phone's fix is the measurement, so nothing here is inferred:
/// the place is saved only after the user sets it, the location is asked for only when they first use
/// the distance, and the reason is shown in that same moment (50.30). Every number the card shows is
/// labelled an estimate, because a straight line is not a route (50.28).
class PrinterDistanceCard extends StatefulWidget {
  const PrinterDistanceCard({
    super.key,
    required this.printerId,
    required this.lang,
    required this.loadPlace,
    required this.locate,
    required this.askPermission,
    required this.savePlace,
  });

  final String printerId;
  final String lang;
  final Future<DevicePlace?> Function() loadPlace;
  final Future<DeviceLocation?> Function() locate;
  final Future<bool> Function() askPermission;
  final Future<bool> Function(DevicePlace place) savePlace;

  @override
  State<PrinterDistanceCard> createState() => _PrinterDistanceCardState();
}

class _PrinterDistanceCardState extends State<PrinterDistanceCard> {
  final LocationPermissionGate _gate = LocationPermissionGate();
  DevicePlace? _place;
  WalkEstimate? _estimate;
  String? _problem;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final p = await widget.loadPlace();
    if (!mounted) return;
    setState(() => _place = p != null && p.isValid ? p : null);
  }

  Future<void> _measure() async {
    if (_busy) return;
    final use = _gate.use();
    if (use == 'skip') return; // said no once: do not nag, and do not ask again.
    if (use == 'explain') {
      final proceed = await showLocationWhyDialog(context, widget.lang);
      if (!mounted) return;
      if (proceed != true) {
        _gate.decline();
        return;
      }
      final granted = await _gate.accept(widget.askPermission);
      if (!mounted) return;
      if (!granted) {
        setState(() => _problem = locationText(widget.lang, 'needPermission'));
        return;
      }
    }
    setState(() {
      _busy = true;
      _problem = null;
    });
    final fix = await widget.locate();
    if (!mounted) return;
    if (fix == null || !fix.isValid) {
      setState(() {
        _busy = false;
        _problem = locationText(widget.lang, 'noFix');
      });
      return;
    }
    // The anchor is the saved place when there is one; otherwise this fix is the place, saved before
    // anything is measured, so the distance the user sees is one they can come back to.
    final anchor = _place ??
        DevicePlace(printerId: widget.printerId, lat: fix.lat, lon: fix.lon);
    if (_place == null) {
      final saved = await widget.savePlace(anchor);
      if (!mounted) return;
      if (!saved) {
        setState(() {
          _busy = false;
          _problem = locationText(widget.lang, 'saveFailed');
        });
        return;
      }
    }
    setState(() {
      _busy = false;
      _place = anchor;
      _estimate = WalkEstimate(haversineMeters(anchor.lat, anchor.lon, fix.lat, fix.lon));
    });
  }

  @override
  Widget build(BuildContext context) {
    final label = _place?.label;
    return Card(
      key: const Key('distance-card'),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.place_outlined, size: 18),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    label == null
                        ? locationText(widget.lang, 'setPlace')
                        : locationText(widget.lang, 'where', {'v': label}),
                    key: const Key('distance-card-title'),
                    style: Theme.of(context).textTheme.titleSmall,
                  ),
                ),
              ],
            ),
            if (_estimate != null) ...[
              DistanceLine(estimate: _estimate!, localeName: widget.lang),
            ],
            if (_problem != null)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text(
                  _problem!,
                  key: const Key('distance-card-problem'),
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ),
            const SizedBox(height: 6),
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: TextButton.icon(
                key: const Key('distance-card-action'),
                onPressed: _busy ? null : _measure,
                icon: const Icon(Icons.my_location_rounded, size: 18),
                label: Text(
                  _busy
                      ? locationText(widget.lang, 'measuring')
                      : _place == null
                          ? locationText(widget.lang, 'setPlace')
                          : locationText(widget.lang, 'showDistance'),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
