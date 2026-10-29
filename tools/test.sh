#!/usr/bin/env bash
# Unit tests for camera-free logic. Classes under test must not import android.*.
set -euo pipefail
cd "$(dirname "$0")/.."
rm -rf out/test && mkdir -p out/test
javac -encoding UTF-8 -d out/test src/com/multiexpo/Exposure.java src/com/multiexpo/CardNames.java src/com/multiexpo/MpfPreview.java src/com/multiexpo/GhostDither.java src/com/multiexpo/Blend.java src/com/multiexpo/JpegWriter.java src/com/multiexpo/Exif.java src/com/multiexpo/ThumbMaker.java test/com/multiexpo/*Test.java
for t in test/com/multiexpo/*Test.java; do
  java -cp out/test "com.multiexpo.$(basename "$t" .java)"
done
