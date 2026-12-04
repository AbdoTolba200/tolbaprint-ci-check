/// "Wait until I arrive" (spec 50.32 to 50.37).
///
/// Pure Dart state machine. It decides when a held job may be sent, never
/// sends it itself, and never guesses a condition: the user states one
/// (network, place or time) and that is the only thing that releases the job.
library;

enum HoldKind { network, place, time }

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
    if (_status != HoldStatus.waiting) return false;
    if (!_matches(s)) return false;
    if (condition.kind == HoldKind.time && now.isBefore(condition.at!)) {
      return false;
    }
    return _release(now, 'condition_met');
  }

  /// Time passes. A time condition releases itself here. Any other condition
  /// that is still unmet at the deadline asks the user (50.35).
  bool tick(DateTime now) {
    if (_status != HoldStatus.waiting) return false;
    if (condition.kind == HoldKind.time && !now.isBefore(condition.at!)) {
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
    _status = HoldStatus.sending;
    _log
      ..add(HoldLogEntry(now, 'send_now'))
      ..add(HoldLogEntry(now, 'send_claimed'));
    return true;
  }

  /// Cancel while held. Once a send was claimed it is too late.
  bool cancel(DateTime now) {
    if (!isHeld) return false;
    _status = HoldStatus.canceled;
    _log.add(HoldLogEntry(now, 'canceled'));
    return true;
  }

  void markSent(DateTime now) {
    if (_status != HoldStatus.sending) return;
    _status = HoldStatus.sent;
    _log.add(HoldLogEntry(now, 'sent'));
  }
}
