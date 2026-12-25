#!/bin/sh
# Runs inside the test container as user builder. The repository files come in on stdin as a tar. It sums the test
# results of all variants, so a test that runs for debug and release counts twice, and fails when Gradle passed
# without running a test.
mkdir src && tar -x -C src && cd src || exit 1
status=0
gradle --console=plain --max-workers=2 -Dorg.gradle.jvmargs=-Xmx2g -Pkotlin.compiler.execution.strategy=in-process test || status=$?
runs=$(find . -path "*/build/test-results/*" -name "TEST-*.xml" -exec cat {} + \
  | grep -o "<testsuite [^>]*" | sed 's/.* tests="\([0-9]*\)".*/\1/' \
  | awk '{n += $1} END {print n+0}')
echo "test.sh: $runs test runs"
if [ "$status" -eq 0 ] && [ "$runs" -eq 0 ]; then
  echo "test.sh: Gradle ran no tests" >&2
  status=1
fi
exit "$status"
