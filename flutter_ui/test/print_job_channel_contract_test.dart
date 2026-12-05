import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// Spec 8.48-8.52: the channel strings and the argument keys, checked against the Kotlin constants.
///
/// The job methods were defined in Kotlin and only ever used there: nothing compared the strings
/// Dart sends with the constants the host switches on, so a rename on either side would have
/// produced a call the host never answers, and the screen would have reported "could not change the
/// print job" with no way to see why. This reads the host's own source and compares.
///
/// The argument keys are the second half of the same contract: `index`, `fromIndex`, `toIndex`,
/// `copies` and the rest are read by PrintJobArgs on the host side, and a Dart method that spells
/// one differently sends a document index the host cannot find.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The Kotlin file that declares a method or argument constant, found from wherever the tests run
/// (flutter_ui is the working directory in CI, and the repository root elsewhere).
File _kotlinFile(String relativePath) {
  var directory = Directory.current;
  for (var depth = 0; depth < 5; depth++) {
    final candidate = File('${directory.path}/$relativePath');
    if (candidate.existsSync()) return candidate;
    final parent = directory.parent;
    if (parent.path == directory.path) break;
    directory = parent;
  }
  fail('Could not find $relativePath from ${Directory.current.path}. '
      'Run the tests from the repository root or from flutter_ui.');
}

/// Every `const val NAME = "value"` in one Kotlin file, keyed by the constant's name.
Map<String, String> _constants(String relativePath) {
  final source = _kotlinFile(relativePath).readAsStringSync();
  final pattern = RegExp(r'const val\s+(\w+)\s*=\s*"([^"]*)"');
  final values = <String, String>{};
  for (final match in pattern.allMatches(source)) {
    values[match.group(1)!] = match.group(2)!;
  }
  return values;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const contractPath = 'app/src/main/java/com/mtolba/printerhubpro/flutter/FlutterUiBridgeContract.kt';
  const argsPath = 'app/src/main/java/com/mtolba/printerhubpro/printing/PrintJobArgs.kt';

  late Map<String, String> contract;
  late Map<String, String> argumentKeys;
  late List<MethodCall> calls;

  setUp(() {
    contract = _constants(contractPath);
    argumentKeys = _constants(argsPath);
    calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      // Every job method answers with the job state, which is what the bridge expects back.
      return <String, dynamic>{'documentCount': 0, 'documents': <dynamic>[]};
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  String constant(Map<String, String> table, String name) {
    final value = table[name];
    expect(value, isNotNull, reason: '$name is not declared in the Kotlin contract');
    return value!;
  }

  test('PrintJobChannelTheJobMethodsMatchTheKotlinConstants', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);

    await bridge.pickPrintSourceAppend();
    await bridge.refreshPrintJobState();
    await bridge.removePrintSource(2);
    await bridge.movePrintSource(1, 0);
    await bridge.setDocumentOptions(1, copies: 3);
    await bridge.setPrintJobOptions(copies: 4);
    await bridge.submitPrintJob(<String, dynamic>{'printerId': 'p1'});

    final sent = calls.map((call) => call.method).toList();
    expect(sent, <String>[
      constant(contract, 'METHOD_PICK_PRINT_SOURCE_APPEND'),
      constant(contract, 'METHOD_GET_PRINT_JOB_STATE'),
      constant(contract, 'METHOD_REMOVE_PRINT_SOURCE'),
      constant(contract, 'METHOD_MOVE_PRINT_SOURCE'),
      constant(contract, 'METHOD_SET_DOCUMENT_OPTIONS'),
      constant(contract, 'METHOD_SET_PRINT_JOB_OPTIONS'),
      constant(contract, 'METHOD_SUBMIT_PRINT_JOB'),
    ]);
  });

  test('PrintJobChannelTheArgumentKeysMatchTheKotlinConstants', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);

    await bridge.removePrintSource(2);
    await bridge.movePrintSource(1, 0);
    await bridge.setDocumentOptions(1, copies: 3, duplex: true, colorMode: 'MONO', paperSize: 'A4');
    await bridge.setPrintJobOptions(copies: 4);

    Map<dynamic, dynamic> argumentsOf(MethodCall call) {
      final raw = call.arguments;
      return raw is Map ? Map<dynamic, dynamic>.from(raw) : <dynamic, dynamic>{};
    }

    // removePrintSource: the index the host reads with PrintJobArgs.index().
    expect(argumentsOf(calls[0]).keys, <String>[constant(argumentKeys, 'INDEX')]);
    expect(argumentsOf(calls[0])[constant(argumentKeys, 'INDEX')], 2);

    // movePrintSource: both ends of the move, spelled the way the host reads them.
    expect(argumentsOf(calls[1]).keys.toSet(), <String>{
      constant(argumentKeys, 'FROM_INDEX'),
      constant(argumentKeys, 'TO_INDEX'),
    });
    expect(argumentsOf(calls[1])[constant(argumentKeys, 'FROM_INDEX')], 1);
    expect(argumentsOf(calls[1])[constant(argumentKeys, 'TO_INDEX')], 0);

    // setDocumentOptions: the index plus only the overrides that were given.
    final documentOptions = argumentsOf(calls[2]);
    expect(documentOptions[constant(argumentKeys, 'INDEX')], 1);
    expect(documentOptions[constant(argumentKeys, 'COPIES')], 3);
    expect(documentOptions[constant(argumentKeys, 'DUPLEX')], true);
    expect(documentOptions[constant(argumentKeys, 'COLOR_MODE')], 'MONO');
    expect(documentOptions[constant(argumentKeys, 'PAPER_SIZE')], 'A4');
    expect(documentOptions.containsKey(constant(argumentKeys, 'PAGES_PER_SHEET')), isFalse,
        reason: 'a field that was not given is not sent: the job value applies');

    // setPrintJobOptions: the job's own options, with no index.
    final jobOptions = argumentsOf(calls[3]);
    expect(jobOptions.keys, <String>[constant(argumentKeys, 'COPIES')]);
    expect(jobOptions[constant(argumentKeys, 'COPIES')], 4);
  });
}
