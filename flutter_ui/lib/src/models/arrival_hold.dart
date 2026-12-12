/// "Wait until I arrive" (spec 50.32 to 50.37).
///
/// Pure Dart state machine. It decides when a held job may be sent, never
/// sends it itself, and never guesses a condition: the user states one
/// (network, place or time) and that is the only thing that releases the job.
library;

enum HoldKind { network, place, time }

/// A time from a host record: epoch milliseconds, or an ISO string the app
/// itself sent back unchanged. Null when it is neither, so an unreadable time
/// is a missing fact rather than the epoch.
DateTime? _hostTime(Object? v) {
  if (v is int) return DateTime.fromMillisecondsSinceEpoch(v, isUtc: true);
  if (v is String && v.isNotEmpty) return DateTime.tryParse(v)?.toUtc();
  return null;
}

enum HoldStatus {
  /// Waiting for the stated condition. Nothing was sent.
  waiting,

  /// The condition was met and the send was claimed. Sent exactly once.
  sending,

  /// The time limit passed first. The user must pick send now or cancel.
  needsDecision,

  /// The user cancelled. Nothing was or will be sent.
  canceled,

  /// The send was reported done.
  sent,

  /// The host refused the claim. Nothing was sent, and the log says so rather than leaving a claim
  /// that reads like a send.
  refused,
}

/// A condition the user stated. Built only from explicit input (50.34).
class HoldCondition {
  const HoldCondition._(this.kind, this.value, this.at);

  /// A Wi-Fi network name the user typed or picked.
  factory HoldCondition.network(String name) =>
      HoldCondition._(HoldKind.network, name.trim(), null);

  /// A place name the user picked (the app matches it by its own saved place).
  factory HoldCondition.place(String name) =>
      HoldCondition._(HoldKind.place, name.trim(), null);

  /// A clock time the user picked.
  factory HoldCondition.time(DateTime at) =>
      HoldCondition._(HoldKind.time, '', at);

  final HoldKind kind;
  final String value;
  final DateTime? at;

  /// A condition with no value is not a condition. The UI keeps the confirm
  /// button off until this is true.
  bool get isExplicit =>
      kind == HoldKind.time ? at != null : value.isNotEmpty;
}

/// One entry of the evidence log (50.37).
class HoldLogEntry {
  const HoldLogEntry(this.at, this.event, [this.detail = '']);
  final DateTime at;

  /// `held`, `condition_met`, `send_claimed`, `timed_out`, `send_now`,
  /// `canceled` or `sent`.
  final String event;
  final String detail;
}

/// What the world reported. Only a signal that matches the stated condition
/// releases the job.
class HoldSignal {
  const HoldSignal.network(this.name)
      : kind = HoldKind.network,
        place = null;
  const HoldSignal.place(this.place)
      : kind = HoldKind.place,
        name = null;
  const HoldSignal.time()
      : kind = HoldKind.time,
        name = null,
        place = null;

  final HoldKind kind;
  final String? name;
  final String? place;
}

class ArrivalHold {
  ArrivalHold({
    required this.id,
    required this.condition,
    required this.createdAt,
    this.timeout = const Duration(hours: 2),
  })  : assert(condition.isExplicit),
        _log = [HoldLogEntry(createdAt, 'held')];

  /// A hold rebuilt from the record the host answers with (50.93).
  ///
  /// The host keeps the record and the app keeps the decision, so the status
  /// and the log come back with it instead of being replayed: nothing here
  /// infers that a condition was met.
  ArrivalHold.fromHostRecord({
    required this.id,
    required this.condition,
    required this.createdAt,
    required this.timeout,
    required HoldStatus status,
    DateTime? metAt,
    required List<HoldLogEntry> log,
  })  : assert(condition.isExplicit),
        _log = List<HoldLogEntry>.of(log) {
    _status = status;
    _metAt = metAt;
  }

  /// The record `getArrivalHolds` answers with, read into the state machine, or
  /// null when the record cannot describe a hold.
  ///
  /// Null, never a guess: no id, a kind the model does not know, a network or
  /// place condition with no name, a time condition with no clock, a status
  /// word this model does not know, no creation time, or a timeout that is not
  /// a positive number of minutes. A hold rebuilt from a guessed condition
  /// would release on the first signal and print something nobody agreed to.
  ///
  /// Every time the host made is epoch milliseconds; `holdAt` is the string the
  /// app itself sent and comes back unchanged.
  static ArrivalHold? fromHost(Map<String, dynamic> row) {
    final id = '${row['holdId'] ?? ''}';
    if (id.isEmpty) return null;
    final createdAt = _hostTime(row['createdAt']);
    if (createdAt == null) return null;
    final minutes = row['holdTimeoutMinutes'];
    if (minutes is! int || minutes <= 0) return null;
    final value = '${row['holdValue'] ?? ''}';
    final condition = switch ('${row['holdKind'] ?? ''}') {
      'network' => value.isEmpty ? null : HoldCondition.network(value),
      'place' => value.isEmpty ? null : HoldCondition.place(value),
      'time' => switch (_hostTime(row['holdAt'])) {
          null => null,
          final at => HoldCondition.time(at),
        },
      _ => null,
    };
    if (condition == null) return null;
    final status = switch ('${row['status'] ?? ''}') {
      'waiting' => HoldStatus.waiting,
      'sending' => HoldStatus.sending,
      'needsDecision' => HoldStatus.needsDecision,
      'canceled' => HoldStatus.canceled,
      'sent' => HoldStatus.sent,
      // 51.87: the host's third state. Without this case the record is refused as unreadable and the
      // hold disappears from the queue exactly when the person needs to see that the device said no.
      'refused' => HoldStatus.refused,
      _ => null,
    };
    if (status == null) return null;
    final log = <HoldLogEntry>[];
    final rows = row['log'];
    if (rows is List) {
      for (final e in rows) {
        if (e is! Map) continue;
        final at = _hostTime(e['at']);
        final event = '${e['event'] ?? ''}';
        if (at == null || event.isEmpty) continue;
        log.add(HoldLogEntry(at, event, '${e['detail'] ?? ''}'));
      }
    }
    if (log.isEmpty) log.add(HoldLogEntry(createdAt, 'held'));
    return ArrivalHold.fromHostRecord(
      id: id,
      condition: condition,
      createdAt: createdAt,
      timeout: Duration(minutes: minutes),
      status: status,
      metAt: _hostTime(row['metAt']),
      log: log,
    );
  }

  final String id;
  final HoldCondition condition;
  final DateTime createdAt;
  final Duration timeout;

  HoldStatus _status = HoldStatus.waiting;
  DateTime? _metAt;
  final List<HoldLogEntry> _log;

  HoldStatus get status => _status;

  /// When the condition came true, or null if it has not (50.37).
  DateTime? get metAt => _metAt;
  List<HoldLogEntry> get log => List.unmodifiable(_log);
  DateTime get deadline => createdAt.add(timeout);

  bool get isHeld =>
      _status == HoldStatus.waiting || _status == HoldStatus.needsDecision;

  /// 51.87: the device refused the claim. Nothing was sent, and the hold is still there - this is a
  /// state the person has to see, not one that folds back into "waiting".
  bool get isRefused => _status == HoldStatus.refused;

  bool _matches(HoldSignal s) {
    if (s.kind != condition.kind) return false;
    switch (condition.kind) {
      case HoldKind.network:
        return (s.name ?? '').trim().toLowerCase() ==
            condition.value.toLowerCase();
      case HoldKind.place:
        return (s.place ?? '').trim().toLowerCase() ==
            condition.value.toLowerCase();
      case HoldKind.time:
        return true;
    }
  }

  /// Feed a signal. Returns true when this call released the job and the
  /// caller must now send it. It returns true at most once (50.37).
  bool onSignal(HoldSignal s, DateTime now) {
    // 51.87: a refused hold is not claimed again. Its job was stopped when the device refused, so there is
    // nothing held to release; the person prints again rather than waiting for a signal that would fail.
    if (_status != HoldStatus.waiting) return false;
    // The deadline is authoritative: a signal at or after it is not a signal. Only the user's
    // "send now" releases the job then (50.35). A time hold is not capped this way - its own time is
    // what releases it, and the two checks below already compare against it - because a hold set for
    // 07:00 with a one hour limit would otherwise be dead before it was ever due.
    if (condition.kind != HoldKind.time && !now.isBefore(deadline)) return false;
    if (!_matches(s)) return false;
    if (condition.kind == HoldKind.time && now.isBefore(condition.at!)) {
      return false;
    }
    // A fresh signal is a new attempt, so a hold that was re-armed after a refusal may be claimed again.
    _releaseOnlyOnFreshSignal = false;
    return _release(now, 'condition_met');
  }

  /// Time passes. A time condition releases itself here. Any other condition
  /// that is still unmet at the deadline asks the user (50.35).
  bool tick(DateTime now) {
    if (_status != HoldStatus.waiting) return false;
    // A re-armed hold is released only by a fresh signal. Its own time passing is not an attempt: the
    // clock ticks on every live-state refresh, so releasing here would turn one refusal into a stream
    // of claims the host already said no to.
    if (condition.kind == HoldKind.time &&
        !_releaseOnlyOnFreshSignal &&
        !now.isBefore(condition.at!)) {
      return _release(now, 'condition_met');
    }
    if (condition.kind != HoldKind.time && !now.isBefore(deadline)) {
      _status = HoldStatus.needsDecision;
      _log.add(HoldLogEntry(now, 'timed_out'));
    }
    return false;
  }

  bool _release(DateTime now, String why) {
    _metAt = now;
    _status = HoldStatus.sending;
    _log
      ..add(HoldLogEntry(now, why))
      ..add(HoldLogEntry(now, 'send_claimed'));
    return true;
  }

  /// The user chose "send now" after the time limit. Returns true when the
  /// caller must send, once.
  bool sendNow(DateTime now) {
    if (_status != HoldStatus.needsDecision) return false;
    _releaseOnlyOnFreshSignal = false;
    _status = HoldStatus.sending;
    _log
      ..add(HoldLogEntry(now, 'send_now'))
      ..add(HoldLogEntry(now, 'send_claimed'));
    return true;
  }

  /// Cancel while held. Once a send was claimed it is too late.
  bool cancel(DateTime now) {
    // 51.87: a refused hold's job is already stopped, so this clears the record rather than cancelling a
    // job - which is what the person is doing when they dismiss a refusal.
    if (!isHeld && !isRefused) return false;
    _status = HoldStatus.canceled;
    _log.add(HoldLogEntry(now, 'canceled'));
    return true;
  }

  /// The host refused the claim (50.37). Nothing was sent, so the claim is withdrawn from the log
  /// instead of left standing: a log that records a send that did not happen is the same defect one
  /// layer down, and it is the log someone reads when a document goes missing.
  bool claimRefused(DateTime now) {
    if (_status != HoldStatus.sending) return false;
    _status = HoldStatus.refused;
    if (_log.isNotEmpty && _log.last.event == 'send_claimed') _log.removeLast();
    _log.add(HoldLogEntry(now, 'claim_refused'));
    return true;
  }

  /// 51.87: the host reported that the device refused a claim. Set from the host's own state event,
  /// because the auto-release of a time hold is claimed by the host and this app never saw a "no".
  bool markRefused(DateTime now) {
    if (_status != HoldStatus.waiting &&
        _status != HoldStatus.needsDecision &&
        _status != HoldStatus.sending) {
      return false;
    }
    _status = HoldStatus.refused;
    if (_log.isNotEmpty && _log.last.event == 'send_claimed') _log.removeLast();
    _log.add(HoldLogEntry(now, 'claim_refused'));
    return true;
  }

  /// A claim the host did not accept keeps the hold, and says so.
  ///
  /// C6: the hold used to be deleted on a refused claim, so a transient refusal did not defer the hold - it
  /// destroyed the record of it, and there was nothing left to retry. The hold is therefore kept; it used to be
  /// re-armed to "waiting" here, which is 51.87: a hold whose device said no read exactly like one still waiting
  /// for its condition, and the person had no way to tell which had happened. It now stays [HoldStatus.refused]
  /// until a fresh signal claims it again or the person cancels.
  bool rearm(DateTime now) {
    if (_status != HoldStatus.sending) return false;
    _status = HoldStatus.waiting;
    _releaseOnlyOnFreshSignal = true;
    _log.add(HoldLogEntry(now, 'rearmed'));
    return true;
  }

  /// Set by a re-arm and cleared only by a fresh signal or by the user's own "send now".
  ///
  /// C6: the guard that keeps a refused claim from becoming a refusal loop. Nothing but a new attempt
  /// releases a re-armed hold.
  bool _releaseOnlyOnFreshSignal = false;

  void markSent(DateTime now) {
    if (_status != HoldStatus.sending) return;
    _status = HoldStatus.sent;
    _log.add(HoldLogEntry(now, 'sent'));
  }
}
