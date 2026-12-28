#!/bin/sh
# Runs inside the test container as user builder. The repository files come in on stdin as a tar. The pull request CI
# machine has little memory, so the build runs as two Gradle runs one after another: first all compiling, then the
# tests of core and app. The first run ends its Gradle process, so the compiler's memory is free again before a test
# process starts. It sums the test results and fails when a run fails or when no test ran.
# A line that starts with "--- " goes into the CI job log with its time, so each step and each failed test shows there,
# also when a later step runs out of time.
mkdir src && tar -x -C src && cd src || exit 1
# Every Java process here, the test processes too, gets the small garbage collector and only the quick compiler. The
# two heap ratios make the collector hand memory back after a full collection, so a process keeps little more memory
# than it uses: the app test process stays about 110 MB smaller.
export JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=240m \
-XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20"
status=0
# A fresh copy has nothing to compile again, so the bookkeeping for a next incremental build is left out.
step() {
  echo "--- $1"
  shift
  gradle --console=plain --no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xmx1g" \
    -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.incremental=false -Pksp.incremental=false "$@" \
    || status=$?
}
# Names each failed test of one module, as Class > test.
failed_tests() {
  find "$1/build/test-results" -name "TEST-*.xml" -exec awk '
    /<testcase / { match($0, /name="[^"]*"/); test = substr($0, RSTART + 6, RLENGTH - 7)
                   match($0, /classname="[^"]*"/); n = split(substr($0, RSTART + 11, RLENGTH - 12), part, ".") }
    /<failure/ { print "--- failed: " part[n] " > " test }' {} + 2>/dev/null
}
step compile :core:compileDebugUnitTestKotlin :app:compileDebugUnitTestKotlin
if [ "$status" -eq 0 ]; then
  # With --continue the app tests also run when a core test fails.
  step tests -I docker/test-progress.gradle --continue :core:testDebugUnitTest :app:testDebugUnitTest
  failed_tests core
  failed_tests app
fi
echo "--- summary"
results=$(find . -path "*/build/test-results/*" -name "TEST-*.xml")
runs=$(echo "$results" | xargs -r cat | grep -o "<testsuite [^>]*" | sed 's/.* tests="\([0-9]*\)".*/\1/' \
  | awk '{n += $1} END {print n+0}')
echo "test.sh: $runs test runs"
# The log shows only the test names, so the start of the first failure tells why.
first=$(echo "$results" | xargs -r grep -l "<failure" | head -1)
if [ -n "$first" ]; then
  echo "test.sh: first failure, in $(basename "$first"):"
  sed -n '/<failure/,/<\/failure>/p' "$first" | head -25
fi
if [ "$status" -eq 0 ] && [ "$runs" -eq 0 ]; then
  echo "test.sh: Gradle ran no tests" >&2
  status=1
fi
exit "$status"
