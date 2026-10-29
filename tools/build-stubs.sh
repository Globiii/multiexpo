#!/usr/bin/env bash
# Assembles OpenMemories-Framework's Sony API stubs (jasmin .j files) into libs/sony-stubs.jar.
# Compile-only: the real classes live on the camera. Re-run only if reference/ is updated.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JASMIN_JAR:=$HOME/Android/tools/jasmin-2.4/jasmin.jar}"
SRC=reference/OpenMemories-Framework/stubs/src/main/jasmin
OUT=out/stubs
rm -rf "$OUT" && mkdir -p "$OUT" libs
( cd "$SRC" && find . -name '*.j' -printf '%P\n' | sort > "$OLDPWD/out/stubs.txt" )
( cd "$SRC" && java -jar "$JASMIN_JAR" -d "$OLDPWD/$OUT" $(cat "$OLDPWD/out/stubs.txt") ) | grep -v '^Generated:' || true
jar cf libs/sony-stubs.jar -C "$OUT" .
echo "stubs: $(find "$OUT" -name '*.class' | wc -l) classes -> libs/sony-stubs.jar"
