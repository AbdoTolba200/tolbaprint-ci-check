import 'package:flutter/material.dart';

class SectionHeader extends StatelessWidget {
  const SectionHeader({super.key, required this.title, this.subtitle, this.subtitleWidget, this.trailing});

  final String title;
  final String? subtitle;

  /// A subtitle that carries its own bidi direction (a value that can be
  /// Arabic, English, or both). Takes the place of [subtitle] when given.
  final Widget? subtitleWidget;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(title, style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800)),
              if (subtitleWidget != null || subtitle != null) ...[
                const SizedBox(height: 4),
                subtitleWidget ??
                    Text(subtitle!,
                        style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: Theme.of(context).hintColor)),
              ],
            ],
          ),
        ),
        if (trailing != null) trailing!,
      ],
    );
  }
}
