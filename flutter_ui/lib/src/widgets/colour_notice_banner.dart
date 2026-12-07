import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/capability_summary.dart';
import 'colour_notice_line.dart';

/// Row 50.81, mounted: the colour notice for the printer this job is going to.
///
/// It reads the two facts the sentence needs from the places that already hold them - the document's
/// colour need from the preview payload, and the printer's confirmed colour capability from the
/// getPrinterCapabilities answer - and draws nothing at all until both have answered. The sentence
/// itself and the rule that decides whether it is owed stay in [ColourNoticeLine] and [ColourNotice].
///
/// Stateful for one reason: the capabilities answer is read once per printer and re-read when the
/// bridge says the capabilities changed, rather than on every rebuild.
class ColourNoticeBanner extends StatefulWidget {
  const ColourNoticeBanner({
    super.key,
    required this.bridge,
    required this.locale,
    this.capabilitiesOverride,
  });

  final TolbaBridge bridge;
  final String locale;

  /// Test hook: a payload to use instead of reading from the bridge.
  final Future<Map<String, dynamic>?> Function()? capabilitiesOverride;

  @override
  State<ColourNoticeBanner> createState() => _ColourNoticeBannerState();
}

class _ColourNoticeBannerState extends State<ColourNoticeBanner> {
  String? _printerId;
  Future<Map<String, dynamic>?>? _capabilities;

  @override
  void initState() {
    super.initState();
    _load();
    widget.bridge.capabilityTick.addListener(_load);
  }

  @override
  void didUpdateWidget(ColourNoticeBanner old) {
    super.didUpdateWidget(old);
    // A different printer is a different claim, so it is read again rather than reused.
    if (widget.bridge.selectedPrinterId != _printerId) _load();
  }

  @override
  void dispose() {
    widget.bridge.capabilityTick.removeListener(_load);
    super.dispose();
  }

  void _load() {
    final id = widget.bridge.selectedPrinterId;
    _printerId = id;
    if (widget.capabilitiesOverride != null) {
      _capabilities = widget.capabilitiesOverride!();
    } else if (id == null || id.isEmpty) {
      _capabilities = Future.value(null);
    } else {
      _capabilities = widget.bridge.getPrinterCapabilities(id);
    }
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) {
    final future = _capabilities;
    if (future == null) return const SizedBox.shrink();
    return FutureBuilder<Map<String, dynamic>?>(
      future: future,
      builder: (context, snap) {
        if (snap.connectionState != ConnectionState.done) return const SizedBox.shrink();
        return ColourNoticeLine(
          locale: widget.locale,
          jobWantsColour: widget.bridge.preview.documentFacts?.colourNeed,
          capabilities: buildCapabilitySummary(snap.data),
        );
      },
    );
  }
}
