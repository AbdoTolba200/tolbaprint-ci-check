import 'package:flutter/material.dart';

import '../models/document_identity_words.dart';

/// The one warning line a job row shows about the document its file was made from.
///
/// It says nothing when there is nothing to say: an empty code is the absence of a statement, never a
/// confirmation, so a row that was never checked draws no line rather than a reassuring one. A code this
/// build has no words for still draws a line - "the app could not check the document this job printed" -
/// because silence there would read as an all-clear, which is the failure this line exists to avoid.
class DocumentCheckLine extends StatelessWidget {
  const DocumentCheckLine({
    super.key,
    required this.code,
    required this.localeName,
  });

  /// The code the host recorded for this job, or empty when none was.
  final String code;

  /// 'ar' or 'en'. Anything else reads as Arabic, like the rest of the app.
  final String localeName;

  @override
  Widget build(BuildContext context) {
    // Two guards cover the same case, on purpose: this one and the null documentIdentityWarning returns for a
    // string that is not a code. The widget test for "no code draws nothing" is therefore pinned to the PAIR,
    // not to either line - removing one of them alone leaves the test green, and only removing both turns it
    // red. Anyone deleting one of these should know that before they trust the test to have caught it.
    if (code.trim().isEmpty) return const SizedBox.shrink();
    final line = documentIdentityWarning(localeName, code);
    if (line == null || line.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 6),
      child: Text(
        line,
        style: TextStyle(
          fontSize: 12,
          color: Theme.of(context).colorScheme.onSurface.withValues(alpha: 0.6),
        ),
      ),
    );
  }
}
