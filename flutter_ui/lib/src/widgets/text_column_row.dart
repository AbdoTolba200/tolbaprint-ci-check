import 'dart:math' as math;

import 'package:flutter/material.dart';

/// The narrowest a text column is allowed to get inside [TextColumnRow].
///
/// Below roughly this width, Arabic and Latin words stop wrapping at word
/// boundaries and start breaking one character per line, which reads as a
/// broken screen rather than a long name.
const double kTextColumnMinWidth = 120;

/// A row that lays out one text column beside leading content and trailing
/// content, and guarantees the text column a floor.
///
/// The defect this exists to stop: a Row whose text column is Expanded while a
/// sibling takes a fixed or intrinsic width. The text then gets whatever is
/// left — often a few dozen pixels — and a long printer or document name breaks
/// one character per line. Three screens had that shape; the rule lives here
/// now so the next screen inherits it instead of rediscovering it.
///
/// Leading content is fixed by contract: a Row cannot measure a sibling before
/// laying it out, so the caller declares the width it occupies in
/// [leadingWidth]. Trailing content is clamped to whatever the text floor
/// leaves, so it shrinks instead of squeezing the text. In debug builds an
/// assertion fires when the declared fixed content leaves the text below its
/// floor, which is the moment to fix the layout rather than shrink the words.
class TextColumnRow extends StatelessWidget {
  const TextColumnRow({
    super.key,
    required this.text,
    this.leading = const <Widget>[],
    this.leadingWidth = 0,
    this.trailing = const <Widget>[],
    this.minTextWidth = kTextColumnMinWidth,
    this.crossAxisAlignment = CrossAxisAlignment.start,
    this.gap = 0,
    this.trailingGap = 8,
    this.trailingAxis = Axis.vertical,
  });

  /// The text column. Give it `maxLines` and `TextOverflow.ellipsis`; this row
  /// guarantees it width, not height.
  final Widget text;

  /// Content before the text, laid out at its natural size.
  final List<Widget> leading;

  /// Total width [leading] occupies, its own gaps included. Declared by the
  /// caller because a Row cannot measure a sibling first.
  final double leadingWidth;

  /// Content after the text, stacked in a column and clamped so it can never
  /// take the text below [minTextWidth].
  final List<Widget> trailing;

  /// The floor the text column keeps. Lower it deliberately, never to make a
  /// long word fit.
  final double minTextWidth;

  final CrossAxisAlignment crossAxisAlignment;

  /// Gap between the leading content and the text column.
  final double gap;

  /// Gap between the text column and the trailing content.
  final double trailingGap;

  /// How [trailing] is arranged. Vertical stacks badges and chips; horizontal
  /// puts them in a row, as a price field and its button need.
  final Axis trailingAxis;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final rowWidth = constraints.maxWidth;
        final leadWidth = leading.isEmpty ? 0.0 : leadingWidth + gap;
        final spaceForTextAndTrailing = rowWidth - leadWidth;
        final trailingBudget = trailing.isEmpty ? 0.0 : trailingGap;
        final trailingMax =
            math.max(0.0, spaceForTextAndTrailing - minTextWidth - trailingBudget);

        assert(
          spaceForTextAndTrailing >= minTextWidth,
          'TextColumnRow: fixed content leaves '
          '${spaceForTextAndTrailing.toStringAsFixed(0)}px for the text, below '
          'the ${minTextWidth.toStringAsFixed(0)}px floor. Reduce the fixed '
          'content, or lower minTextWidth on purpose and say why.',
        );

        return Row(
          crossAxisAlignment: crossAxisAlignment,
          children: [
            ...leading,
            if (leading.isNotEmpty) SizedBox(width: gap),
            Expanded(child: text),
            if (trailing.isNotEmpty) ...[
              SizedBox(width: trailingGap),
              ConstrainedBox(
                constraints: BoxConstraints(maxWidth: trailingMax),
                // Horizontal trailing children keep the width they ask for: a
                // price field has to stay wide enough to show its label. If the
                // group ever needs more than the text floor leaves, the whole
                // group scales down instead of overflowing, and the assert above
                // has already said the layout needs room.
                child: trailingAxis == Axis.horizontal
                    ? FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: AlignmentDirectional.centerEnd,
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: trailing,
                        ),
                      )
                    : Column(
                        mainAxisSize: MainAxisSize.min,
                        crossAxisAlignment: CrossAxisAlignment.end,
                        children: trailing,
                      ),
              ),
            ],
          ],
        );
      },
    );
  }
}

/// Width of [text] on one line, including the horizontal padding a pill adds.
///
/// The measuring half of the rule [TextColumnRow] enforces: a layout that has to
/// decide whether two things fit needs their real widths, not a guess.
double textLineWidth(BuildContext context, String text, TextStyle style,
    {double horizontalPadding = 0}) {
  if (text.isEmpty) return 0;
  final painter = TextPainter(
    text: TextSpan(text: text, style: style),
    textDirection: Directionality.of(context),
    textScaler: MediaQuery.textScalerOf(context),
    maxLines: 1,
  )..layout();
  return painter.width + horizontalPadding;
}

/// Width of the longest word in [text]: the least room that lets it wrap between
/// words instead of inside one.
double longestWordWidth(BuildContext context, String text, TextStyle style) {
  if (text.isEmpty) return 0;
  final painter = TextPainter(
    text: TextSpan(text: text, style: style),
    textDirection: Directionality.of(context),
    textScaler: MediaQuery.textScalerOf(context),
  )..layout();
  return painter.minIntrinsicWidth;
}
