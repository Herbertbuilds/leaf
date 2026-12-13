# Startup animation — design

Date: 2026-12-13
Status: proposed

## Intent

Give Leaf a first second that feels intentional: the app's own leaf mark drawing
itself, then the wordmark, then the home screen underneath. It is branding, not
loading feedback — Leaf opens instantly, so the animation must never become a
wait.

## Goals

- Under 900 ms from first frame to fully interactive home screen.
- Reuse the launcher icon geometry and the existing accent palette.
- No assets, no runtime dependencies, no new permissions.
- Light and dark themes both look deliberate.
- Tap anywhere skips; system "remove animations" skips automatically.
- Cold start only. Rotations, theme recreates and returning from Recents do not
  replay it.

## Non-goals

- Replacing the Android 12+ system splash. The platform still shows the app icon
  for the window-creation moment; this animation follows it.
- Animating document opening, sounds or haptics.
- A first-run onboarding of any kind.

## Constraints

- Kotlin + platform APIs only; minSdk 26, targetSdk 35, Gradle-free build.
- Programmatic views, matching the rest of the app (no XML layouts).
- The home screen must be fully built underneath before the animation starts, so
  the fade reveals a ready list rather than a blank frame.
- Decorative to accessibility services: no focus stop, no announcement; the tap
  target is the whole overlay.

## Approaches considered

**A — Leaf draws itself (chosen).** The leaf outline traces from stem to tip, the
centre vein follows, `LEAF` fades in, the mark gives one soft pulse, then the
overlay fades into the home screen. Uses the icon's own path; one custom view;
reads as calm and literary.

**B — Page opens.** A line expands into a white page and ruled lines type on.
Strong reading metaphor, but a white flash in dark mode and it competes with the
home content.

**C — Kinetic wordmark.** Letters slide and space apart under a green sweep. Fast
and techy, but generic; it would not be recognisably Leaf.

A wins because it is the only one that reuses the identity already shipped.

## Timeline

| Time | What happens |
|---|---|
| 0–330 ms | Leaf outline draws stem → tip along its path (accent stroke, 3.5 icon units). |
| 240–470 ms | Centre vein draws downward. |
| 400–640 ms | `LEAF` fades up 6 dp with the home screen's 0.22 letter-spacing. |
| 560–700 ms | One soft scale pulse (1.0 → 1.035 → 1.0) on the leaf. |
| 680–850 ms | Whole overlay fades out to the live home screen. |

Any tap jumps to the 120 ms fade-out. If `ValueAnimator.areAnimatorsEnabled()` is
false, the overlay is never added.

## Implementation shape

- New `StartupAnimation.kt`: a `View` that paints the background, leaf outline,
  vein and wordmark with `Canvas`/`Path`/`PathMeasure`, driven by one
  `ValueAnimator`; exposes `start(onDone)` and `skip()`.
- `MainActivity.build()` wraps `root` in a `FrameLayout`, sets that as content,
  and adds the overlay only when `savedInstanceState == null`, animations are
  enabled, and the activity is the home screen.
- Overlay removed on completion; animator cancelled if the view is detached.
- First frame paints `Ui.bg(dark)` so there is no colour jump from the window.

## Verification

- `./test.sh` and `./build.sh` stay green.
- Install on the connected phone; capture frames at roughly 150, 450 and 800 ms
  and check them with the vision skill.
- `./smoke.sh` still opens a document without a crash.
