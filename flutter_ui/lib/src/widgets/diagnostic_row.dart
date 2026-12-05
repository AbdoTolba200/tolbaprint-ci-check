import 'package:flutter/material.dart';

import '../models/app_models.dart';
import 'status_chip.dart';
import 'bidi_text.dart';

class DiagnosticRow extends StatelessWidget {
  const DiagnosticRow({super.key, required this.item});

  final DiagnosticVm item;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  BidiText(item.title, style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800)),
                  const SizedBox(height: 4),
                  BidiText(item.summary, style: Theme.of(context).textTheme.bodyMedium),
                  const SizedBox(height: 8),
                  BidiText(item.technicalValue, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Theme.of(context).hintColor)),
                ],
              ),
            ),
            const SizedBox(width: 12),
            StatusChip(label: item.status, kind: item.status),
          ],
        ),
      ),
    );
  }
}
