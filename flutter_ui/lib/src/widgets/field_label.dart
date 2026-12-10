import 'package:flutter/material.dart';

/// The line box a field label needs, in ems.
///
/// Flutter's InputDecorator merges the decoration's labelStyle and then applies `.copyWith(height: 1)`
/// to it, for the inline and the floating label alike (input_decorator.dart), so no theme labelStyle
/// can widen the label's line box. At 1.0 that box is exactly the font size, and Cairo's Arabic needs
/// about 1.86em for its ascenders and its tails: the ink is cut at the field's border. Handing the
/// decorator a label widget with its own height is the only lever the framework leaves, and the
/// decorator sizes the notch from the label it is given.
const double kFieldLabelLineHeight = 1.9;

/// A label for [InputDecoration.label], with a line box that fits its own font.
///
/// Every field label in the app goes through this one function. `field_label_ratchet_test.dart`
/// reads the source and fails on a bare `labelText:` anywhere else, so a new field cannot quietly
/// bring the cut back.
/// [style] carries whatever the field already used for weight or colour; the line height is set
/// here and always wins, because a style that brought its own height is the bug this fixes.
Widget fieldLabel(String text, {TextStyle? style}) => Text(
      text,
      style: (style ?? const TextStyle()).copyWith(height: kFieldLabelLineHeight),
    );
