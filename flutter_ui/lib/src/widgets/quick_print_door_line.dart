import 'package:flutter/material.dart';

import '../screens/quick_print_door_words.dart';
import '../theme/app_theme.dart';

/// Row 51.61, and 51.122: the quick-print door's refusal, said on the screen the person landed on.
///
/// The door decides (the host asks QuickPrintDoor, which reads the tile's own answer) and this only words it, in
/// the language on screen. It is a line and not a dialog: the person arrived by pressing the widget, so the screen
/// they land on is where the answer belongs. It clears itself when a launch arrives without a refusal, so a stale
/// line cannot outlive the door that made it.
///
/// It lives here rather than in one screen because the flow has two first screens. A launch with no document
/// opens the document step and one with a document already loaded opens the setup step, and until 51.122 only the
/// document step drew this line - so a refused quick print that landed on setup let the person choose settings for
/// a job the door had already refused, and said why two steps later.
class QuickPrintDoorLine extends StatelessWidget {
  const QuickPrintDoorLine({super.key, this.topPadding = 8});

  /// Space above the line. Zero where the caller already spaced it.
  final double topPadding;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return ValueListenableBuilder<QuickPrintDoorRefusal?>(
      valueListenable: quickPrintDoorRefusal,
      builder: (context, refusal, _) {
        final text = quickPrintDoorRefusalText(lang, refusal);
        if (text == null) return const SizedBox.shrink();
        return Padding(
          padding: EdgeInsets.only(top: topPadding),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Icon(Icons.info_outline_rounded, size: 18, color: TolbaColors.warning),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  text,
                  key: const ValueKey('quick-print-door-line'),
                  style: const TextStyle(fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}
