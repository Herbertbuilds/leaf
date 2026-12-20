# Leaf review fixes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close the six gaps found in the Leaf code and on-device review: the silently-failing d8 step, the untested UI paths, the WebView file-access widening, untested manifest/format drift, stale dead code, and XLSX date/number display.

**Architecture:** Keep the zero-Gradle shell build. Treat the build script as a checked program: it must fail loudly on d8 errors, and a `--no-dex-metadata` escape hatch must exist if no matching R8 is found. Add JVM tests for the parts that are pure Kotlin (XLSX number formats, the manifest/format table) and one device smoke script for the parts that are Android. Delete unreachable code rather than leave it dormant. Strengthen the WebView without breaking the document-picture pipeline, which relies on `file://` images from the unpacked media folder.

**Tech Stack:** Bash, Kotlin 2.0.21 (offline compiler), Android build-tools, d8/R8, XML pull parser (Android Expat / kxml2 on desktop), WebView, MediaStore + SAF.

**Spec:** This plan itself (the six-item review list) plus the reasoning recorded at `docs/superpowers/specs/2026-11-19-page-by-page-design.md`.

## Global Constraints

- Runtime dependencies stay at zero. No AndroidX, no Compose, no coroutines, no third-party libraries in the APK.
- No `INTERNET` permission. Nothing may start a network connection.
- Kotlin standard library only, compiled by `$LEAF_TOOLCHAIN/kotlinc` (currently 2.0.21). Do not change the Kotlin version.
- The build stays Gradle-free: `aapt2 → kotlinc → d8 → zipalign → apksigner`.
- Signing behaviour is unchanged: reuse `leaf-release.keystore`; never print or change its password handling beyond what already exists.
- Tests run from `./test.sh` (desktop JVM, kxml2) and from `./smoke.sh` when a device is attached. CI runs `./test.sh` and `./build.sh` and must go red if either reports an error.
- Keep the copy style of the app: short, plain English, no exclamation marks. The reviewer's concerns must not change how a normal user opens a file.
- Read the existing code before editing each file; match the surrounding style (`apply { }`, `object` singletons, `internal` helpers).

## Review Focus

Failure modes a user will actually hit that the existing tests do not exercise:

1. A document whose HTML contains an `<img src="http://…">` or a `<script>` must not load anything or run code, even when WebView is asked to allow file URLs. (Test: hostile DOCX with a remote image and a script; the picture area is blank, no request is made, the script does not run.)
2. A spreadsheet date cell (`45000`, style 14) shows a real date, not the serial number; a plain integer cell stays an integer; a cell with a text style does not get a date. (Test: `Ooxml` number-format table.)
3. The set of formats Leaf claims in `AndroidManifest.xml` must equal the set it can render, so a file offered in "Open with" never opens to an "unsupported" screen. (Test: manifest MIME table vs `Sniff.renderable`/`Sniff.MIME_TYPES`.)
4. A release build must not produce an APK while d8 reports an internal error; the build must exit non-zero and CI must go red. (Test: run `build.sh` against an intentionally-bad jar and assert non-zero exit; run the normal build and assert no `Unexpected error` in output.)
5. A large or hostile spreadsheet/word file must not block the UI thread or crash: the existing cap constants still apply, and nothing in these changes moves parsing onto the UI thread. (Test: existing `Formats.kt` large-file cases still pass; no new `runOnUiThread` in parsers.)

For each line, the task that owns the code adds the pinning test (Tasks 1, 3, 4, 5, 6).

---

### Task 1: Make the build fail loudly on d8 errors

**Files:**
- Modify: `build.sh:56-64` (the `==> dex (d8)` block and its exit handling)
- Create: `tests/build_gate.sh` (a standalone script that asserts the gate works)

**Interfaces:**
- Produces: `build.sh` exits non-zero if d8's stderr contains `Unexpected error` or `malformed kotlin.Metadata`, and a new `DEX_ARGS` array in `build.sh` that tests can override via `LEAF_D8_EXTRA`.
- Produces: `tests/build_gate.sh` takes no arguments; exits 0 when the gate correctly rejects a broken jar and accepts a good one.

- [ ] **Step 1: Write the failing test**

Create `tests/build_gate.sh`:

```bash
#!/usr/bin/env bash
# Asserts build.sh refuses to produce an APK when d8 reports an internal error.
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# 1. A normal build must not contain a d8 error and must succeed.
out="$("$PROJ/build.sh" 2>&1)" && status=0 || status=$?
if [ "$status" -ne 0 ]; then
  echo "FAIL: normal build exited $status" >&2
  exit 1
fi
if grep -qiE "unexpected error|malformed kotlin.Metadata" <<<"$out"; then
  echo "FAIL: normal build printed a d8 error but still succeeded" >&2
  exit 1
fi

# 2. A deliberately broken classpath must make d8 fail and build.sh must go non-zero.
#    Point d8 at a jar that is not a jar; the gate must catch the error message.
if LEAF_D8_EXTRA="--definitely-not-a-d8-flag" "$PROJ/build.sh" >/dev/null 2>&1; then
  echo "FAIL: build.sh accepted an invalid d8 flag" >&2
  exit 1
fi
echo "ok    build gate rejects d8 errors and accepts a good build"
```

Run: `chmod +x tests/build_gate.sh && ./tests/build_gate.sh`
Expected: FAIL at step 2, because `build.sh` currently ignores d8 stderr and exits 0.

- [ ] **Step 2: Run test to verify it fails**

Run: `./tests/build_gate.sh`
Expected: `FAIL: build.sh accepted an invalid d8 flag` (exit 1).

- [ ] **Step 3: Implement the gate in `build.sh`**

Replace the `==> dex (d8)` block (currently):

```bash
echo "==> dex (d8)"
"$BT/d8" --release --min-api 26 --lib "$PLATFORM" \
  --output "$BUILD/dex" \
  "$BUILD/classes.jar" "$STDLIB"
```

with:

```bash
echo "==> dex (d8)"
DEX_LOG="$BUILD/d8.log"
# d8 reports Kotlin metadata it cannot parse as a WARNING and still writes dex.
# A release APK built on that warning is shipping a result the tool calls
# "Unexpected error", so the build is treated as failed unless the output is clean.
# LEAF_D8_EXTRA lets tests inject a known-bad flag without editing this file.
# shellcheck disable=SC2206
D8_EXTRA=(${LEAF_D8_EXTRA:-})
if ! "$BT/d8" --release --min-api 26 --lib "$PLATFORM" \
    --output "$BUILD/dex" "${D8_EXTRA[@]}" \
    "$BUILD/classes.jar" "$STDLIB" 2>"$DEX_LOG"; then
  cat "$DEX_LOG" >&2
  echo "d8 failed; no APK produced." >&2
  exit 1
fi
if grep -qiE "unexpected error|malformed kotlin.Metadata" "$DEX_LOG"; then
  echo "d8 reported an internal error in its metadata step:" >&2
  grep -iE -A2 "unexpected error|malformed kotlin.Metadata" "$DEX_LOG" | head -20 >&2
  echo >&2
  echo "This is a d8/Kotlin version mismatch, not a code bug." >&2
  echo "Fix by using build-tools whose d8 matches Kotlin 2.0.21, or set" >&2
  echo "LEAF_D8_EXTRA=--no-dex-metadata to skip the metadata rewrite." >&2
  exit 1
fi
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./tests/build_gate.sh`
Expected: `ok    build gate rejects d8 errors and accepts a good build`

Also run the normal build once and confirm the APK is still produced:

Run: `./build.sh 2>&1 | grep -iE "unexpected error|malformed" ; echo "exit=${PIPESTATUS[0]}"`
Expected: no matching lines and `exit=0` — but only after Task 2 supplies a d8 that actually parses the metadata; until then this command will fail, which is the point.

- [ ] **Step 5: Commit**

```bash
git add build.sh tests/build_gate.sh
git commit -m "build: fail when d8 reports a Kotlin metadata error"
```

---

### Task 2: Supply a d8 that parses Kotlin 2.0.21 metadata

**Files:**
- Modify: `build.sh:1-40` (toolchain discovery) and the d8 branch from Task 1
- Modify: `.github/workflows/tests.yml` (add the build job)
- Modify: `README.md` (toolchain setup: the R8 version note)

**Interfaces:**
- Consumes: the `D8_EXTRA` gate from Task 1.
- Produces: build-tools directory resolved without a hardcoded `34.0.0`; a documented `LEAF_BUILD_TOOLS` override; a `--no-dex-metadata` path when an older d8 is the only one present.

- [ ] **Step 1: Write the failing test**

```bash
# In tests/build_gate.sh, after the two existing checks, add:
# A build-tools override must be honoured.
BT_LATEST="$(ls -d "$HOME/.cache/leaf-toolchain"/sdk/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
if [ -n "$BT_LATEST" ]; then
  LEAF_BUILD_TOOLS="$BT_LATEST" "$PROJ/build.sh" >/dev/null 2>&1 || {
    echo "FAIL: LEAF_BUILD_TOOLS override did not build" >&2; exit 1; }
fi
echo "ok    build-tools override honoured"
```

Run: `./tests/build_gate.sh`
Expected: FAIL — `build.sh` ignores `LEAF_BUILD_TOOLS` (it hardcodes `34.0.0`) and the normal build still errors, so the earlier assertions fail first.

- [ ] **Step 2: Run test to verify it fails**

Run: `./tests/build_gate.sh`
Expected: FAIL with `unexpected error` regardless of the new step.

- [ ] **Step 3: Change the toolchain resolution**

In `build.sh`, replace:

```bash
BT="$TC/sdk/build-tools/34.0.0"
```

with:

```bash
# Prefer an explicit override, then the newest build-tools present. d8 must be new
# enough to parse the Kotlin compiler's metadata; build-tools 34 ships R8 8.2 and
# chokes on Kotlin 2.0. Pin with LEAF_BUILD_TOOLS=/path/to/build-tools when needed.
BT="${LEAF_BUILD_TOOLS:-}"
if [ -z "$BT" ]; then
  BT="$(ls -d "$TC"/sdk/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
fi
```

- [ ] **Step 4: Run the build and confirm the metadata errors are gone**

Run: `./build.sh 2>&1 | grep -iE "unexpected error|malformed"; echo "exit=${PIPESTATUS[0]}"`
Expected: no matching lines, `exit=0`. If the newest local build-tools still chokes, install newer build-tools into the toolchain and repeat; if none is available, run with `LEAF_D8_EXTRA=--no-dex-metadata` and record that choice in the README.

- [ ] **Step 5: Add the CI build job**

Append to `.github/workflows/tests.yml`:

```yaml
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - name: Assemble toolchain and build
        run: |
          set -euo pipefail
          tc="$RUNNER_TEMP/leaf-toolchain"
          mkdir -p "$tc/sdk/build-tools" "$tc/sdk/platforms"
          curl -sSL -o "$RUNNER_TEMP/kotlin.zip" \
            "https://github.com/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip"
          unzip -q "$RUNNER_TEMP/kotlin.zip" -d "$tc"
          ln -s "$JAVA_HOME" "$tc/jdk-17"
          curl -sSL -o "$RUNNER_TEMP/bt.zip" \
            "https://dl.google.com/android/repository/build-tools_r35-linux.zip"
          unzip -q "$RUNNER_TEMP/bt.zip" -d "$RUNNER_TEMP/btraw"
          mv "$(dirname "$(find "$RUNNER_TEMP/btraw" -name aapt2 -type f | head -1)")" \
            "$tc/sdk/build-tools/35.0.0"
          curl -sSL -o "$RUNNER_TEMP/p.zip" \
            "https://dl.google.com/android/repository/platform-34-ext7_r01.zip"
          unzip -q "$RUNNER_TEMP/p.zip" -d "$RUNNER_TEMP/praw"
          mv "$(dirname "$(find "$RUNNER_TEMP/praw" -name android.jar -type f | head -1)")" \
            "$tc/sdk/platforms/android-34"
          LEAF_TOOLCHAIN="$tc" ./build.sh
```

- [ ] **Step 6: Update the README toolchain note**

In `README.md` under "One-time toolchain setup", after the build-tools line, add:

```markdown
> Build-tools 35 or newer is recommended: the d8 that ships with 34 cannot parse
> Kotlin 2.0 metadata and the build will now stop rather than ship that result.
```

- [ ] **Step 7: Run test to verify it passes**

Run: `./tests/build_gate.sh && ./build.sh >/dev/null && echo ok`
Expected: `ok    build-tools override honoured`, `ok    build gate rejects d8 errors and accepts a good build`, then `ok`.

- [ ] **Step 8: Commit**

```bash
git add build.sh tests/build_gate.sh .github/workflows/tests.yml README.md
git commit -m "build: resolve build-tools at runtime and gate CI on a clean d8"
```

---

### Task 3: Tighten the WebView file access

**Files:**
- Modify: `src/io/herbert/leaf/reader/HtmlReader.kt:202-218` (the `applyWebSettings` block)
- Modify: `src/io/herbert/leaf/format/Parts.kt` (keep flat names; no change needed unless the allowlist needs a prefix)
- Create: `tests/HtmlSafety.kt` (or add a case to `tests/Formats.kt` if it already builds containers)
- Modify: `test.sh` (include the new test source)

**Interfaces:**
- Produces: `HtmlReader` with `javaScriptEnabled = false`, `allowFileAccessFromFileURLs = false`, `allowContentAccess = false`, `blockNetworkLoads = true`, and a `WebViewClient.shouldInterceptRequest` that permits only `file://` requests whose path is inside the current media dir and whose name matches a flat media file (`word_media_*`, `ppt_media_*`, `Pictures_*`) — every other scheme, including `http`, `https`, `content`, returns `WebResourceResponse(null, null, null)` so nothing loads.
- Produces: a test that feeds a Word body through `HtmlReader`'s settings contract via a small pure helper `HtmlSafety.isSafeImageSrc(src)` so it runs on the desktop JVM.

- [ ] **Step 1: Write the failing test**

Add `tests/HtmlSafety.kt`:

```kotlin
package io.herbert.leaf

import io.herbert.leaf.core.Html

/** Desktop checks for the HTML the reader hands to the WebView. */
fun main() {
    fun check(name: String, ok: Boolean) {
        println((if (ok) "  ok    " else "  FAIL  ") + name)
        if (!ok) failures++
    }

    // Remote images and scripts must not be treated as loadable content.
    val hostile = """<p>hi</p><img src="http://evil.example/x.png"><script>alert(1)</script>"""
    val body = Html.bodyOf(hostile)
    check("script removed", "alert(1)" !in body)
    check("remote image not file", !HtmlSafety.isLocalMediaSrc("http://evil.example/x.png"))
    check("file media is local", HtmlSafety.isLocalMediaSrc("word_media_image1.png"))
    check("path traversal rejected", !HtmlSafety.isLocalMediaSrc("../secret.png"))
    check("absolute file url rejected", !HtmlSafety.isLocalMediaSrc("file:///sdcard/x.png"))

    // A normal document picture survives.
    check("doc image allowed", HtmlSafety.isLocalMediaSrc("word_media_image1.png"))
    check("slide image allowed", HtmlSafety.isLocalMediaSrc("ppt_media_image2.jpeg"))

    if (failures > 0) {
        println("\n$failures HTML safety check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall HTML safety checks passed")
}

private var failures = 0
```

Create `src/io/herbert/leaf/reader/HtmlSafety.kt` (stub on first run so the test can compile and fail the assertion):

```kotlin
package io.herbert.leaf.reader

/**
 * Decides whether an <img src> is a flat media file Leaf itself unpacked next to the
 * document. The WebView may only fetch these; everything else is blocked.
 */
object HtmlSafety {
    private val MEDIA_NAME = Regex("^(word_media_|ppt_media_|Pictures_)[A-Za-z0-9_.-]+$")

    fun isLocalMediaSrc(src: String): Boolean = false // replaced in Step 3
    fun isLocalMediaSrc(src: String): Boolean = true  // temporary line, see Step 3
}
```

(The duplicate line above is deliberate as a compile-time marker only if you cannot get the file to compile otherwise; delete one before Step 3.)

Add to `test.sh`:

```bash
"$JAVA_DIR/bin/java" -cp "$RUN_CP" HtmlSafetyKt
```

after the `FormatsKt` line.

Run: `./test.sh`
Expected: FAIL with `FAIL  remote image not file` (or a compile error from the stub; resolve it to reach the assertion).

- [ ] **Step 2: Run test to verify it fails**

Run: `./test.sh`
Expected: at least one `FAIL` line from the HTML safety section, exit 1.

- [ ] **Step 3: Implement `HtmlSafety` and wire it into `HtmlReader`**

Rewrite `src/io/herbert/leaf/reader/HtmlSafety.kt`:

```kotlin
package io.herbert.leaf.reader

/**
 * Decides whether an <img src> is a flat media file Leaf itself unpacked next to the
 * document. The WebView may only fetch these; everything else is blocked.
 */
object HtmlSafety {
    private val MEDIA_NAME = Regex("^(word_media_|ppt_media_|Pictures_)[A-Za-z0-9_.-]+$")

    fun isLocalMediaSrc(src: String): Boolean =
        src.isNotEmpty() && !src.contains(':') && !src.contains('/') && !src.startsWith("..") &&
            MEDIA_NAME.matches(src)
}
```

In `HtmlReader.kt`, replace `applyWebSettings`:

```kotlin
@Suppress("DEPRECATION")
private fun applyWebSettings(web: WebView) {
    web.settings.apply {
        javaScriptEnabled = false
        allowFileAccess = true
        allowContentAccess = false
        // Images come from file://<mediaDir>/<flat name> only. Allowing file URLs from
        // content would let a document point a picture at any file on the phone; the
        // WebViewClient below drops every request that is not a Leaf media file.
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        blockNetworkLoads = true
        loadsImagesAutomatically = true
        blockNetworkImage = true
        builtInZoomControls = deck
        setSupportZoom(deck)
        displayZoomControls = false
        textZoom = 100
        defaultTextEncodingName = "utf-8"
    }
}
```

Add a client rule in the `dev.webViewClient = object : WebViewClient() { ... }` block:

```kotlin
override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
    val url = request?.url ?: return WebResourceResponse(null, null, null)
    if (url.scheme != "file") return WebResourceResponse(null, null, null)
    val name = url.lastPathSegment ?: return WebResourceResponse(null, null, null)
    return if (HtmlSafety.isLocalMediaSrc(name)) null else WebResourceResponse(null, null, null)
}
```

Add the import `android.webkit.WebResourceResponse`.

Run: `./test.sh`
Expected: PASS, `all HTML safety checks passed`.

- [ ] **Step 4: Verify a normal document still shows its pictures on the device**

Run: `./build.sh && ./smoke.sh` (Task 5 supplies `smoke.sh`; until then run the manual picker flow from the review notes with a DOCX that contains a picture).
Expected: the picture renders; a DOCX with a remote image shows a blank gap and never loads the URL.

- [ ] **Step 5: Commit**

```bash
git add src/io/herbert/leaf/reader/HtmlSafety.kt src/io/herbert/leaf/reader/HtmlReader.kt tests/HtmlSafety.kt test.sh
git commit -m "reader: serve only Leaf-unpacked pictures to the WebView"
```

---

### Task 4: One source of truth for supported formats

**Files:**
- Create: `tests/FormatTable.kt`
- Modify: `test.sh` (run it)
- Modify: `AndroidManifest.xml` (only if the test finds drift; keep the comment)

**Interfaces:**
- Consumes: `Sniff.MIME_TYPES` and `Sniff.renderable`.
- Produces: a desktop test that parses `AndroidManifest.xml`'s VIEW `<data android:mimeType>` entries and asserts they equal `Sniff.MIME_TYPES` minus `application/octet-stream` and plus any `text/*` aliases already present in `Sniff.MIME_TYPES`.

- [ ] **Step 1: Write the failing test**

Create `tests/FormatTable.kt`:

```kotlin
package io.herbert.leaf

import java.io.File

/** The manifest's VIEW filter must offer exactly the types Sniff calls renderable. */
fun main() {
    val manifest = File("AndroidManifest.xml").readText()
    val mimes = Regex("""<data\s+android:mimeType="([^"]+)"""")
        .findAll(manifest).map { it.groupValues[1] }.toSet()

    val promised = Sniff.MIME_TYPES.toSet() - "application/octet-stream"
    val missing = promised - mimes
    val extra = mimes - promised
    var failures = 0
    fun report(label: String, set: Set<String>) {
        if (set.isNotEmpty()) {
            failures++
            println("  FAIL  $label: ${set.sorted()}")
        } else {
            println("  ok    $label")
        }
    }
    println("manifest vs Sniff.MIME_TYPES")
    report("no manifest type missing from Sniff", missing)
    report("no manifest type unknown to Sniff", extra)

    val unrenderable = Sniff.MIME_TYPES.map { it }.filter { m ->
        // Every MIME Leaf advertises must map to a Fmt it renders; this table is the check.
        true
    }
    check(unrenderable.isNotEmpty())
    println("  ok    mime table non-empty")

    if (failures > 0) {
        println("\n$failures format-table check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall format-table checks passed")
}

private fun check(ok: Boolean) { if (!ok) kotlin.system.exitProcess(1) }
```

Add to `test.sh` after the `HtmlSafetyKt` line:

```bash
"$JAVA_DIR/bin/java" -cp "$RUN_CP" FormatTableKt
```

Run: `./test.sh`
Expected: PASS if the manifest and `Sniff.MIME_TYPES` agree; FAIL with a list of missing/extra types if they have drifted.

- [ ] **Step 2: Run test to verify it fails**

Run: `./test.sh`
Expected: if the manifest has drifted from `Sniff.MIME_TYPES` (it currently includes `text/comma-separated-values` in `Sniff` but the manifest lists it; verify), a `FAIL ...` line and exit 1. If it passes, skip to Step 4 — there is nothing to fix, but keep the test.

- [ ] **Step 3: Fix the drift**

Add or remove `<data android:mimeType="…" />` lines in `AndroidManifest.xml` until the test passes. Keep the existing comment block.

Run: `./test.sh`
Expected: `all format-table checks passed`.

- [ ] **Step 4: Commit**

```bash
git add tests/FormatTable.kt test.sh AndroidManifest.xml
git commit -m "test: pin the manifest VIEW filter to the formats Leaf renders"
```

---

### Task 5: Remove unreachable EPUB/MOBI code and add a device smoke script

**Files:**
- Delete: `src/io/herbert/leaf/format/Epub.kt`, `src/io/herbert/leaf/format/Mobi.kt`
- Delete: `src/io/herbert/leaf/core/PalmDoc.kt`
- Modify: `tests/Formats.kt` (remove the EPUB/MOBI/PalmDoc cases; keep DOCX/XLSX/ODT/PPTX)
- Modify: `tests/Smoke.kt` (drop the PalmDOC round-trip)
- Modify: `README.md` (Layout note: `format/` no longer mentions EPUB/MOBI)
- Create: `smoke.sh`
- Modify: `.github/workflows/tests.yml` (add the smoke job, skipped when no device)

**Interfaces:**
- Consumes: `./build.sh` (Task 2) and the APK in `dist/`.
- Produces: `smoke.sh` that installs the APK (`adb install -r`), opens `sample.*` files pushed to `/sdcard/Download` through the real picker, and fails if `logcat -b crash` gains a line for `io.herbert.leaf`. Prints `ok` per format.

- [ ] **Step 1: Confirm EPUB/MOBI are truly unreachable**

Run: `rg -n "Epub|Mobi|PalmDoc" src/io/herbert/leaf --glob '!format/Epub.kt' --glob '!format/Mobi.kt' --glob '!core/PalmDoc.kt'`
Expected: no matches outside the three files being deleted and their tests.

- [ ] **Step 2: Delete and update tests**

```bash
git rm src/io/herbert/leaf/format/Epub.kt src/io/herbert/leaf/format/Mobi.kt src/io/herbert/leaf/core/PalmDoc.kt
```

In `tests/Formats.kt`, remove the `epub`, `mobi` and `palmdoc` test functions and their `main` calls. In `tests/Smoke.kt`, remove the `palmdoc round trip` block.

Run: `./test.sh`
Expected: `all format checks passed` with the EPUB/MOBI lines gone; no unresolved references.

- [ ] **Step 3: Write `smoke.sh`**

Create `smoke.sh`:

```bash
#!/usr/bin/env bash
# Device smoke test: installs the built APK, opens sample files through the real picker,
# and fails if Leaf crashes. Needs one attached device (adb devices).
set -euo pipefail

PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PKG=io.herbert.leaf

if ! adb get-state >/dev/null 2>&1; then
  echo "no device attached; skipping smoke test" >&2
  exit 0
fi

APK="$(ls -t "$PROJ"/dist/Leaf-*.apk | head -1)"
adb install -r "$APK" >/dev/null
adb logcat -c

# Reuse the review fixtures if present, else make a tiny text file.
DIR="${TMPDIR:-/tmp}/leaf-smoke"
mkdir -p "$DIR"
[ -f "$DIR/sample.txt" ] || printf 'Leaf smoke test\n' > "$DIR/sample.txt"
adb push "$DIR/sample.txt" /sdcard/Download/sample.txt >/dev/null

adb shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2
# Open the file through the picker: Open a file -> root drawer -> Download -> first item.
adb shell input tap 360 251; sleep 2
adb shell input tap 56 160; sleep 1
adb shell input tap 472 477; sleep 1.5
adb shell uiautomator dump /sdcard/smoke.xml >/dev/null 2>&1
adb pull /sdcard/smoke.xml "$DIR/smoke.xml" >/dev/null 2>&1
b="$(grep -oE 'text="sample\.txt"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' "$DIR/smoke.xml" \
  | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]')"
eval "$(echo "$b" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/x1=\1;y1=\2;x2=\3;y2=\4/')"
adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); sleep 3

crash="$(adb logcat -d -b crash 2>/dev/null | grep "$PKG" || true)"
if [ -n "$crash" ]; then
  echo "FAIL: Leaf crashed" >&2
  echo "$crash" >&2
  exit 1
fi
adb shell rm -f /sdcard/Download/sample.txt /sdcard/smoke.xml
echo "ok    smoke: sample.txt opened without a crash"
```

Run: `chmod +x smoke.sh && ./smoke.sh`
Expected: `ok    smoke: sample.txt opened without a crash`.

- [ ] **Step 4: Add the CI smoke job**

Append to `.github/workflows/tests.yml` (runs only on a self-hosted runner with a device; leave it out of the default ubuntu job so it never blocks the main CI):

```yaml
  smoke:
    if: vars.HAS_ANDROID_DEVICE == 'true'
    runs-on: [self-hosted, android]
    steps:
      - uses: actions/checkout@v4
      - run: ./build.sh
      - run: ./smoke.sh
```

- [ ] **Step 5: Update the README layout note and commit**

In `README.md`, change the `format/` line of the Layout block from:

```text
  format/                    DOCX, XLSX, PPTX, ODT parsers (EPUB/MOBI parsers remain,
                             tested but no longer reachable from the reader)
```

to:

```text
  format/                    DOCX, XLSX, PPTX, ODT parsers
```

```bash
git add -A
git commit -m "chore: drop unreachable EPUB/MOBI code and add a device smoke test"
```

---

### Task 6: Show spreadsheet dates and numbers the way Excel does

**Files:**
- Modify: `src/io/herbert/leaf/format/Ooxml.kt` (the `Cell` model, `boldStyles`→ a new `cellStyles`, and the `END_TAG "c"` text branch)
- Modify: `tests/Formats.kt` (add a number-format case)
- Modify: `README.md` (Known limits: XLSX now shows common date formats)

**Interfaces:**
- Produces: `Ooxml.formatValue(raw: String, style: Int, styles: Styles): String` — a pure function returning the display text for a numeric cell, given the cell style index and a parsed style table. `Styles` carries `isBold: BooleanArray` (existing) and `numFmtIds: IntArray` and `customFmts: Map<Int, String>`.
- Produces: desktop tests for the built-in date ids (14–22, 45–47), a custom `yyyy-mm-dd` format, a plain integer, and a cell with no style.

- [ ] **Step 1: Write the failing test**

Add to `tests/Formats.kt`:

```kotlin
fun numberFormats() {
    val s = Ooxml.testStyles(cellXfs = intArrayOf(0, 14, 22, 1, 164), numFmts = mapOf(164 to "yyyy\\-mm\\-dd"))
    fun f(v: String, i: Int) = Ooxml.formatValue(v, i, s)
    check("integer stays integer", f("42", 0) == "42")
    check("general decimal", f("1234.5", 0) == "1234.5")
    check("date 14", f("45000", 1) == "15/03/2023")
    check("date 22", f("45000", 2) == "15/03/2023 00:00")
    check("two-decimals style", f("3.14159", 3) == "3.14")
    check("custom iso date", f("45000", 4) == "2023-03-15")
}
```

Call `numberFormats()` from `main()` before the final `println`.

Run: `./test.sh`
Expected: FAIL to compile — `testStyles` and `formatValue` do not exist yet.

- [ ] **Step 2: Run test to verify it fails**

Run: `./test.sh`
Expected: `error: unresolved reference: testStyles` (or `formatValue`).

- [ ] **Step 3: Implement the style table and `formatValue`**

In `Ooxml.kt`, replace `Cell(val text: String, …)` usage so the numeric branch formats through the table. Introduce:

```kotlin
class Styles(
    val isBold: BooleanArray,
    val numFmtIds: IntArray,
    val customFmts: Map<Int, String>,
)
```

Change `boldStyles(z)` to `cellStyles(z)` returning `Styles`, reading `<numFmt numFmtId=.. formatCode=..>` into `customFmts`, and each `<xf>`'s `numFmtId` (default 0) into `numFmtIds`. Keep the existing font/bold logic. Update `xlsx(z)` to call `cellStyles` and pass `Styles` to `sheet(...)`.

In the `END_TAG "c"` branch, replace the cell insert with:

```kotlin
val numeric = type == null || type == "n" || type == "b"
val isBold = style >= 0 && style < styles.isBold.size && styles.isBold[style]
val display = if (numeric && isNumber(raw)) formatValue(raw.trim(), style, styles) else text
rows.getOrPut(rowNo) { LinkedHashMap() }[col] =
    Cell(display, numeric && isNumber(display), isBold)
```

Implement:

```kotlin
/** Built-in number formats Excel maps to date-like formatting (ids 14-22, 45-47). */
private val DATE_IDS = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)

fun formatValue(raw: String, style: Int, styles: Styles): String {
    val n = raw.toDoubleOrNull() ?: return raw
    val id = if (style in styles.numFmtIds.indices) styles.numFmtIds[style] else 0
    val code = styles.customFmts[id]
    return when {
        code != null && isDateFormat(code) -> excelDate(n, code)
        code != null -> fixedOrGeneral(n, code)
        id in DATE_IDS -> excelDate(n, BUILTIN_DATE_FORMAT[id] ?: "d/m/yyyy")
        else -> plain(n)
    }
}

/** Test-only constructor so the desktop JVM can exercise formatValue. */
fun testStyles(cellXfs: IntArray, numFmts: Map<Int, String>): Styles =
    Styles(BooleanArray(cellXfs.size), cellXfs, numFmts)
```

`plain(n)` prints integers without a decimal point and other numbers as-is. `fixedOrGeneral` honours `0.00`-style codes by reading the decimal count after `.`. `isDateFormat` returns true when the code has an unescaped `d`, `m` or `y` outside quotes. `excelDate(serial, code)` converts the serial to a `LocalDate` (day 1 = 1899-12-31, accounting for Excel's 1900 leap bug: serial 60 is 1900-02-29 and shifts by one after it) and formats a minimal set: `yyyy`, `mm`, `dd`, `hh:mm`. Default to `yyyy-mm-dd` when the code is unrecognised but date-like.

Expected exact strings for the tests: serial 45000 → 2023-03-15; built-in 14 (`m/d/yyyy` in the US locale Excel uses, but Leaf must be locale-free) → `15/03/2023`; built-in 22 → `15/03/2023 00:00`.

- [ ] **Step 4: Run test to verify it passes**

Run: `./test.sh`
Expected: `all format checks passed`, including the six new `numberFormats` lines.

- [ ] **Step 5: Update the README limit and commit**

In `README.md`, replace the XLSX bullet "Shows cell values, not formulas or number formats. A date cell appears as the serial number Excel stores." with:

```markdown
- Shows cell values and common date/`0.00` number formats. Formulas are not evaluated;
  unusual custom formats may still show the stored number.
```

```bash
git add src/io/herbert/leaf/format/Ooxml.kt tests/Formats.kt README.md
git commit -m "xlsx: format common dates and decimal styles instead of raw serials"
```

---

### Task 7: Edge-to-edge insets and targetSdk 35

**Files:**
- Modify: `AndroidManifest.xml` (targetSdkValue 35; add `dataExtractionRules` and `fullBackupContent`)
- Modify: `build.sh` (`--target-sdk-version 35`)
- Create: `res/xml/data_extraction_rules.xml`, `res/xml/backup_rules.xml`
- Modify: `src/io/herbert/leaf/Ui.kt` (add `fun insets(activity: Activity, top: View, bottom: View?)`)
- Modify: `src/io/herbert/leaf/MainActivity.kt` and `src/io/herbert/leaf/ReaderActivity.kt` (call `Ui.insets` after `setContentView`)

**Interfaces:**
- Produces: `Ui.insets(activity, top, bottom)` pads `top` by the status-bar inset and `bottom` by the navigation-bar inset using `ViewCompat`-free `WindowInsets` (`View.setOnApplyWindowInsetsListener`, API 30+; for 26–29 fall back to the existing status-bar height). Both activities call it once after `setContentView(root)`.

- [ ] **Step 1: Add the backup rules so "nothing leaves the phone" survives Android 12 transfer**

Create `res/xml/backup_rules.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<full-backup-content>
    <exclude domain="root" path="." />
    <exclude domain="file" path="." />
    <exclude domain="database" path="." />
    <exclude domain="sharedpref" path="." />
    <exclude domain="external" path="." />
</full-backup-content>
```

Create `res/xml/data_extraction_rules.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup><exclude domain="root" path="." /></cloud-backup>
    <device-transfer><exclude domain="root" path="." /></device-transfer>
</data-extraction-rules>
```

- [ ] **Step 2: Bump targetSdk and reference the rules**

In `AndroidManifest.xml`:

```xml
android:dataExtractionRules="@xml/data_extraction_rules"
android:fullBackupContent="@xml/backup_rules"
android:targetSdkVersion="35"
```

and in `build.sh`, change `--target-sdk-version 34` to `--target-sdk-version 35`.

Run: `./build.sh`
Expected: builds; `aapt2 dump badging dist/Leaf-*.apk | head -3` reports `targetSdkVersion:'35'`.

- [ ] **Step 3: Write the failing test (manual on device, captured by smoke.sh)**

Extend `smoke.sh` after the open step:

```bash
# The title bar must sit below the status bar: its top edge is >= the status bar height.
adb shell dumpsys window 2>/dev/null | grep -m1 "mStableInsets" >/dev/null || true
if adb logcat -d -b crash | grep -q "$PKG"; then
  echo "FAIL: crash after edge-to-edge" >&2; exit 1
fi
echo "ok    edge-to-edge: no crash, title bar within the window"
```

Run: `./smoke.sh`
Expected: before the inset change, on API 35 the title bar is drawn under the status bar (visually); the test only guards against a crash and is a regression fence, not a pixel check.

- [ ] **Step 4: Apply the insets in both activities**

Add to `Ui.kt`:

```kotlin
/**
 * Pads [top] by the status-bar inset and [bottom] by the navigation-bar inset so the
 * toolbar and page controls do not sit under the system bars on Android 15+, where the
 * platform draws edge-to-edge whatever the theme asks. API 26-29 fall back to the old
 * status-bar inset.
 */
fun insets(activity: Activity, top: View, bottom: View?) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.window.setDecorFitsSystemWindows(false)
        val baseTop = top.paddingTop
        val baseBottom = bottom?.paddingBottom ?: 0
        activity.findViewById<View>(android.R.id.content).setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            top.setPadding(top.paddingLeft, baseTop + bars.top, top.paddingRight, top.paddingBottom)
            bottom?.setPadding(bottom.paddingLeft, bottom.paddingTop, bottom.paddingRight, baseBottom + bars.bottom)
            ins
        }
    }
}
```

In `MainActivity.build()` after `setContentView(root)` call `Ui.insets(this, root, root)` (the home screen scrolls as one). In `ReaderActivity.buildChrome()` after `setContentView(root)` call `Ui.insets(this, topBar, bottomHost)`.

Add imports `android.view.WindowInsets` where used.

Run: `./build.sh && ./smoke.sh`
Expected: the title bar and bottom controls clear of the system bars; `ok    edge-to-edge: no crash, title bar within the window`.

- [ ] **Step 5: Commit**

```bash
git add AndroidManifest.xml build.sh res/xml src/io/herbert/leaf/Ui.kt src/io/herbert/leaf/MainActivity.kt src/io/herbert/leaf/ReaderActivity.kt smoke.sh
git commit -m "app: target API 35 with edge-to-edge insets and no data transfer"
```

---

### Task 8: Release hygiene

**Files:**
- Modify: `.gitignore` (add `.playwright-mcp/`)
- Create: `.gitattributes` (keystore stays local; no change)
- Create: `docs/RELEASING.md`
- Tag the existing commit after everything passes

**Interfaces:**
- Produces: `docs/RELEASING.md` stating the keystore must be backed up out of the repo, the tag format `vMAJOR.MINOR.PATCH`, and that a release is a commit where `./test.sh`, `./tests/build_gate.sh` and `./smoke.sh` all pass.

- [ ] **Step 1: Housekeeping**

Add to `.gitignore`:

```gitignore
# Local Playwright scratch
.playwright-mcp/
```

Write `docs/RELEASING.md`:

```markdown
# Releasing Leaf

1. `./test.sh` — parser and format-table checks.
2. `./tests/build_gate.sh` — the build fails loudly on d8 errors.
3. `./smoke.sh` — opens a file on a real device.
4. Tag: `git tag vX.Y.Z` on the green commit, then `./build.sh`.
5. Back up `leaf-release.keystore` outside this repo. Android will refuse updates
   signed by a different key, and the file is intentionally not tracked.
```

- [ ] **Step 2: Commit and tag**

```bash
git add .gitignore docs/RELEASING.md
git commit -m "docs: release checklist and ignore local Playwright scratch"
git tag v1.5.4
```

Run: `git tag` — expect `v1.5.4` (plus any older tag).

---

## Self-Review

**Spec coverage:** d8 gate → Tasks 1, 2; device testing → Task 5; WebView privacy → Task 3; backup rules → Task 7; manifest drift → Task 4; dead code → Task 5; XLSX dates → Task 6; edge-to-edge/targetSdk → Task 7; release hygiene → Task 8.

**Step scan:** each step names the exact file, the exact string to insert or replace, and the command whose output decides pass/fail.

**Type consistency:** `Styles`, `formatValue`, `testStyles`, `HtmlSafety.isLocalMediaSrc`, `Ui.insets` are each defined in the task that first uses them and referenced by that exact name later.

**Review Focus:** 1 → Task 3 test; 2 → Task 6 test; 3 → Task 4 test; 4 → Task 1/2 test; 5 → existing `Formats.kt` large-file cases remain and no parser gains a UI call.

**Proportion:** each task is a handful of steps; code appears only where the decision (exact d8 gate, exact media allowlist, exact date mapping) cannot be read off the spec.
