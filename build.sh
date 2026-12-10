#!/usr/bin/env bash
#
# Build Leaf without Gradle: aapt2 -> kotlinc -> d8 -> zipalign -> apksigner.
# Needs a JRE/JDK 17, Android build-tools and platform, and the Kotlin compiler.
# See README.md for the one-time toolchain setup.
#
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TC="${LEAF_TOOLCHAIN:-$HOME/.cache/leaf-toolchain}"
BUILD="$PROJ/build"
DIST="$PROJ/dist"

JAVA_HOME_DIR="$(ls -d "$TC"/jdk-* 2>/dev/null | head -1 || true)"
BT="${LEAF_BUILD_TOOLS:-}"
if [ -z "$BT" ]; then
	BT="$(ls -d "$TC"/sdk/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
fi
PLATFORM=""
MANIFEST="$PROJ/AndroidManifest.xml"
VERSION_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -1)"
VERSION_CODE="$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' "$MANIFEST" | head -1)"
TARGET_SDK="$(sed -n 's/.*android:targetSdkVersion="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -1)"
MIN_SDK="$(sed -n 's/.*android:minSdkVersion="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -1)"
TARGET_SDK="${TARGET_SDK:-35}"
MIN_SDK="${MIN_SDK:-26}"
# Compile against the platform that matches targetSdk when present, then fall back to
# the highest one installed. A platform jar one API behind targetSdk is normal and fine
# for the APIs Leaf uses; a missing one is not.
for api in "$TARGET_SDK" 35 34; do
	if [ -f "$TC/sdk/platforms/android-$api/android.jar" ]; then
		PLATFORM="$TC/sdk/platforms/android-$api/android.jar"
		break
	fi
done
if [ -z "$PLATFORM" ]; then
	echo "Missing an Android platform jar under $TC/sdk/platforms" >&2
	echo "See README.md -> 'Building it yourself'." >&2
	exit 1
fi
KOTLINC="$TC/kotlinc/bin/kotlinc"
STDLIB="$TC/kotlinc/lib/kotlin-stdlib.jar"

# d8 from build-tools 34 (R8 8.2) cannot parse Kotlin 2.0 metadata: it prints
# "Unexpected error" and still writes a dex. A newer standalone r8.jar, shipped with
# the Android SDK's cmdline-tools, parses it cleanly. Prefer one when present; the
# gate below refuses to ship a dex if the chosen backend still reports an error.
R8_JAR="${LEAF_R8:-}"
if [ -z "$R8_JAR" ]; then
	for candidate in \
		"$HOME/Android/Sdk/cmdline-tools/latest/lib/r8.jar" \
		"${ANDROID_HOME:-}/cmdline-tools/latest/lib/r8.jar" \
		"${ANDROID_SDK_ROOT:-}/cmdline-tools/latest/lib/r8.jar"; do
		if [ -f "$candidate" ]; then
			R8_JAR="$candidate"
			break
		fi
	done
fi

for p in "$JAVA_HOME_DIR" "$BT/aapt2" "$BT/apksigner" "$BT/zipalign" "$PLATFORM" "$KOTLINC" "$STDLIB"; do
	if [ -z "$p" ] || [ ! -e "$p" ]; then
		echo "Missing toolchain piece: ${p:-JRE/JDK}" >&2
		echo "See README.md -> 'Building it yourself'." >&2
		exit 1
	fi
done

export JAVA_HOME="$JAVA_HOME_DIR"
export PATH="$JAVA_HOME_DIR/bin:$PATH"

# Single source of truth for the version: the manifest. Keeping the numbers here as well
# meant the APK name, the info sheet and the README could (and did) drift apart.
if [ -z "$VERSION_NAME" ] || [ -z "$VERSION_CODE" ]; then
	echo "Could not read versionCode/versionName from $MANIFEST" >&2
	exit 1
fi
APK="$DIST/Leaf-$VERSION_NAME.apk"

echo "==> resources"
rm -rf "$BUILD"
mkdir -p "$BUILD/dex" "$BUILD/gen" "$DIST"
"$BT/aapt2" compile --dir "$PROJ/res" -o "$BUILD/res.zip"

echo "==> link manifest"
"$BT/aapt2" link \
	-o "$BUILD/app.unsigned.apk" \
	-I "$PLATFORM" \
	--manifest "$MANIFEST" \
	--min-sdk-version "$MIN_SDK" \
	--target-sdk-version "$TARGET_SDK" \
	--version-code "$VERSION_CODE" \
	--version-name "$VERSION_NAME" \
	--auto-add-overlay \
	--java "$BUILD/gen" \
	"$BUILD/res.zip"

echo "==> kotlin"
"$KOTLINC" "$PROJ/src" "$BUILD/gen" \
	-classpath "$PLATFORM" \
	-jvm-target 11 \
	-d "$BUILD/classes.jar"

echo "==> dex (d8)"
DEX_LOG="$BUILD/d8.log"
# d8 reports Kotlin metadata it cannot parse as a WARNING and still writes dex, so a
# release APK built on that warning is shipping a result the tool calls "Unexpected
# error". Use a modern standalone r8.jar when one is available, otherwise the
# build-tools d8; either way the dex output is only accepted when it is error-free.
if [ -n "$R8_JAR" ]; then
	if ! "$JAVA_HOME/bin/java" -cp "$R8_JAR" com.android.tools.r8.D8 \
		--release --min-api 26 --lib "$PLATFORM" \
		--output "$BUILD/dex" \
		"$BUILD/classes.jar" "$STDLIB" 2>"$DEX_LOG"; then
		cat "$DEX_LOG" >&2
		echo "d8 failed; no APK produced." >&2
		exit 1
	fi
else
	if ! "$BT/d8" --release --min-api 26 --lib "$PLATFORM" \
		--output "$BUILD/dex" \
		"$BUILD/classes.jar" "$STDLIB" 2>"$DEX_LOG"; then
		cat "$DEX_LOG" >&2
		echo "d8 failed; no APK produced." >&2
		exit 1
	fi
fi
if grep -qiE "unexpected error|malformed kotlin.Metadata" "$DEX_LOG"; then
	echo "d8 reported a Kotlin-metadata error; refusing to ship the APK:" >&2
	grep -iE -A2 -m5 "unexpected error|malformed kotlin.Metadata" "$DEX_LOG" >&2 || true
	echo >&2
	echo "Set LEAF_R8 to a newer r8.jar (the Android SDK's cmdline-tools ships one)" >&2
	echo "or LEAF_BUILD_TOOLS to a build-tools dir whose d8 matches this Kotlin." >&2
	exit 1
fi

echo "==> package"
python3 - "$BUILD/app.unsigned.apk" "$BUILD/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY

echo "==> align"
"$BT/zipalign" -f 4 "$BUILD/app.unsigned.apk" "$BUILD/app.aligned.apk"

echo "==> sign"
KS="$PROJ/leaf-release.keystore"
KS_TYPE=""
# The default keeps existing builds updatable; set LEAF_KEYSTORE_PASS to use another
# key without putting the password on the command line.
KS_PASS="${LEAF_KEYSTORE_PASS:-leaf-leaf-leaf}"
export LEAF_KEYSTORE_PASS="$KS_PASS"
if [ ! -f "$KS" ]; then
	if command -v keytool >/dev/null 2>&1; then
		keytool -genkeypair -keystore "$KS" -alias leaf \
			-keyalg RSA -keysize 2048 -validity 10000 \
			-storepass "$KS_PASS" -keypass "$KS_PASS" \
			-dname "CN=Leaf, O=Personal, C=US" >/dev/null 2>&1
	else
		# No JDK keytool around: build the same self-signed key with openssl.
		tmp="$(mktemp -d)"
		openssl req -x509 -newkey rsa:2048 -nodes \
			-keyout "$tmp/key.pem" -out "$tmp/cert.pem" -days 10000 \
			-subj "/CN=Leaf/O=Personal/C=US" >/dev/null 2>&1
		openssl pkcs12 -export -inkey "$tmp/key.pem" -in "$tmp/cert.pem" \
			-out "$KS" -name leaf -passout "pass:$KS_PASS" >/dev/null 2>&1
		rm -rf "$tmp"
		KS_TYPE="PKCS12"
	fi
	echo "    generated $KS (alias: leaf) — keep this file and its password"
fi

SIGN_ARGS=(--ks "$KS" --ks-key-alias leaf
	--ks-pass env:LEAF_KEYSTORE_PASS --key-pass env:LEAF_KEYSTORE_PASS
	--min-sdk-version "$MIN_SDK")
if [ -n "$KS_TYPE" ]; then SIGN_ARGS+=(--ks-type "$KS_TYPE"); fi

"$BT/apksigner" sign "${SIGN_ARGS[@]}" --out "$APK" "$BUILD/app.aligned.apk"

echo "==> verify"
"$BT/apksigner" verify --print-certs "$APK" | head -4
"$BT/aapt2" dump badging "$APK" | head -6
ls -lh "$APK"
echo "done: $APK"
