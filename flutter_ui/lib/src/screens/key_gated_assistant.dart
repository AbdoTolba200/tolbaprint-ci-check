import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';
import 'ai_assistant_screen.dart';
import 'brain_strings.dart';
import '../dialect/dialect_rebuild.dart';

/// The question screen is only reachable with a saved cloud key. Without one
/// the user sees a short note and a button to Settings, never the screen.
/// The key status is read each time the section opens, so removing the key
/// closes the screen immediately.
class KeyGatedAssistant extends StatefulWidget {
  const KeyGatedAssistant({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<KeyGatedAssistant> createState() => _KeyGatedAssistantState();
}

class _KeyGatedAssistantState extends State<KeyGatedAssistant> with DialectRebuild<KeyGatedAssistant> {
  late final Future<bool> _hasKey = _load();

  Future<bool> _load() async {
    try {
      final status = await widget.bridge.getAiKeyStatus().timeout(const Duration(seconds: 5));
      return status.ok && status.hasKey;
    } catch (_) {
      return false;
    }
  }

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<bool>(
      future: _hasKey,
      builder: (context, snap) {
        if (snap.connectionState != ConnectionState.done) {
          return const Center(child: CircularProgressIndicator());
        }
        if (snap.data == true) {
          return AiAssistantScreen(bridge: widget.bridge, setSection: widget.setSection);
        }
        final lang = Localizations.localeOf(context).languageCode;
        return Center(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(bs(lang, 'ask.needKey'), textAlign: TextAlign.center),
                const SizedBox(height: 16),
                FilledButton(
                  key: const Key('ask-open-settings'),
                  onPressed: () => widget.setSection(AppSection.settings),
                  child: Text(bs(lang, 'ask.openSettings')),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}
