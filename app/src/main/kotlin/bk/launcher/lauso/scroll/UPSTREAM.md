# Local scrolling components

These components are derived from `compose-miuix-ui/miuix` tag `v0.9.4`, commit
`39c40f99844227b853f0049a0933b1f3ae6c00ba`, under Apache-2.0 (see LICENSE).
Only the two coordinated scrolling components and their spring engine are held locally.
The remaining UI, press feedback and Pager stay on the existing dependency, except for
the cancellation-safe Switch adapter described in `../ui/glass/UPSTREAM.md`.

| Original path under miuix-ui/src/commonMain/kotlin/top/yukonga/miuix/kmp | Git blob |
| --- | --- |
| utils/Overscroll.kt | 620c0eb208e4dd33a9223ec700e37e6d0ac37489 |
| utils/SpringUtils.kt | 5931c19d6b89d08683bff14b60e7a481128db1be |
| basic/PullToRefresh.kt | 235dd9a2b65c4e96d3f06bb2502c74c59fbbbe4e |

`SpringUtils.kt` retains the upstream engine, damping curve, frame-time clamps,
critical damping, periods, velocity threshold and equilibrium test. Its inverse
now returns the exact raw endpoint at or beyond the damping maximum, avoiding
Float cancellation error. For outward drag release, the spring's initial velocity
is now converted from touch coordinates through the derivative of that same
cubic curve. Reverse drag already uses visible pixels and is not damped again.
The nested-scroll consumed velocity remains in its incoming coordinates; it is
not replaced with the smaller visible spring velocity. The existing 5000 px/s
period threshold consequently evaluates the converted spring velocity, which
can select 0.4 s where the previous unconverted velocity selected 0.55 s.
`PullToRefresh.kt` retains
the upstream header drawing, thresholds, completion animation and refresh callback.
Its header and indicator heights now use the measure-phase `RefreshHeightModifier`
from upstream commit `3a980f7c509c62c6d315f71ac28b40ecc8d31f3b`
(https://github.com/compose-miuix-ui/miuix/commit/3a980f7c509c62c6d315f71ac28b40ecc8d31f3b).
The formulas, incoming constraint intersection and intrinsic behavior remain the
same as `height(Dp)`; animated height reads no longer require header composition.
This is a separate rendering-stage change, not a change to spring timing or
refresh ownership. Its performance effect must be measured on the device.

The local lifecycle corrections are:

- A new pointer/pan session freezes overscroll at its visible position immediately,
  synchronizes the inverse damping accumulator, and invalidates the old spring generation.
- A release owns its pre/post fling transaction. Zero post velocity does not replace
  a spring already started by pre-fling. A nonzero remainder is transferred once.
- Inward pre-fling uses the same 2.13333 allocation factor but gives the spring only
  its reported share; the child receives the remainder. Outward pre-fling consumes
  the original allocation but maps that share into visible-pixel velocity before
  starting the spring. Saturated outward drag contributes zero new visible
  velocity and still starts position recovery. Post-fling retains 1.53333.
- PTR can be caught while Pulling/ThresholdReached and rebounding. It does not
  cancel Refreshing work, programmatic expansion or the completion animation.
- PTR distinguishes a real UP from Compose's consumed synthetic cancellation UP
  in the Initial pass. Cancellation and pointer-scope removal only rebound; a
  per-DOWN generation prevents a queued old release from affecting a new gesture.
- Overscroll reads the current pixel `WindowInfo.containerSize` on measurement
  and axis changes. A stable WindowInfo object is not an immutable size snapshot;
  zero-size windows do not enter drag division. The damping curve is unchanged.
- Reverse drag consumes the visible stretch directly, then passes any movement
  beyond zero to the child. The outward cubic curve is unchanged. A spring
  outside that curve's domain keeps its visible position on outward input and
  can be pulled inward immediately, without clamping or a saturated dead zone.
  `DragConsumption` owns this shared return-to-zero calculation; both callers
  rebuild their raw outward accumulator after returning visible stretch.
- Both components share one local `OverScrollState` within each page. The Pager
  remembers and provides a separate instance for each page, including diagnostics.
  Do not mix the local
  overscroll modifier with the dependency's PTR: that loses its internal shared flag.
- Optional `ScrollTraceSink` emits start/cancel/settle only. It stores nothing and is
  null by default. The app may bridge it to its bounded diagnostic session.

Integration uses the local `PullToRefresh`, `rememberPullToRefreshState` and
`overScrollVertical` together. Existing named arguments stay valid. Add `trace`
and a stable `traceName` such as `settings.ptr` / `settings.overscroll` if needed.
`ScrollDiagnostics.ObservePage` accepts either the old or local PTR state.

Spring startup uses an optional host-provided timestamp in the same time base as
the FrameClock. The default `LocalSpringTimeSource` is null, preserving a first
frame anchor for unknown hosts. The Android Activity explicitly provides its
Choreographer-compatible nanoTime source; a test/custom FrameClock must provide
its own source. `SpringFrameTimeline` advances on the first positive elapsed
time and never moves the anchor backwards. A source replacement affects future
starts only and does not recreate PTR state. This changes startup timing without
changing integration clamps, damping, periods, velocity allocation or cancellation
ownership.

The reverse-consumption order follows AndroidX Foundation 1.12.0
`AndroidOverscroll.android.kt` (release existing stretch before passing the
remaining delta to the child). This is an ownership/conservation reference,
not a claim that the platform stretch uses this app's visual formula. The fixed
upstream sources and reproduced device numbers are recorded in
`verification-temp/scroll-perception-review/source-review.md` at the workspace root.

Validation: run `node scripts/test-takeover-scroll-host.mjs`. It compiles these actual
sources with the already resolved project classpath and Kotlin Compose compiler;
it does not invoke Gradle, ADB, install an app or contact the network. Device hold,
normal scrolling, refresh and Pager regression remain required after integration.
The additional `test-overscroll-range-host.mjs` and `test-ptr-pointer-host.mjs`
check window changes and actual Compose pointer-event cancellation. They run in
the same local verification allowlist and do not establish device frame timing.
