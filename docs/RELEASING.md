# Releasing Leaf

A release is a commit where every check below is green. Tag it, build it, hand out
the APK.

1. `./test.sh` — parser, HTML-safety, CSS-safety and format-table checks on the desktop JVM.
2. `./tests/build_gate.sh` — the build refuses to ship an APK when d8 reports a
   Kotlin-metadata error.
3. `./smoke.sh` with a phone attached — opens a file through the real picker and
   fails if the app crashes. CI also boots an API 30 emulator and opens a text file
   through the document provider; that job runs on demand (`workflow_dispatch`), because
   the hosted runners have no nested virtualisation.
4. Bump `android:versionCode` (must increase) and `android:versionName` in
   `AndroidManifest.xml`; the APK name follows the version name.
5. `git tag vX.Y.Z` on the green commit, then `./build.sh`.
6. Back up `leaf-release.keystore` somewhere outside this repository. It is
   intentionally not tracked, and Android will refuse updates signed by any other key.
   Its password can be supplied with `LEAF_KEYSTORE_PASS`; the default remains the one
   older builds used.

## Toolchain note

d8 from Android build-tools 34 (R8 8.2) cannot parse Kotlin 2.0 metadata. The build
prefers a newer standalone `r8.jar` — the Android SDK's `cmdline-tools/latest/lib/r8.jar`
has one — and otherwise stops if d8 reports the error. Point `LEAF_R8` at a jar, or
`LEAF_BUILD_TOOLS` at a newer build-tools directory, to choose explicitly.
