p='test/row52_26_copy_reach_test.dart'
s=open(p,encoding='utf-8').read()

o='''                'supportedDuplexModes': ['NONE'],
              };'''
assert o in s
n='''                'supportedDuplexModes': ['NONE'],
                'supportedMediaTypes': ['Plain', 'Photo'],
                'supportedQualities': ['NORMAL', 'HIGH'],
              };'''
s=s.replace(o,n,1)

start = s.index("  testWidgets('duplex the send path could not carry is said in words, not dropped silently'")
end = s.rindex('}')
new_test = '''  testWidgets('paper type and quality chosen here travel with the job', (tester) async {
    final (bridge, calls) = await pumpScanCenter(
      tester,
      captureAnswer: savedPhoto,
      submitAnswer: {
        'ok': true,
        'traceId': 'FLUTTER_3_ghi',
        'pageCount': 1,
        'paperSizeUsed': 'A4',
      },
    );
    await openCopy(tester);
    await capturePage(tester);
    // The two rows exist only because the printer reported them.
    expect(find.byKey(const Key('cameraPages.mediaType')), findsOneWidget);
    expect(find.byKey(const Key('cameraPages.quality')), findsOneWidget);
    await tester.tap(find.byKey(const Key('cameraPages.mediaType')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Photo').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('cameraPages.quality')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('HIGH').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('cameraPages.print')));
    await tester.pumpAndSettle();
    final args = calls.lastWhere((c) => c.method == 'submitCopyPages').arguments as Map;
    expect(args['mediaType'], 'Photo');
    expect(args['quality'], 'HIGH');
    bridge.dispose();
  });
}
'''
s = s[:start] + new_test
open(p,'w',encoding='utf-8').write(s)
print('test rewritten')
