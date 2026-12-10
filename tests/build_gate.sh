#!/usr/bin/env bash
# Asserts build.sh refuses to produce an APK when d8 reports a Kotlin-metadata error.
#   ./tests/build_gate.sh
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TC="${LEAF_TOOLCHAIN:-$HOME/.cache/leaf-toolchain}"
BT34="$TC/sdk/build-tools/34.0.0"

fail() {
	echo "FAIL: $*" >&2
	exit 1
}

# 1. The normal build must succeed and stay free of metadata errors.
out="$("$PROJ/build.sh" 2>&1)" || fail "normal build exited non-zero"
grep -qiE "unexpected error|malformed kotlin.Metadata" <<<"$out" &&
	fail "normal build printed a d8 metadata error"
echo "ok    normal build is clean"

# 2. A d8 that cannot parse the metadata must make the build fail, not ship.
if [ -f "$BT34/lib/d8.jar" ]; then
	if LEAF_R8="$BT34/lib/d8.jar" "$PROJ/build.sh" >/dev/null 2>&1; then
		fail "build.sh shipped an APK despite a d8 metadata error"
	fi
	echo "ok    build gate refuses an APK on a d8 metadata error"
else
	echo "skip  build-tools 34 d8 not present (no known-bad backend to test)"
fi
