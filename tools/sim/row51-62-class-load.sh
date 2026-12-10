#!/usr/bin/env bash
# Isolated 51.62 observer. Other tests can instantiate a candidate and contaminate ART.
set -euo pipefail
test_apk=$(find app/build/outputs/apk/androidTest/debug -name '*x86_64*.apk' -print -quit)
if [ -z "$test_apk" ]; then
  test_apk=$(find app/build/outputs/apk/androidTest/debug -name 'app-debug-androidTest.apk' -print -quit)
fi
test -n "$test_apk"
timeout 60 adb install -r "$test_apk"
timeout 10 adb shell am force-stop com.mtolba.printerhubpro
mkdir -p app/build/outputs/row51-62
probe=app/build/outputs/row51-62/class-load.txt
timeout 150 adb shell am instrument -w -r \
  -e class com.mtolba.printerhubpro.acceptance.Row51_62FrameworkClassLoadTest \
  -e row5162Isolated true \
  com.mtolba.printerhubpro.test/androidx.test.runner.AndroidJUnitRunner > "$probe" 2>&1 || true
cat "$probe"
{ echo '### 51.62: Android class-load observation'; grep -F 'ROW51_62 ' "$probe" || true; } >> "$GITHUB_STEP_SUMMARY"
# am instrument may exit zero for a failing assertion. Check that it wrote a result and ran one test.
grep -Fq 'ROW51_62 RESULT' "$probe" && grep -Fq 'OK (1 test)' "$probe"
