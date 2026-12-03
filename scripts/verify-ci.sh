#!/usr/bin/env bash
set -euo pipefail

mkdir -p verification-evidence
trap 'adb logcat -b crash -d > verification-evidence/crash.txt || true; adb logcat -d -t 1200 > verification-evidence/logcat.txt || true' EXIT
adb install -r device-apks/full/debug/app-full-debug.apk
adb install -r device-apks/androidTest/full/debug/app-full-debug-androidTest.apk

timeout 180s adb shell am instrument -w \
  com.reniyas.justonemore.debug.test/com.reniyas.justonemore.VerificationRunner \
  | tee verification-evidence/instrumentation.txt
grep -q '^VERIFICATION_PASSED' verification-evidence/instrumentation.txt

adb shell pm clear com.reniyas.justonemore.debug
timeout 180s adb shell am instrument -w -e designEvidence true \
  com.reniyas.justonemore.debug.test/com.reniyas.justonemore.VerificationRunner \
  | tee verification-evidence/design-captures.txt
adb exec-out run-as com.reniyas.justonemore.debug tar -c -C files design-review \
  > verification-evidence/design-review.tar
tar -xf verification-evidence/design-review.tar -C verification-evidence
grep -q 'PASS Design review captures' verification-evidence/design-captures.txt
