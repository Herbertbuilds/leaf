#!/usr/bin/env bash
# Device smoke test: install the newest built APK, open a text file through the real
# document provider, and fail if Leaf crashes. Needs one attached device (adb devices);
# with none attached it does nothing and exits 0, so it can sit in a script chain safely.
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
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 2

# Open through the document provider with a one-shot read grant. This is the same URI
# shape the system picker returns, but it does not depend on screen size, OEM picker
# layout or hardcoded tap coordinates.
adb shell am start -W -a android.intent.action.VIEW \
	-d "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fsmoke.txt" \
	-t text/plain --grant-read-uri-permission -n "$PKG/.ReaderActivity" >/dev/null
sleep 3

pid="$(adb shell pidof "$PKG" 2>/dev/null || true)"
if [ -z "$pid" ]; then
	echo "FAIL: Leaf is not running after opening smoke.txt" >&2
	exit 1
fi
crash="$(adb logcat -d -b crash 2>/dev/null | grep "$PKG" || true)"
adb shell rm -f /sdcard/Download/smoke.txt
if [ -n "$crash" ]; then
	echo "FAIL: Leaf crashed" >&2
	echo "$crash" >&2
	exit 1
fi
echo "ok    smoke: smoke.txt opened with no crash"
