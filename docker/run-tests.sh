#!/bin/sh
# Runs inside the test container as user builder. The repository files come in on stdin as a tar. The pull request CI
# machine may have only about 3 GB, so the build runs as separate Gradle runs one after another: first all compiling,
# then the core tests, then the app tests. Each run ends its Gradle process, so the compiler's memory is free again
# before a test process starts. It sums the test results and fails when a run fails or when no test ran.
mkdir src && tar -x -C src && cd src || exit 1
status=0
step() {
  gradle --console=plain --no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xmx1g -XX:+UseSerialGC" \
    -Pkotlin.compiler.execution.strategy=in-process "$@" || status=$?
}
step :core:compileDebugUnitTestKotlin :app:compileDebugUnitTestKotlin
if [ "$status" -eq 0 ]; then
  step :core:testDebugUnitTest
  step :app:testDebugUnitTest
fi
runs=$(find . -path "*/build/test-results/*" -name "TEST-*.xml" -exec cat {} + \
  | grep -o "<testsuite [^>]*" | sed 's/.* tests="\([0-9]*\)".*/\1/' \
  | awk '{n += $1} END {print n+0}')
echo "test.sh: $runs test runs"
if [ "$status" -eq 0 ] && [ "$runs" -eq 0 ]; then
  echo "test.sh: Gradle ran no tests" >&2
  status=1
fi
exit "$status"
