#!/bin/sh
# Regenerates the app's Baseline Profile on a connected device or emulator (API 33+) and copies it
# to app/src/main/baseline-prof.txt. Usage: tools/baseline-profile.sh
set -eu
cd "$(dirname "$0")/.."
rm -rf baselineprofile/build/outputs/connected_android_test_additional_output
./gradlew :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=one.mortendnk.files.baselineprofile.BaselineProfileGenerator \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
profile=$(find baselineprofile/build/outputs/connected_android_test_additional_output -name 'BaselineProfileGenerator_generate-*prof.txt' ! -name '*-20*' | head -n 1)
[ -n "$profile" ] || { echo "no profile generated" >&2; exit 1; }
cp "$profile" app/src/main/baseline-prof.txt
echo "Updated app/src/main/baseline-prof.txt ($(wc -l < app/src/main/baseline-prof.txt) rules)"
