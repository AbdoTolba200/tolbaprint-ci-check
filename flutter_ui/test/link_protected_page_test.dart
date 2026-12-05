import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/link_print_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/shared_link_sheet.dart';

/// Spec 52.23: «صفحة محمية تُرفض برسالة مفهومة» - a protected page is refused with an understandable message.
///
/// What this asserts: a page that asks for a login or a subscription is answered with the protected-page sentence and
/// its status, not with the generic "the server answered with an HTTP error". Delete the 401/403 branch and the first
/// two tests fail by name; make every HTTP code protected and the last test fails.
void main() {
  test('a sign-in or subscription page is answered as protected, in both languages', () {
    expect(linkReasonKey('HTTP_401'), 'rProtected');
    expect(linkReasonKey('HTTP_403'), 'rProtected');
    expect(linkReasonKey('PAGE_PROTECTED'), 'rProtected');
    expect(linkReasonText('ar', 'HTTP_403'), contains('محمية'));
    expect(linkReasonText('en', 'HTTP_401'), contains('protected'));
  });

  test('the status stays visible, so the user can tell 401 from 403', () {
    expect(linkReasonText('en', 'HTTP_403'), contains('403'));
    expect(linkReasonText('en', 'HTTP_401'), contains('401'));
  });

  test('the message says nothing was printed', () {
    expect(linkReasonText('en', 'HTTP_403'), contains('Nothing was printed'));
    expect(linkReasonText('ar', 'HTTP_401'), contains('لم يُطبع شيء'));
  });

  test('other server errors keep the generic HTTP sentence', () {
    expect(linkReasonKey('HTTP_500'), 'rHttp');
    expect(linkReasonText('en', 'HTTP_500'), isNot(contains('protected')));
  });
}
