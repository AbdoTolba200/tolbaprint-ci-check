import 'package:flutter/material.dart';

import '../models/capability_summary.dart';
import '../models/colour_notice.dart';

/// Row 50.81: the line that tells the user, in words, that a colour job will come out without
/// colour on this printer. It draws nothing at all when either side of the claim is unconfirmed.
///
/// It is a line and not a dialog on purpose: the row asks for the user to be told before printing,
/// and a sentence where the choice is made is told; a modal that must be dismissed is a wall in
/// front of a job the user has already decided to send.
class ColourNoticeLine extends StatelessWidget {
  const ColourNoticeLine({
    super.key,
    required this.locale,
    required this.jobWantsColour,
    required this.capabilities,
  });

  /// The document's colour need as the reader reported it: true colour, false mono, null not read.
  final bool? jobWantsColour;

  /// The printer's capability summary, which carries the confirmed colour fact (or none).
  final CapabilitySummary capabilities;

  final String locale;

  @override
  Widget build(BuildContext context) {
    if (!ColourNotice.shouldWarn(jobWantsColour: jobWantsColour, capabilities: capabilities)) {
      return const SizedBox.shrink();
    }
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(
            Icons.info_outline_rounded,
            size: 18,
            color: theme.colorScheme.onSurfaceVariant,
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              ColourNotice.text(locale, jobWantsColour: true),
              key: const ValueKey('colour-notice'),
              style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
            ),
          ),
        ],
      ),
    );
  }
}
