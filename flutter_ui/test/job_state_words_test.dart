import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_state_words.dart';

/// Row 8.54: one table for a job state, and a state it does not know still says something.
///
/// The queue printed the host's own code in the row title - "HP LaserJet · FAILED" - while the
/// history printed a word for the same job from a table of its own. The row closes when every state
/// the host can send is worded from one table, an unknown state says something instead of nothing,
/// and no host identifier reaches the screen.
///
/// This test reads the host's enum out of PrintJobQueue.kt rather than repeating its names, so a
/// state added to the queue on the Kotlin side fails here the day it is added. That is the failure
/// that used to reach a screen: a new state with no word, printed as its own code.
///
/// The mutation it is written against: deleting an entry from [jobStateWords] (a state then reads as
/// "Unrecognised printer state"), or `jobStateText` returning `rawState` when the table misses.
void main() {
  /// The states the host actually sends, read from its own enum.
  List<String> hostStates() {
    final source = File(
      '../app/src/main/java/com/mtolba/printerhubpro/printing/PrintJobQueue.kt',
    );
    expect(source.existsSync(), isTrue,
        reason: 'PrintJobQueue.kt is where the queue states are declared: ${source.path}');
    final match = RegExp(r'enum\s+class\s+QueuedJobState\s*\{([^}]*)\}')
        .firstMatch(source.readAsStringSync());
    expect(match, isNotNull,
        reason: 'QueuedJobState is still declared in PrintJobQueue.kt');
    final names = match!
        .group(1)!
        .split(',')
        .map((e) => e.trim())
        .where((e) => e.isNotEmpty)
        .toList();
    expect(names, isNotEmpty);
    return names;
  }

  test('8.54: every state the queue can send has a word in both languages', () {
    for (final state in hostStates()) {
      for (final lang in ['ar', 'en']) {
        expect(jobStateWord(lang, state), isNotNull,
            reason: 'the queue can send $state and the table has no $lang word for it, '
                'so a row would fall back to the code');
      }
    }
  });

  test('8.54: the word is a word, never the host code', () {
    for (final state in hostStates()) {
      for (final lang in ['ar', 'en']) {
        final word = jobStateWord(lang, state);
        expect(word, isNotNull,
            reason: 'the queue can send $state and the table has no $lang word for it, so a row '
                'would fall back to the code');
        final rendered = jobStateText(lang, state);
        // The screen shows the table's word for this state, not the unknown-state fallback.
        expect(rendered, isNot(jobStateUnknownText(lang)),
            reason: '$state fell through to the fallback in $lang instead of reading as a word');
        // The host's wire form is the enum name, upper case (PrintJobQueue.kt:3 - QUEUED,
        // RUNNING, PAUSED, CANCELED, DONE, FAILED), and the table holds title case: "Paused" is
        // the word this row wants and PAUSED is the code that must never reach the screen. The
        // comparison is exact on purpose. An earlier form of this assertion lower-cased both
        // sides, which demanded that a correct app not render "Paused" for PAUSED, and failed at
        // 3b268d59 with expected: not 'paused', actual: 'paused'. No state in the table renders
        // as its own code in exact form, so this holds for every state the queue can send.
        expect(rendered, isNot(state),
            reason: '$state must read as a state, never as the host\'s own token');
      }
    }
  });

  test('8.54: a state the table does not know says something, and it is not the code', () {
    const unknown = 'PRINTER_ON_FIRE_3000';
    expect(jobStateWord('en', unknown), isNull);
    final text = jobStateText('en', unknown);
    expect(text, jobStateUnknownText('en'));
    expect(text.trim(), isNotEmpty);
    expect(text.contains('_'), isFalse,
        reason: 'the sentence for an unknown state must not carry the identifier');
    expect(text.contains(unknown), isFalse);
    // The same in the language the app is read in first.
    expect(jobStateText('ar', unknown), jobStateUnknownText('ar'));
  });

  test('8.54: the history\'s own name for a running job reads as running', () {
    expect(jobStateWord('en', 'active'), jobStateWord('en', 'RUNNING'));
    expect(jobStateWord('ar', 'Active'), jobStateWord('ar', 'running'));
  });

  test('8.54: case and padding in the host string do not change the word', () {
    expect(jobStateText('en', ' failed '), jobStateText('en', 'FAILED'));
    expect(jobStateText('ar', 'Done'), jobStateText('ar', 'DONE'));
  });

  test('8.54: the queue and the history read this one table, not two', () {
    final queue = File(
      'lib/src/widgets/queue_and_security.dart',
    ).readAsStringSync();
    final history = File(
      'lib/src/widgets/history_tiles.dart',
    ).readAsStringSync();

    expect(queue.contains('jobStateText(') || queue.contains('jobStateWord('), isTrue,
        reason: 'the queue row must read the shared table');
    expect(history.contains('jobStateText(') || history.contains('jobStateWord('), isTrue,
        reason: 'the history tile must read the shared table');
    // A second table is how the two surfaces drifted: the same job read as a word on one and as
    // the host's code on the other.
    expect(history.contains("'failed'"), isFalse,
        reason: 'history_tiles.dart declares no state words of its own any more');
    expect(queue.contains("'failed'"), isFalse,
        reason: 'queue_and_security.dart declares no state words of its own any more');
  });
}
