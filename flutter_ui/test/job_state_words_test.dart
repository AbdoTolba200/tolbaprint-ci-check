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
        // The screen shows the table's word for this state, not the host's token and not the
        // unknown-state fallback.
        expect(jobStateText(lang, state), isNot(jobStateUnknownText(lang)),
            reason: '$state fell through to the fallback in $lang instead of reading as a word');
        if (lang == 'ar') {
          // This half can only be asserted in Arabic. In English the word for a state is often
          // the code itself - PAUSED reads "Paused", canceled reads "Canceled" - so demanding
          // that the rendered text differ from the code would fail on a correct app, which is
          // what it did at the tree: expected: not 'paused', actual: 'paused', for a table that
          // maps paused to Paused and موقوفة. An Arabic word can never be an ASCII code, so this
          // is where a fallback-to-code regression is caught.
          expect(word!.toLowerCase(), isNot(state.toLowerCase()),
              reason: '$state must read as a state in Arabic, not as itself');
        }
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
