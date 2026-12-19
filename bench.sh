#!/usr/bin/env bash
# Runs manual desktop-JVM benchmarks for the pure parsers (no device, no Android SDK,
# no Gradle). Timings are for comparing changes on this machine; they are not a device
# measurement and not a CI gate.
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TC="${LEAF_TOOLCHAIN:-$HOME/.cache/leaf-toolchain}"
JAVA_DIR="$(ls -d "$TC"/jdk-* 2>/dev/null | head -1 || true)"
KOTLINC="$TC/kotlinc/bin/kotlinc"
STDLIB="$TC/kotlinc/lib/kotlin-stdlib.jar"
KXML="$PROJ/tests/lib/kxml2-2.3.0.jar"

if [ -z "$JAVA_DIR" ] || [ ! -x "$KOTLINC" ]; then
	echo "Toolchain missing. See README.md -> 'Building it yourself'." >&2
	exit 1
fi
if [ ! -f "$KXML" ]; then
	echo "Missing $KXML" >&2
	echo "Fetch it with:" >&2
	echo "  curl -L -o '$KXML' https://repo1.maven.org/maven2/net/sf/kxml/kxml2/2.3.0/kxml2-2.3.0.jar" >&2
	exit 1
fi

export JAVA_HOME="$JAVA_DIR"
export PATH="$JAVA_DIR/bin:$PATH"

mkdir -p "$PROJ/build/bench"
"$KOTLINC" "$PROJ/bench/Bench.kt" "$PROJ/tests/stub" \
	"$PROJ/src/io/herbert/leaf/core" "$PROJ/src/io/herbert/leaf/format" \
	-classpath "$KXML" -nowarn -d "$PROJ/build/bench/bench.jar"
"$JAVA_DIR/bin/java" -cp "$PROJ/build/bench/bench.jar:$KXML:$STDLIB" BenchKt
