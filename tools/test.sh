#!/usr/bin/env bash
# Unit tests for camera-free logic. Classes under test must not import android.* (tools/pure-sources.txt).
set -euo pipefail
cd "$(dirname "$0")/.."
rm -rf out/test && mkdir -p out/test
javac -encoding UTF-8 -d out/test $(grep -v '^#' tools/pure-sources.txt) test/com/multiexpo/*Test.java
for t in test/com/multiexpo/*Test.java; do
  java -cp out/test "com.multiexpo.$(basename "$t" .java)"
done
