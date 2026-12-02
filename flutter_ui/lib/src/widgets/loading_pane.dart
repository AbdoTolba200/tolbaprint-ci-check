import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Full-pane loading state: spinner plus a short sentence saying what is
/// being loaded. Replaces bare centered spinners so the wait is explained and
/// screen readers get the same sentence. Shows no fake percentage.
class LoadingPane extends StatelessWidget {
  const LoadingPane({super.key, required this.arLabel, required this.enLabel});

  final String arLabel;
  final String enLabel;

  @override
  Widget build(BuildContext context) {
    final ar = Localizations.localeOf(context).languageCode == 'ar';
    final text = ar ? arLabel : enLabel;
    return Center(
      child: Semantics(
        container: true,
        liveRegion: true,
        label: text,
        child: ExcludeSemantics(
          child: Padding(
            padding: const EdgeInsets.all(TolbaSpacing.xxxl),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const CircularProgressIndicator(),
                const SizedBox(height: TolbaSpacing.lg),
                Text(
                  text,
                  textAlign: TextAlign.center,
                  style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                        color: Theme.of(context).colorScheme.onSurfaceVariant,
                      ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
