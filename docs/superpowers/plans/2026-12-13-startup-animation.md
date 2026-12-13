# Startup Animation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give Leaf a sub-second cold-start animation in which its leaf mark draws itself, the wordmark appears, and the ready home screen is revealed underneath.

**Architecture:** A pure `StartupTimeline` object owns every duration and returns 0–1 progress values, so the timing is testable on the desktop JVM. A `StartupView` paints the mark with `Canvas`/`Path`/`PathMeasure` and follows those values. `MainActivity` wraps its existing root in a `FrameLayout` and overlays the view only on a fresh, animated launch.

**Tech Stack:** Kotlin, platform `Canvas`/`Path`/`PathMeasure`/`ValueAnimator`; existing `Ui` palette; the shell build script.

**Spec:** `docs/superpowers/specs/2026-12-13-startup-animation-design.md`

## Global Constraints

- Kotlin standard library and platform APIs only. No assets, no new dependencies, no permissions.
- minSdk 26, targetSdk 35, Gradle-free build (`./build.sh`).
- Programmatic views only; match the existing `apply { }` style and short comments.
- Total animation ≤ 850 ms; the home screen is fully built before the overlay is added.
- Cold start only; skip when `savedInstanceState != null` or animators are disabled.
- Decorative to accessibility services: no focus stop, no announcement, tap = skip.
- Both light and dark themes; first painted frame uses `Ui.bg(dark)`.
- No AI attribution in commits or docs.

## Review Focus

- A user who taps immediately must reach the home screen without waiting out the animation. (Tap-to-skip, Task 2 verification.)
- A user with system animations turned off must never see a frozen overlay. (`shouldPlay` test in Task 1; device check in Task 2.)
- A user returning from Recents, rotating, or changing theme must not replay it. (`fresh` guard in Task 1; `savedInstanceState` wiring in Task 2.)
- Dark-mode users must not get a white flash before the dark home screen. (`Ui.bg(dark)` background, Task 2.)
- TalkBack users must not land on a decorative view or lose the home screen behind it. (`importantForAccessibility = NO`, Task 2.)

---

### Task 1: Testable startup timeline

**Files:**
- Create: `src/io/herbert/leaf/StartupTimeline.kt`
- Modify: `tests/Smoke.kt` (add checks before the final failure block)
- Modify: `test.sh` (compile the new pure file)

**Interfaces:**
- Produces: `object StartupTimeline` with `const val TOTAL: Long = 850`, `const val SKIP_FADE: Long = 120`, and `fun outline(elapsed: Long): Float`, `fun vein(elapsed: Long): Float`, `fun word(elapsed: Long): Float`, `fun pulse(elapsed: Long): Float`, `fun overlayAlpha(elapsed: Long): Float`, `fun done(elapsed: Long): Boolean`, `fun shouldPlay(fresh: Boolean, animatorsEnabled: Boolean): Boolean`. All progress functions return 0f–1f and are clamped outside their window.

- [ ] **Step 1: Write the failing test**

Add to `tests/Smoke.kt`, before the `if (failures > 0)` block:

```kotlin
    println("startup timeline")
    check("outline idle at zero", StartupTimeline.outline(0) == 0f)
    check("outline halfway", StartupTimeline.outline(165) in 0.45f..0.55f)
    check("outline complete", StartupTimeline.outline(400) == 1f)
    check("outline clamps before start", StartupTimeline.outline(-20) == 0f)
    check("vein starts later", StartupTimeline.vein(240) == 0f)
    check("vein completes", StartupTimeline.vein(470) == 1f)
    check("word waits", StartupTimeline.word(400) == 0f)
    check("word completes", StartupTimeline.word(640) == 1f)
    check("pulse rests", StartupTimeline.pulse(0) == 1f)
    check("pulse peaks", StartupTimeline.pulse(630) in 1.03f..1.04f)
    check("pulse returns", kotlin.math.abs(StartupTimeline.pulse(700) - 1f) < 0.001f)
    check("overlay holds", StartupTimeline.overlayAlpha(680) == 1f)
    check("overlay gone", StartupTimeline.overlayAlpha(850) == 0f)
    check("not done early", !StartupTimeline.done(849))
    check("done at total", StartupTimeline.done(850))
    check("plays on fresh animated launch", StartupTimeline.shouldPlay(true, true))
    check("skips on recreate", !StartupTimeline.shouldPlay(false, true))
    check("skips with animations off", !StartupTimeline.shouldPlay(true, false))
```

Add the import `import io.herbert.leaf.StartupTimeline` with the other imports.

Add `"$PROJ/src/io/herbert/leaf/StartupTimeline.kt" \` to the `"$KOTLINC"` source list in `test.sh`, next to `Sniff.kt`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./test.sh`
Expected: compile error, `unresolved reference: StartupTimeline`.

- [ ] **Step 3: Implement `StartupTimeline`**

Create `src/io/herbert/leaf/StartupTimeline.kt` with the timings from the spec:

- Outline `0..330`, vein `240..470`, word `400..640`, pulse `560..700`, fade `680..850`.
- `pulse` is `1f` outside its window and `1f + 0.035f * sin(π * p)` inside it, where `p` is the window progress.
- `done` is `elapsed >= TOTAL`.
- `shouldPlay` is `fresh && animatorsEnabled`.
- One private helper `progress(elapsed, start, end)` clamps to 0f/1f and divides by the window length.

- [ ] **Step 4: Run test to verify it passes**

Run: `./test.sh`
Expected: `all checks passed`, including the `startup timeline` lines.

- [ ] **Step 5: Commit**

```bash
git add src/io/herbert/leaf/StartupTimeline.kt tests/Smoke.kt test.sh
git commit -m "feat: add a testable timeline for the startup animation"
```

---

### Task 2: Draw the intro and show it on a cold start

**Files:**
- Create: `src/io/herbert/leaf/StartupView.kt`
- Modify: `src/io/herbert/leaf/MainActivity.kt` (`build()` and `onCreate`)

**Interfaces:**
- Consumes: `StartupTimeline` from Task 1.
- Produces: `class StartupView(ctx: Context, private val dark: Boolean) : View(ctx)` with `fun start(onDone: () -> Unit)` and `fun skip()`. `MainActivity.build(showIntro: Boolean)`.

- [ ] **Step 1: Implement `StartupView`**

Draw in the launcher icon's 108-unit coordinate space, centred and scaled so the artwork's 60-unit height is 96 dp. Use one `Path` for the stem plus an open leaf outline (base → right side → tip → left side → base) and a second path for the centre vein, revealing each with `PathMeasure` and `StartupTimeline.outline` / `.vein`. Stroke with `Ui.accent(dark)` (3.5 units outline, 2.6 units vein, round caps). Draw `LEAF` with a bold 16 sp paint in `Ui.text(dark)`, manually spaced 0.22 em between glyphs, offset down 6 dp and faded by `StartupTimeline.word`. Apply the pulse scale to the leaf only. Fade the whole canvas with `saveLayerAlpha` using `StartupTimeline.overlayAlpha`; fill the background with `Ui.bg(dark)` first.

Drive it with one `ValueAnimator` from 0 to `StartupTimeline.TOTAL` ms, capturing `SystemClock.uptimeMillis()` at `start()` and invalidating on each frame. On completion call `onDone`. `skip()` cancels that animator and runs `animate().alpha(0f).setDuration(StartupTimeline.SKIP_FADE).withEndAction(onDone)`. Cancel both the animator and any pending `animate()` in `onDetachedFromWindow`. Set `isClickable = true`, `setOnClickListener { skip() }`, `importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO`, and no content description.

- [ ] **Step 2: Wire it into `MainActivity`**

Change `build()` to `build(showIntro: Boolean)` and call it from `onCreate` as `build(savedInstanceState == null)`.

At the end of `build()`:

```kotlin
        val host = FrameLayout(this)
        host.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(host)
        Ui.insets(this, root)

        if (StartupTimeline.shouldPlay(showIntro, ValueAnimator.areAnimatorsEnabled())) {
            val intro = StartupView(this, dark)
            host.addView(intro, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            intro.start { host.removeView(intro) }
        }
```

Replace the existing `setContentView(root)` / `Ui.insets(this, root)` pair. Keep the rest of `build()` untouched.

- [ ] **Step 3: Build**

Run: `./build.sh`
Expected: exit 0, no Kotlin warnings, `dist/Leaf-1.5.6.apk` produced.

- [ ] **Step 4: Verify on the connected phone**

Install and relaunch:

```bash
adb install -r dist/Leaf-1.5.6.apk
adb shell am force-stop io.herbert.leaf
adb shell am start -n io.herbert.leaf/.MainActivity
```

Capture the animation (use `adb shell screenrecord --time-limit 2 /sdcard/intro.mp4`, pull it, and extract frames with `ffmpeg` if present; otherwise take `adb exec-out screencap -p` immediately and again after one second). Use the vision skill on the mid frame: the leaf outline or `LEAF` must be visible; on the final frame: the home screen with “Read documents” and no overlay. Confirm `adb logcat -d -b crash` has no Leaf entries.

Tap-to-skip: relaunch, then `adb shell input tap 360 800` immediately; the home screen must be interactive well before 850 ms. Reduced motion: `adb shell settings put global animator_duration_scale 0`, relaunch, confirm no overlay, then restore with `adb shell settings put global animator_duration_scale 1`.

- [ ] **Step 5: Run the regression checks**

Run: `./test.sh` and `./smoke.sh`
Expected: all suites pass; smoke reports no crash.

- [ ] **Step 6: Commit**

```bash
git add src/io/herbert/leaf/StartupView.kt src/io/herbert/leaf/MainActivity.kt docs/superpowers/specs/2026-12-13-startup-animation-design.md docs/superpowers/plans/2026-12-13-startup-animation.md
git commit -m "feat: add a leaf-drawing startup animation"
```
