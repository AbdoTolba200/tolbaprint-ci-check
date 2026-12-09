import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import '../widgets/skeleton.dart';
import '../widgets/status_badge.dart';
import '../widgets/bidi_text.dart';

/// AI Assistant (S5) — health chip (real `aiHealthCheck`), honest explanation
/// card (`aiExplainPrinter`: confirmed vs inferred vs unknown are rendered as
/// visually distinct groups — this mapping is the product's honesty promise),
/// and a chat with gradient/glass bubbles, typing indicator and REAL error
/// reasons.
///
/// Chat history lives in [AiAssistantChatController.shared] — a cluster-local
/// controller defined in THIS file (the bridge is not ours to touch). It holds
/// per-bridge-lifetime state, so the conversation survives section switches
/// during the app session (section remounts recreate the widget, not the
/// controller).
class AiAssistantScreen extends StatefulWidget {
  const AiAssistantScreen({super.key, required this.bridge, this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection section)? setSection;

  @override
  State<AiAssistantScreen> createState() => _AiAssistantScreenState();
}

/// One chat turn. [role] is 'user' | 'assistant' — the same vocabulary the
/// `aiChat` bridge method expects in its history payload.
class AiChatTurn {
  const AiChatTurn({required this.role, required this.text});
  final String role;
  final String text;
}

/// Session-scoped chat history. Shared instance survives section switches and
/// keeps the exact history shape `aiChat` consumes. Tests can reset it via
/// [clear] before driving a fresh conversation.
class AiAssistantChatController extends ChangeNotifier {
  AiAssistantChatController._();

  static final AiAssistantChatController shared = AiAssistantChatController._();

  final List<AiChatTurn> turns = <AiChatTurn>[];

  bool get isEmpty => turns.isEmpty;

  List<Map<String, dynamic>> historyForBridge() => turns
      .map((t) => <String, dynamic>{'role': t.role, 'text': t.text})
      .toList(growable: false);

  void addUser(String text) {
    turns.add(AiChatTurn(role: 'user', text: text));
    notifyListeners();
  }

  void addAssistant(String text) {
    turns.add(AiChatTurn(role: 'assistant', text: text));
    notifyListeners();
  }

  /// Drops the last turn if it is the user's: a question that got no answer
  /// must not stay in the history, or the next call sends two user turns.
  void dropDanglingUser() {
    if (turns.isNotEmpty && turns.last.role == 'user') {
      turns.removeLast();
      notifyListeners();
    }
  }

  void clear() {
    turns.clear();
    notifyListeners();
  }
}

class _AiAssistantScreenState extends State<AiAssistantScreen> {
  /// Every AI bridge call is bounded: a hung provider must never leave the
  /// busy flags true forever (dead buttons + eternal typing indicator).
  static const Duration _aiCallTimeout = Duration(seconds: 30);

  /// Surfaced verbatim by the existing catch paths as the honest error banner.
  static const String _aiTimeoutMessage = 'AI request timed out';

  AiHealthVm? _health;
  bool _checkingHealth = false;
  String? _healthError;

  String? _selectedPrinterId;
  AiExplanationVm? _explanation;
  bool _explaining = false;
  String? _explanationError;

  final TextEditingController _inputController = TextEditingController();
  final ScrollController _chatScroll = ScrollController();
  bool _sending = false;
  String? _chatError;

  AiAssistantChatController get _chat => AiAssistantChatController.shared;

  @override
  void initState() {
    super.initState();
    _selectedPrinterId = widget.bridge.selectedPrinterId;
    _runHealthCheck(silent: true);
  }

  @override
  void dispose() {
    _inputController.dispose();
    _chatScroll.dispose();
    super.dispose();
  }

  Future<void> _runHealthCheck({bool silent = false}) async {
    // Re-entrancy guard: the silent initState probe can overlap a user tap
    // (the button disables itself only after a rebuild) — never stack two.
    if (_checkingHealth) return;
    if (!silent) {
      setState(() {
        _checkingHealth = true;
        _healthError = null;
      });
    } else {
      setState(() => _checkingHealth = true);
    }
    try {
      final health = await widget.bridge.aiHealthCheck().timeout(
            _aiCallTimeout,
            onTimeout: () => throw TimeoutException(_aiTimeoutMessage),
          );
      if (!mounted) return;
      setState(() {
        _health = health;
        _checkingHealth = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _healthError = e.toString();
        _checkingHealth = false;
      });
    }
  }

  Future<void> _runExplain() async {
    final printerId = _selectedPrinterId;
    if (printerId == null || printerId.isEmpty || _explaining) return;
    final askedFor = printerId;
    setState(() {
      _explaining = true;
      _explanationError = null;
    });
    try {
      final explanation = await widget.bridge.aiExplainPrinter(printerId).timeout(
            _aiCallTimeout,
            onTimeout: () => throw TimeoutException(_aiTimeoutMessage),
          );
      if (!mounted) return;
      setState(() {
        _explaining = false;
        if (_selectedPrinterId == askedFor) _explanation = explanation;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _explaining = false;
        if (_selectedPrinterId == askedFor) _explanationError = e.toString();
      });
    }
  }

  Future<void> _sendChat() async {
    final text = _inputController.text.trim();
    if (text.isEmpty || _sending) return;
    final history = _chat.historyForBridge();
    setState(() {
      _sending = true;
      _chatError = null;
    });
    _chat.addUser(text);
    _inputController.clear();
    _scrollChatToBottom();
    try {
      final reply = await widget.bridge
          .aiChat(_selectedPrinterId, text, history)
          .timeout(
            _aiCallTimeout,
            onTimeout: () => throw TimeoutException(_aiTimeoutMessage),
          );
      // The chat history is app-scoped: record the answer even if the user
      // left this section while it was in flight.
      _chat.addAssistant(
        reply.answer.isNotEmpty
            ? reply.answer
            : ac(Localizations.localeOf(context).languageCode, 'chatNoAnswer'),
      );
      if (!mounted) return;
      setState(() => _sending = false);
      _scrollChatToBottom();
    } catch (e) {
      _chat.dropDanglingUser();
      if (!mounted) return;
      // Give the user their words back instead of making them retype.
      if (_inputController.text.isEmpty) _inputController.text = text;
      setState(() {
        _chatError = e.toString();
        _sending = false;
      });
    }
  }

  void _scrollChatToBottom() {
    // 50.74: this was the one animation in the app that did not go through TolbaMotion.of, so the
    // chat scroll kept moving with reduce motion on while every transition stopped. Read at call
    // time, before the frame callback, so the callback never touches a context that may be gone.
    final duration = TolbaMotion.of(context, TolbaMotion.medium);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!_chatScroll.hasClients) return;
      _chatScroll.animateTo(
        _chatScroll.position.maxScrollExtent,
        duration: duration,
        curve: TolbaMotion.decelerate,
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final printers = widget.bridge.printers;
    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(24),
            children: [
              SectionHeader(
                title: l10n.aiTitle,
                subtitle: l10n.aiSubtitle,
              ),
              const SizedBox(height: 16),
              StaggeredEntrance(
                index: 0,
                child: _buildHealthCard(context, l10n),
              ),
              const SizedBox(height: 20),
              StaggeredEntrance(
                index: 1,
                child: _buildPrinterSelector(context, l10n, printers),
              ),
              const SizedBox(height: 20),
              StaggeredEntrance(
                index: 2,
                child: _buildExplainSection(context, l10n),
              ),
              const SizedBox(height: 20),
              StaggeredEntrance(
                index: 3,
                child: _buildChatSection(context, l10n),
              ),
              const SizedBox(height: 40),
            ],
          ),
        ),
      ],
    );
  }

  // -------------------------------------------------------------------
  // Health chip — real aiHealthCheck state, honest when it cannot run.
  // -------------------------------------------------------------------

  Widget _buildHealthCard(BuildContext context, AppLocalizations l10n) {
    final health = _health;
    String statusText;
    var dotColor = Theme.of(context).colorScheme.outline;
    StatusBadgeVariant badge = StatusBadgeVariant.unknown;
    if (_healthError != null) {
      statusText = l10n.aiHealthCheckFailed;
      dotColor = Theme.of(context).colorScheme.error;
      badge = StatusBadgeVariant.offline;
    } else if (_checkingHealth && health == null) {
      statusText = l10n.aiHealthChecking;
    } else if (health == null) {
      statusText = l10n.aiHealthNotChecked;
    } else if (health.available) {
      statusText = l10n.aiHealthReady(
        isolateValue(health.providerId.isEmpty ? 'AI' : health.providerId.toUpperCase()),
      );
      dotColor = TolbaColors.success;
      badge = StatusBadgeVariant.ok;
    } else {
      statusText = l10n.aiHealthUnavailable(
        isolateValue(health.reason.isEmpty ? l10n.aiUnknownReason : health.reason),
      );
      dotColor = TolbaColors.warning;
      badge = StatusBadgeVariant.warning;
    }

    return SectionCard(
      title: l10n.aiTitle,
      subtitle: Localizations.localeOf(context).languageCode == 'en'
          ? 'Live connection state from the real core'
          : 'حالة الاتصال الحية من النواة الحقيقية',
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          StatusBadge(label: badge == StatusBadgeVariant.ok ? ac(Localizations.localeOf(context).languageCode, 'healthReadyChip') : ac(Localizations.localeOf(context).languageCode, 'healthCheckChip'), variant: badge, dense: true),
          const SizedBox(width: 6),
          SizedBox(
            width: 34,
            height: 34,
            child: IconButton(
              onPressed: _checkingHealth ? null : () => _runHealthCheck(),
              tooltip: l10n.aiHealthCheckAction,
              icon: _checkingHealth
                  ? const SizedBox(
                      width: 16,
                      height: 16,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : Icon(Icons.refresh_rounded, size: TolbaSizes.iconMd, color: dotColor),
            ),
          ),
        ],
      ),
      child: Row(
        children: [
          Container(
            width: 10,
            height: 10,
            decoration: BoxDecoration(color: dotColor, shape: BoxShape.circle),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              statusText,
              style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPrinterSelector(
    BuildContext context,
    AppLocalizations l10n,
    List<PrinterSummaryVm> printers,
  ) {
    // P0 crash guard: DropdownButtonFormField asserts that EXACTLY ONE item
    // carries the initial value ("There should be exactly one item with
    // DropdownButton's value"). A stale selection (printer deleted / list
    // refreshed between sessions) or a duplicate id in the printers payload
    // trips that assertion and kills the WHOLE screen on open. Sanitize the
    // value against the live list and de-duplicate the items; the dropdown
    // then falls back to the honest "no printer selected" placeholder.
    final selectedId =
        printers.any((p) => p.id == _selectedPrinterId) ? _selectedPrinterId : null;
    final seenIds = <String>{};
    final items = <DropdownMenuItem<String?>>[
      DropdownMenuItem<String?>(
        value: null,
        child: Text(l10n.aiNoPrinterSelected, style: const TextStyle(fontSize: 13)),
      ),
      ...printers
          .where((p) => p.id.isNotEmpty && seenIds.add(p.id))
          .map(
            (p) => DropdownMenuItem<String?>(
              value: p.id,
              child: Text(
                p.displayName,
                style: const TextStyle(fontSize: 13, fontWeight: FontWeight.bold),
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ),
    ];
    return SectionCard(
      title: l10n.aiLinkedPrinter,
      child: DropdownButtonFormField<String?>(
        initialValue: selectedId,
        isExpanded: true,
        decoration: InputDecoration(
          isDense: true,
          prefixIcon: const Icon(Icons.print_outlined, size: TolbaSizes.iconMd),
          hintText: l10n.aiChoosePrinter,
        ),
        items: items,
        onChanged: (value) => setState(() {
          _selectedPrinterId = value;
          // An explanation belongs to the printer it was made for.
          _explanation = null;
          _explanationError = null;
        }),
      ),
    );
  }

  // -------------------------------------------------------------------
  // Explanation — the honest fact taxonomy.
  // -------------------------------------------------------------------

  Widget _buildExplainSection(BuildContext context, AppLocalizations l10n) {
    final hasPrinter = _selectedPrinterId != null && _selectedPrinterId!.isNotEmpty;
    final explanation = _explanation;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                l10n.aiExplainTitle,
                style: TextStyle(
                  color: TolbaColors.accentTextOf(context),
                  fontWeight: FontWeight.w900,
                  fontSize: 14,
                ),
              ),
            ),
            PremiumButton(
              onPressed: hasPrinter && !_explaining ? _runExplain : null,
              label: _explaining ? l10n.aiExplaining : l10n.aiExplainNow,
              icon: Icons.insights_rounded,
              isFullWidth: false,
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (!hasPrinter)
          Text(
            l10n.aiExplainHint,
            style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12),
          )
        else if (_explaining && explanation == null)
          const SkeletonCard(lines: 3)
        else if (_explanationError != null)
          InlineBanner(
            variant: InlineBannerVariant.critical,
            message:
                '${ac(Localizations.localeOf(context).languageCode, 'explainErrorPrefix')}: $_explanationError',
          )
        else if (explanation != null)
          _ExplanationCard(explanation: explanation),
      ],
    );
  }

  // -------------------------------------------------------------------
  // Chat — shared-history bubbles + typing indicator.
  // -------------------------------------------------------------------

  Widget _buildChatSection(BuildContext context, AppLocalizations l10n) {
    final lang = Localizations.localeOf(context).languageCode;
    return SectionCard(
      title: l10n.aiChatTitle,
      trailing: _chat.isEmpty
          ? null
          : IconButton(
              onPressed: _sending ? null : _chat.clear,
              tooltip: ac(lang, 'chatClear'),
              icon: const Icon(Icons.delete_sweep_rounded, size: TolbaSizes.iconMd),
              visualDensity: VisualDensity.compact,
            ),
      child: AnimatedBuilder(
        animation: _chat,
        builder: (context, _) {
          final turns = _chat.turns;
          return Column(
            children: [
              SizedBox(
                height: 260,
                child: turns.isEmpty
                    ? _ChatEmptyState(l10n: l10n)
                    : ListView.builder(
                        controller: _chatScroll,
                        itemCount: turns.length + (_sending ? 1 : 0),
                        itemBuilder: (context, index) {
                          if (index >= turns.length) return const _TypingBubble();
                          final turn = turns[index];
                          return _ChatBubble(turn: turn);
                        },
                      ),
              ),
              if (_chatError != null) ...[
                const SizedBox(height: 8),
                InlineBanner(
                  variant: InlineBannerVariant.critical,
                  message:
                      '${ac(lang, 'chatErrorPrefix')}: $_chatError',
                ),
              ],
              const Divider(height: 20),
              Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Expanded(
                    child: TextField(
                      controller: _inputController,
                      enabled: !_sending,
                      minLines: 1,
                      maxLines: 3,
                      textInputAction: TextInputAction.send,
                      onSubmitted: (_) => _sendChat(),
                      decoration: InputDecoration(
                        hintText: l10n.aiChatHint,
                        isDense: true,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  IconButton.filled(
                    onPressed: _sending ? null : _sendChat,
                    tooltip: ac(lang, 'chatSend'),
                    icon: _sending
                        ? const SizedBox(
                            width: 18,
                            height: 18,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : const Icon(Icons.send_rounded),
                  ),
                ],
              ),
            ],
          );
        },
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Private widgets
// ---------------------------------------------------------------------------

class _ChatEmptyState extends StatelessWidget {
  const _ChatEmptyState({required this.l10n});

  final AppLocalizations l10n;

  @override
  Widget build(BuildContext context) {
    final lang = AppLocalizations.of(context).localeName;
    return Center(
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(Icons.forum_outlined,
              size: TolbaSizes.iconXl + 8, color: Theme.of(context).colorScheme.outline),
          const SizedBox(height: 8),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.lg),
            child: Text(
              l10n.aiChatEmpty,
              textAlign: TextAlign.center,
              style: TextStyle(
                color: Theme.of(context).colorScheme.outline,
                fontSize: 12,
              ),
            ),
          ),
          const SizedBox(height: 6),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.lg),
            child: Text(
              ac(lang, 'chatCannot'),
              textAlign: TextAlign.center,
              style: TextStyle(
                color: Theme.of(context).colorScheme.outline.withValues(alpha: 0.8),
                fontSize: 11,
                fontStyle: FontStyle.italic,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _ExplanationCard extends StatelessWidget {
  const _ExplanationCard({required this.explanation});

  final AiExplanationVm explanation;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return SectionCard(
      title: explanation.summary.isEmpty ? l10n.aiExplainTitle : explanation.summary,
      subtitle: explanation.providerId.isEmpty
          ? null
          : '${explanation.providerId.toUpperCase()} · ${explanation.latencyMs}ms',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (explanation.caution.isNotEmpty) ...[
            InlineBanner(
              variant: InlineBannerVariant.warning,
              message: l10n.aiCaution(isolateValue(explanation.caution)),
              icon: Icons.report_problem_rounded,
            ),
            const SizedBox(height: 10),
          ],
          if (explanation.confirmedFacts.isNotEmpty) ...[
            _FactGroup(
              title: l10n.aiConfirmedFacts,
              icon: Icons.verified_rounded,
              color: TolbaColors.success,
              facts: explanation.confirmedFacts,
            ),
            const SizedBox(height: 10),
          ],
          if (explanation.inferredPossibilities.isNotEmpty) ...[
            _FactGroup(
              title: l10n.aiInferredPossibilities,
              icon: Icons.lightbulb_rounded,
              color: TolbaColors.accent,
              facts: explanation.inferredPossibilities,
            ),
            const SizedBox(height: 10),
          ],
          if (explanation.unknowns.isNotEmpty) ...[
            _SimpleGroup(
              title: l10n.aiUnknowns,
              icon: Icons.help_outline_rounded,
              color: Theme.of(context).colorScheme.outline,
              items: explanation.unknowns,
            ),
            const SizedBox(height: 10),
          ],
          if (explanation.recommendations.isNotEmpty) ...[
            _SimpleGroup(
              title: l10n.aiRecommendations,
              icon: Icons.task_alt_rounded,
              color: TolbaColors.primary,
              items: explanation.recommendations,
            ),
          ],
        ],
      ),
    );
  }
}

/// Confirmed/inferred fact rows: "key: value (source: …)". The group icon is
/// the honesty signal — verified facts get a check-badge, inferred ones a
/// lightbulb. Never mixed.
class _FactGroup extends StatelessWidget {
  const _FactGroup({
    required this.title,
    required this.icon,
    required this.color,
    required this.facts,
  });

  final String title;
  final IconData icon;
  final Color color;
  final List<AiFactVm> facts;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(icon, size: TolbaSizes.iconMd, color: color),
            const SizedBox(width: 8),
            Text(title,
                style: TextStyle(
                    fontWeight: FontWeight.w900, color: color, fontSize: 12)),
          ],
        ),
        const SizedBox(height: 6),
        ...facts.map((f) => Padding(
              padding: const EdgeInsetsDirectional.only(top: 3, start: TolbaSpacing.xl),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '${f.key.isEmpty ? l10n.aiFactFallback : f.key}: ',
                    style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                  ),
                  Expanded(
                    child: BidiText(
                      f.source.isEmpty ? f.value : '${f.value} ${l10n.aiFactSource(f.source)}',
                      style: const TextStyle(fontSize: 12),
                    ),
                  ),
                ],
              ),
            )),
      ],
    );
  }
}

class _SimpleGroup extends StatelessWidget {
  const _SimpleGroup({
    required this.title,
    required this.icon,
    required this.color,
    required this.items,
  });

  final String title;
  final IconData icon;
  final Color color;
  final List<String> items;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(icon, size: TolbaSizes.iconMd, color: color),
            const SizedBox(width: 8),
            Text(title,
                style: TextStyle(
                    fontWeight: FontWeight.w900, color: color, fontSize: 12)),
          ],
        ),
        const SizedBox(height: 6),
        ...items.map((item) => Padding(
              padding: const EdgeInsetsDirectional.only(top: 3, start: TolbaSpacing.xl),
              child: BidiText(
                '• $item',
                style: const TextStyle(fontSize: 12, height: 1.35),
              ),
            )),
      ],
    );
  }
}

class _ChatBubble extends StatelessWidget {
  const _ChatBubble({required this.turn});

  final AiChatTurn turn;

  @override
  Widget build(BuildContext context) {
    final isUser = turn.role == 'user';
    // Directional alignment: the user's own messages sit on the trailing edge
    // (right in LTR, left in RTL) — flips automatically with Directionality.
    final lang = AppLocalizations.of(context).localeName;
    return Semantics(
      container: true,
      label: ac(lang, isUser ? 'chatYou' : 'chatAssistant'),
      child: Align(
      alignment: isUser ? AlignmentDirectional.centerEnd : AlignmentDirectional.centerStart,
      child: Container(
        margin: const EdgeInsets.symmetric(vertical: 4),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        constraints: const BoxConstraints(maxWidth: 320),
        decoration: BoxDecoration(
          gradient: isUser ? TolbaGradients.brand : null,
          color: isUser
              ? null
              : (Theme.of(context).brightness == Brightness.dark
                  ? TolbaColors.darkSurface
                  : TolbaColors.lightSurface),
          borderRadius: BorderRadiusDirectional.circular(14),
          border: isUser
              ? null
              : Border.all(color: context.tolbaEx.glassBorder),
        ),
        child: BidiText(
          turn.text,
          style: TextStyle(
            fontSize: 13,
            height: 1.4,
            color: isUser ? Colors.white : null,
          ),
        ),
      ),
    ));
  }
}

/// Typing indicator — three static dots in a glass bubble. Deliberately NOT
/// an infinite animation (skeleton-style repeats break pumpAndSettle in
/// tests); the label carries the meaning.
class _TypingBubble extends StatelessWidget {
  const _TypingBubble();

  @override
  Widget build(BuildContext context) {
    final lang = AppLocalizations.of(context).localeName;
    return Align(
      alignment: AlignmentDirectional.centerStart,
      child: Container(
        margin: const EdgeInsets.symmetric(vertical: 4),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        decoration: BoxDecoration(
          color: Theme.of(context).brightness == Brightness.dark
              ? TolbaColors.darkSurface
              : TolbaColors.lightSurface,
          borderRadius: BorderRadiusDirectional.circular(14),
          border: Border.all(color: context.tolbaEx.glassBorder),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            ...List.generate(3, (i) => Container(
                  width: 6,
                  height: 6,
                  margin: const EdgeInsets.symmetric(horizontal: 2),
                  decoration: BoxDecoration(
                    color: Theme.of(context).colorScheme.outline.withValues(
                          alpha: 0.9 - i * 0.3,
                        ),
                    shape: BoxShape.circle,
                  ),
                )),
            const SizedBox(width: 8),
            Text(
              ac(lang, 'chatTyping'),
              style: TextStyle(
                fontSize: 11,
                color: Theme.of(context).colorScheme.outline,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Cluster-local bilingual copy (AI assistant file scope).
// ---------------------------------------------------------------------------

const Map<String, Map<String, String>> _aiStrings = {
  'chatErrorPrefix': {'ar': 'تعذر إرسال الرسالة', 'en': 'Message failed'},
  'chatCannot': {
    'ar': 'الردود من نموذج ذكاء اصطناعي وقد تكون خاطئة. تحقق من أي معلومة مهمة قبل الاعتماد عليها.',
    'en': 'Answers come from an AI model and can be wrong. Check anything important before relying on it.',
  },
  'chatSend': {'ar': 'إرسال', 'en': 'Send'},
  'chatYou': {'ar': 'أنت', 'en': 'You'},
  'chatAssistant': {'ar': 'المساعد', 'en': 'Assistant'},
  'chatTyping': {'ar': 'يكتب…', 'en': 'Typing…'},
  'chatNoAnswer': {
    'ar': 'لم يُرجع المزود ردًا هذه المرة.',
    'en': 'The provider returned no answer this time.',
  },
  'chatClear': {'ar': 'مسح المحادثة', 'en': 'Clear conversation'},
  'explainErrorPrefix': {'ar': 'تعذر التحليل', 'en': 'Explanation failed'},
  'healthReadyChip': {'ar': 'جاهز', 'en': 'Ready'},
  'healthCheckChip': {'ar': 'الفحص', 'en': 'Check'},
};

/// Resolves an AI-cluster string for [languageCode] ('ar' fallback).
String ac(String languageCode, String key) =>
    _aiStrings[key]?[languageCode] ?? _aiStrings[key]?['ar'] ?? '';
