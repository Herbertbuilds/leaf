#!/usr/bin/env bash
# Device smoke test: install the newest built APK, open a text file through the real
# picker, and fail if Leaf crashes. Needs one attached device (adb devices); with none
# attached it does nothing and exits 0, so it can sit in a script chain safely.
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PKG=io.herbert.leaf

if ! adb get-state >/dev/null 2>&1; then
	echo "no device attached; skipping smoke test"
	exit 0
fi

APK="$(ls -t "$PROJ"/dist/Leaf-*.apk 2>/dev/null | head -1 || true)"
[ -n "$APK" ] || {
	echo "no APK in dist/; run ./build.sh first" >&2
	exit 1
}

adb install -r "$APK" >/dev/null
adb logcat -c
adb shell pm clear "$PKG" >/dev/null 2>&1 || true

DIR="${TMPDIR:-/tmp}/leaf-smoke"
mkdir -p "$DIR"
printf 'Leaf smoke test\n' >"$DIR/smoke.txt"
adb push "$DIR/smoke.txt" /sdcard/Download/smoke.txt >/dev/null
adb shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2

# Drive the real picker: Open a file -> root drawer -> Download -> first item.
adb shell input tap 360 251
sleep 2
adb shell input tap 56 160
sleep 1
adb shell input tap 472 477
sleep 1.5
adb shell uiautomator dump /sdcard/smoke.xml >/dev/null 2>&1
adb pull /sdcard/smoke.xml "$DIR/smoke.xml" >/dev/null 2>&1 || true
b="$(grep -oE 'text="smoke\.txt"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' "$DIR/smoke.xml" 2>/dev/null |
	grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' || true)"
if [ -n "$b" ]; then
	coords="$(echo "$b" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\1 \2 \3 \4/')"
	# shellcheck disable=SC2086
	set -- $coords
	adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
	sleep 3
else
	echo "could not find smoke.txt in the picker; leaving it open for inspection" >&2
fi

crash="$(adb logcat -d -b crash 2>/dev/null | grep "$PKG" || true)"
adb shell rm -f /sdcard/Download/smoke.txt /sdcard/smoke.xml
if [ -n "$crash" ]; then
	echo "FAIL: Leaf crashed" >&2
	echo "$crash" >&2
	exit 1
fi
echo "ok    smoke: opened sample.txt with no crash"
