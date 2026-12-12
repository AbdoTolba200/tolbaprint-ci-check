import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import 'bidi_text.dart';
import '../models/undo_hold.dart';
import 'print_refusal.dart';
import 'undo_hold_strings.dart';

typedef UndoHoldLoad = Future<Map<String, dynamic>?> Function();
typedef UndoHoldUndo = Future<Map<String, dynamic>?> Function(String holdId);
typedef UndoHoldInterrupted = Future<void> Function(String failureKey);

/// 51.71: the host's own sentence for a plan that no longer holds, in the language the screen is
/// speaking, or null when it has none it can use. The reasons the recheck carries - a tray that is no
/// longer declared, a warning that was not on the screen - exist nowhere else, so this is the one path
/// where the host's words are the right words. They are never used in a language the screen is not
/// speaking: an English screen reads failureMessageEn, and falls through to the app's own wording when
/// the host had none.
String? _refusedPlanWords(String lang, UndoHoldVm vm) {
  // Only the plan-changed refusal: every other failure the host names is a code the app's own table
  // words better, because that table also says whether anything was sent.
  if (vm.failureCode != 'PRINT_DECISION_CHANGED') return null;
  if (lang == 'en') {
    return vm.failureMessageEn.isNotEmpty ? vm.failureMessageEn : null;
  }
  return vm.failureMessage.isNotEmpty ? vm.failureMessage : null;
}

/// 51.71: the sentence for a failed hold the host named with a code, or null when it named none.
///
/// One table decides, and it is print_refusal.dart's - the same one the confirm screen words a refused
/// submit from. A code the app has no sentence for still comes back worded ("may have printed, check the
/// printer"), never as the token itself.
String? _failureWords(String lang, UndoHoldVm vm) {
  final code = vm.failureCode;
  if (code == null || code.isEmpty) return null;
  final words = printFailureWords(lang, <String, dynamic>{'error': code});
  return words.text.isEmpty ? null : words.text;
}

/// The undo window on a submitted job.
///
/// It keeps polling until the state leaves HELD: the dispatch, and any failure,
/// happens when the hold's timer fires on the engine side, so a countdown that
/// reached zero is not the end of anything. Every state the engine reports gets
/// its own line; the card never says a job was sent unless the engine said so,
/// and never says it was not printed unless the engine said that too.
class UndoHoldCard extends StatefulWidget {
  const UndoHoldCard({
    super.key,
    required this.load,
    required this.undo,
    required this.onInterrupted,
    this.onEnded,
    this.onDismiss,
    this.onUncertain,
    this.refreshOn,
    this.pollInterval = const Duration(seconds: 2),
    this.tick = const Duration(milliseconds: 500),
  });

  final UndoHoldLoad load;
  final UndoHoldUndo undo;

  /// Called once when the hold failed with an interrupted-send decision: the
  /// host opens the same choice dialog as the immediate path.
  final UndoHoldInterrupted onInterrupted;

  /// Called once when the hold reaches a FINAL state (cancelled, sent, failed,
  /// lost, or an unknown state asked about too long). Not called for DISPATCHING:
  /// the job is still being sent and the result is still to come.
  final void Function(UndoHoldKind kind)? onEnded;

  /// Closes the card. Offered only after the hold ended, so a finished card can
  /// be put away; while the job is held there is nothing to dismiss.
  final VoidCallback? onDismiss;

  /// Called once when the engine reports a failure that may have printed
  /// (`DISPATCH_FAILED`) or one it could not resolve (`OUTCOME_UNCERTAIN`). The
  /// screen uses it to require an acknowledgement before the next send.
  final VoidCallback? onUncertain;

  /// Fires when the engine announces that a hold failed (`undo_hold_failed`), so
  /// the card refreshes at once instead of waiting for the next poll.
  final Listenable? refreshOn;

  final Duration pollInterval;
  final Duration tick;

  @override
  State<UndoHoldCard> createState() => _UndoHoldCardState();
}

class _UndoHoldCardState extends State<UndoHoldCard> {
  /// How many unknown answers in a row before the card stops asking. A host
  /// that cannot answer must not be polled forever.
  static const int _maxUnknownRounds = 15;

  UndoHoldVm? _vm;
  Timer? _poll;
  Timer? _ticker;
  int _remainingMs = 0;
  bool _busy = false;
  bool _askedDecision = false;
  bool _loadedOnce = false;

  // Only the newest answer counts, and a hold that has left HELD never goes back:
  // two overlapping loads (poll, event, undo) can finish out of order.
  int _seq = 0;
  int _applied = 0;
  bool _ended = false;
  bool _unreadable = false;

  // Unknown answers in a row, and whether the card gave up asking.
  int _unknownRounds = 0;
  bool _pollStopped = false;
  bool _terminalReported = false;
  bool _uncertainReported = false;

  // The kind the last build announced, so a screen reader hears the state when
  // it changes and not on every countdown tick.
  UndoHoldKind? _announcedKind;
  String? _announcedJournalStage;

  // 34.2: the journal's own stage for the job this hold sent. The card follows it after the hold is
  // over, so a person standing here sees the job go from sent to printing to confirmed by the printer
  // instead of having to go and look somewhere else to find out what became of it.
  String _journalStage = '';
  String _journalDetail = '';
  String _journalAcceptedAs = '';
  bool _followJournal = false;

  // How long the card keeps asking for the journal after the job left the hold, when no stage has come
  // back yet. The hold turns DISPATCHED as the send begins, which can be before the journal holds the
  // job at all - gate run 48279544236 read that as "nothing to follow" and stopped asking for good, so
  // the card sat on "The job was sent" while the journal went to COMPLETED.
  int _journalRounds = 0;
  static const int _maxJournalRounds = 30;

  @override
  void initState() {
    super.initState();
    _refresh();
    widget.refreshOn?.addListener(_onExternalRefresh);
    _poll = Timer.periodic(widget.pollInterval, (_) => _refresh());
    _ticker = Timer.periodic(widget.tick, (_) => _tickDown());
  }

  void _onExternalRefresh() {
    if (!mounted) return;
    _refresh();
  }

  @override
  void dispose() {
    widget.refreshOn?.removeListener(_onExternalRefresh);
    _poll?.cancel();
    _ticker?.cancel();
    super.dispose();
  }

  void _tickDown() {
    if (!mounted) return;
    if (_remainingMs <= 0) return;
    final next = _remainingMs - widget.tick.inMilliseconds;
    setState(() => _remainingMs = next < 0 ? 0 : next);
  }

  Future<void> _refresh() async {
    final mine = ++_seq;
    final vm = UndoHoldVm.fromMap(await widget.load());
    // An answer older than one already shown is dropped; a slow answer that is
    // still the newest one shown so far is not.
    if (!mounted || mine < _applied) return;
    _applied = mine;
    // Once a final state has been shown and reported it is the answer: a later
    // reading (a pruned hold answering UNKNOWN_HOLD, a second tap answering
    // CANCELLED) must not replace "cancelled" with "sent" or with "unknown".
    if (_terminalReported) {
      // The hold's own answer stands. The only thing that may still move is the printer's record of the
      // job it was sent, so a later reading may only update those fields - never the hold's state, and
      // never "sent" back to something else.
      if (!_followJournal || vm == null) return;
      _applyJournal(vm);
      return;
    }
    if (_ended && (vm == null || vm.isHeld)) return;
    // No answer is not a state: keep what was last known instead of hiding a
    // hold that may still be running.
    if (vm == null) {
      setState(() => _unreadable = true);
      return;
    }
    if (!vm.isHeld) _ended = true;
    setState(() {
      _unreadable = false;
      _vm = vm;
      if (!_loadedOnce || !vm.isHeld) {
        _loadedOnce = true;
        _remainingMs = vm.remainingMs ?? 0;
      } else if (vm.remainingMs != null && vm.remainingMs! < _remainingMs) {
        // The engine's number wins when it is lower: the countdown is resynced
        // down, never stretched past what the engine said is left.
        _remainingMs = vm.remainingMs!;
      }
    });
    // Only a final state stops the polling and reports the end. DISPATCHING and a
    // state this build does not know are in between: the result is still ahead,
    // so the card keeps asking (a bounded number of times for an unknown one).
    // What counts as final, and what it costs, is the model's table.
    var terminal = holdEndEffects(vm.kind).isFinal;
    if (vm.kind == UndoHoldKind.other) {
      _unknownRounds++;
      if (_unknownRounds >= _maxUnknownRounds) {
        terminal = true;
        setState(() => _pollStopped = true);
      }
    } else {
      _unknownRounds = 0;
    }
    if (terminal) {
      // A sent job is not the end of the story: the engine keeps the journal, and the card keeps
      // following it until the printer's own answer settles the job. Anything else stops here.
      _followJournal = vm.kind == UndoHoldKind.dispatched;
      if (_followJournal) {
        _applyJournal(vm);
        // A sent job whose stage is not written yet is still worth asking about; one that never gets a
        // stage stops after a bounded number of rounds rather than polling forever.
        if (vm.journalStage.isEmpty) {
          _journalRounds++;
          if (_journalRounds >= _maxJournalRounds) {
            _poll?.cancel();
            _poll = null;
          }
        } else {
          _journalRounds = 0;
        }
      } else {
        _poll?.cancel();
        _poll = null;
      }
      if (!_terminalReported) {
        _terminalReported = true;
        widget.onEnded?.call(vm.kind);
      }
    }
    // A job that may have printed needs an acknowledgement before the next send,
    // and the engine may say so in two different codes.
    if (!_uncertainReported && (vm.mayHavePrinted || vm.outcomeUncertain)) {
      _uncertainReported = true;
      widget.onUncertain?.call();
    }
    if (vm.needsInterruptedDecision && !_askedDecision) {
      _askedDecision = true;
      await widget.onInterrupted(vm.failureKey!);
    }
  }

  /// Takes the journal's stage from an answer and stops asking once it has settled.
  void _applyJournal(UndoHoldVm vm) {
    if (vm.journalStage.isEmpty) return;
    final changed = vm.journalStage != _journalStage ||
        vm.journalDetail != _journalDetail ||
        vm.journalAcceptedAs != _journalAcceptedAs;
    if (changed) {
      setState(() {
        _journalStage = vm.journalStage;
        _journalDetail = vm.journalDetail;
        _journalAcceptedAs = vm.journalAcceptedAs;
      });
    }
    if (vm.journalSettled && _poll != null) {
      _poll?.cancel();
      _poll = null;
    }
  }

  Future<void> _undo() async {
    final vm = _vm;
    if (vm == null || vm.holdId.isEmpty || _busy) return;
    final lang = Localizations.localeOf(context).languageCode;
    setState(() => _busy = true);
    final res = await widget.undo(vm.holdId);
    if (!mounted) return;
    setState(() => _busy = false);
    final outcome = '${res?['outcome'] ?? ''}'.trim().toUpperCase();
    // The engine's outcome names are read tolerantly: anything not known here
    // falls through to the refreshed state, which speaks for itself.
    final message = switch (outcome) {
      // CANCELLED is also what a second tap returns: the outcome is the state,
      // so the same true line covers both.
      'CANCELLED' => undoHoldText(lang, 'undoCancelled'),
      'ALREADY_DISPATCHED' => undoHoldText(lang, 'undoAlreadySent'),
      'FAILED_AFTER_DISPATCH' => undoHoldText(lang, 'failedAfterDispatch'),
      'UNKNOWN_HOLD' => undoHoldText(lang, 'unknownHold'),
      // An outcome this build does not know: say only what is true, that undo
      // was asked for, and let the refreshed state speak for itself.
      _ => undoHoldText(lang, res == null ? 'undoFailed' : 'undoAsked'),
    };
    // Every branch of the switch names an outcome, so there is always a line.
    ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(message)));
    // The undo did not stop the job and it may have printed: the next send is a
    // decision the user has to make with the printer in front of them.
    if (outcome == 'FAILED_AFTER_DISPATCH' && !_uncertainReported) {
      _uncertainReported = true;
      widget.onUncertain?.call();
    }
    await _refresh();
  }

  /// The title names the state, so the card never says a job can be undone after
  /// the app stopped being able to undo it.
  String _titleKey(UndoHoldKind kind) => switch (kind) {
        UndoHoldKind.held => 'title',
        UndoHoldKind.dispatching => 'dispatchingTitle',
        UndoHoldKind.dispatched => 'dispatchedTitle',
        UndoHoldKind.cancelled => 'cancelledTitle',
        _ => 'titleEnded',
      };

  /// The cancel note is shown only where it is true: while the job is held, or
  /// once the app has lost the ability to cancel it. A cancelled job and a
  /// failure speak for themselves.
  bool _showNoCancel(UndoHoldKind kind) =>
      kind != UndoHoldKind.held && kind != UndoHoldKind.cancelled && kind != UndoHoldKind.failed;

  @override
  Widget build(BuildContext context) {
    final vm = _vm;
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => undoHoldText(lang, k);
    final cs = Theme.of(context).colorScheme;
    if (vm == null) {
      // Nothing read yet, or the host did not answer: the job may still be held.
      return Card(
        key: const ValueKey('undo-hold-card'),
        margin: EdgeInsets.zero,
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Every layout variant carries the title key, so a reader (and a
              // test) can always find the card's own line for the state.
              Text(t('cannotReadTitle'),
                  key: const ValueKey('undo-hold-title'),
                  style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14)),
              const SizedBox(height: 8),
              Text(t('cannotRead'), key: const ValueKey('undo-hold-body')),
            ],
          ),
        ),
      );
    }
    final held = vm.isHeld;
    final seconds = (_remainingMs + 999) ~/ 1000;
    // 34.2: the printer's own record wins over the hold's wording once it has something to say. The
    // confirmed label is the app's existing one (jobConfirmedFromPrinter), with the same words kept in
    // the string map for a host that renders this card without localizations.
    // The app's own label, read without the `!` in AppLocalizations.of: this card is built in hosts that
    // have no localizations delegate at all, and a null check there is a crash, not a missing string. The
    // same words are kept in the card's own map, so the line reads the same either way.
    final confirmedTitle =
        Localizations.of<AppLocalizations>(context, AppLocalizations)?.jobConfirmedFromPrinter ??
            t('confirmedTitle');
    final journalDetail = _journalDetail.isNotEmpty ? _journalDetail : _journalAcceptedAs;
    final journalTitle = switch (_journalStage) {
      'PRINTING' => t('printingTitle'),
      'COMPLETED' => confirmedTitle,
      'FAILED' => t('journalFailedTitle'),
      _ => null,
    };
    final journalBody = switch (_journalStage) {
      'PRINTING' => t('printingBody'),
      'COMPLETED' => journalDetail.isEmpty
          ? t('confirmedBodyPlain')
          : t('confirmedBody').replaceAll('{e}', journalDetail),
      'FAILED' => journalDetail.isEmpty ? t('failedGeneric') : journalDetail,
      _ => null,
    };
    final body = switch (vm.kind) {
      UndoHoldKind.held => _remainingMs > 0 ? undoHoldCountdown(lang, seconds) : t('waiting'),
      UndoHoldKind.dispatching => t('dispatchingBody'),
      UndoHoldKind.dispatched => t('dispatchedBody'),
      UndoHoldKind.cancelled => t('cancelledBody'),
      UndoHoldKind.failed => vm.needsInterruptedDecision
          ? t('failedNeedsDecision')
          : vm.mayHavePrinted
              ? t('failedMayHavePrinted')
              : vm.outcomeUncertain
                  ? t('outcomeUncertain')
                  // The engine's own sentence for this failure, in the user's language. A refused plan
                  // carries its reason here (which setting no longer holds), and the verdict area is where
                  // it belongs: the card used to say "The job was not accepted. Nothing changed on the app
                  // side." with no reason at all while the reason sat unread in the engine (gate run
                  // 48218091749). The generic line stays only for a failure that truly carries none.
                  // 51.71: the host names the failure with a code, and the sentence is worded from the
                  // app's own table in the screen's language. The host's message is Arabic whichever
                  // language the screen is speaking, so it is the last resort, for a failure that carried
                  // no code at all.
                  : _refusedPlanWords(lang, vm) ??
                      _failureWords(lang, vm) ??
                      (vm.failureMessage.isNotEmpty ? vm.failureMessage : t('failedGeneric')),
      UndoHoldKind.unknownHold => t('unknownHold'),
      UndoHoldKind.other => t('unknownState'),
    };
    // Announced once, when the state changes: a live region on a countdown
    // would read every tick.
    // One mechanism, not two: the live region is kept and the imperative
    // announcement is not used. A live region is part of the widget tree, so it
    // survives a rebuild, follows the widget's own lifetime, and is what the
    // accessibility tests can see; an imperative announcement fires into a
    // global channel and can land twice or not at all depending on timing.
    final announce = vm.kind != _announcedKind || _journalStage != _announcedJournalStage;
    if (announce) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) {
          _announcedKind = vm.kind;
          _announcedJournalStage = _journalStage;
        }
      });
    }
    return Card(
      key: const ValueKey('undo-hold-card'),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Icon(
                _journalStage == 'COMPLETED'
                    ? Icons.check_circle_outline
                    : _journalStage == 'PRINTING'
                        ? Icons.print_outlined
                        : held
                            ? Icons.timer_outlined
                            : Icons.info_outline,
                size: 20,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(journalTitle ?? t(_titleKey(vm.kind)),
                      key: const ValueKey('undo-hold-title'),
                      style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14)),
                ),
              ),
              if (!held && widget.onDismiss != null)
                IconButton(
                  key: const ValueKey('undo-hold-dismiss'),
                  tooltip: t('dismiss'),
                  onPressed: widget.onDismiss,
                  icon: const Icon(Icons.close_rounded, size: 18),
                ),
            ]),
            if (vm.printerName.isNotEmpty)
              BidiText(vm.printerName, style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 8),
            Semantics(
              liveRegion: announce,
              child: Text(
                journalBody ?? body,
                key: const ValueKey('undo-hold-body'),
                style: const TextStyle(fontSize: 13),
              ),
            ),
            if (vm.label.isNotEmpty && held) ...[
              const SizedBox(height: 4),
              Text(vm.label, style: TextStyle(fontSize: 12, color: cs.outline)),
            ],
            if (_unreadable) ...[
              const SizedBox(height: 4),
              Text(t('cannotRefresh'), style: TextStyle(fontSize: 12, color: cs.outline)),
            ],
            if (_pollStopped) ...[
              const SizedBox(height: 4),
              Text(t('pollStopped'), style: TextStyle(fontSize: 12, color: cs.outline)),
            ],
            if ((held || _showNoCancel(vm.kind)) && _journalStage != 'COMPLETED') ...[
              const SizedBox(height: 8),
              Text(
                held ? t('note') : t('noCancel'),
                key: const ValueKey('undo-hold-note'),
                style: TextStyle(fontSize: 12, color: cs.outline),
              ),
            ],
            if (held && vm.undoPossible) ...[
              const SizedBox(height: 12),
              FilledButton.tonal(
                key: const ValueKey('undo-hold-undo'),
                onPressed: _busy ? null : _undo,
                child: Text(_busy ? t('undoing') : t('undo')),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
