# Maintenance and upgrade guide

This guide catalogs every place where the UI Verification Oracle relies on
library internals or undocumented framework behavior. When you upgrade a
dependency (Compose, Robolectric, Material Components, Coil, Glide, or Kotlin),
use this table to see what could break and which test suites verify it.

For each item below, we answer four questions:

1.  **What does it do?** The concrete runtime step, in plain terms.
2.  **Is it a workaround or a contract?** Whether it depends on an internal API
    or undocumented behavior rather than a guaranteed public API.
3.  **Is it the only viable way?** Why simpler public-API or pixel-only
    approaches do not work.
4.  **What are the edge cases?** Both the cases already handled in code and the
    remaining limitations maintainers should know about.

## Summary of version-sensitive mechanisms (12 items across 5 domains)

| # | Domain | Mechanism | Code location | Upgrade trigger | Verification test suite |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | Compose UI | `LayoutNode` tree & binary linkage | `LayoutNodeBridge.kt` (`root`, `children`, `semanticsConfiguration`, `isTransparent`, `interopView`) | `androidx.compose.ui` upgrade | `LayoutNodeBridgeTest`, `ComposeTraversalTest`, `NodeOriginTest` |
| 2 | Compose UI | `DrawModifierNode` + `Nodes.Layout` bitmask classification | `LayoutNodeBridge.drawNodes`, `ComposeImageCapture.capture` | `androidx.compose.ui`, `foundation`, `material3`, `coil3` upgrade | `ComposeImageCaptureTest`, `ImageEndToEndTest`, `ToggleEndToEndTest` |
| 3 | Compose UI | `GraphicsLayer` & `Painter` `InspectorInfo` reads | `LayoutNodeBridge` (`layerClips`, `layerAlpha`, `ownClips`, `painter`) | `androidx.compose.ui` upgrade | `ComposeTraversalLayerPixelTest`, `TextOpacityCaptureTest`, `ComposeImageClipTest`, `ImageCandidatesTest` |
| 4 | Compose UI | Decorated text-field inner drawing node & `BasicText` layout reproduction | `ComposeTextCapture` (`textFieldDrawingNode`, `drawnLayout`) | `androidx.compose.foundation`, `material3` upgrade | `ComposeTextCaptureTest`, `ViewComposeTextEquivalenceTest` |
| 5 | Compose UI | Uncovered semantics reconstruction, merging `contentDescription`, & raw `A11yNode` snapshot | `ComposeSemantics`, `ComposeContentDescriptionCapture`, `AccessibilityStops` | `androidx.compose.ui` accessibility delegate upgrade | `ComposeSemanticsTest`, `ContentDescriptionCaptureTest`, `AccessibilityStopsTest` |
| 6 | Robolectric / SDK | Window touch mode at launch (`ViewRootImpl.isInTouchMode`) | `TouchModeWindowManager`, `TouchModeCaptureTest` | Robolectric or Android SDK upgrade | `TouchModeCaptureTest`, `TouchModeFocusTest`, `ReflectionAllowlistTest` |
| 7 | Robolectric | Static dialog, toast, and popup state across scenarios | `VerifierCapture` (`resetWindowShadows`, scenario teardown) | Robolectric upgrade | `WindowEndToEndTest`, `VerifierCaptureFilesTest` |
| 8 | Robolectric / SDK | `Choreographer` pause, `AnimationUtils` thread-local clock, and `VelocityTracker` 200 ms window | `ScreenSettle`, `VerifierCapture.rebaseAnimationClock`, `TouchSimulator` | Robolectric or Android SDK upgrade | `ClockAlignmentCaptureTest`, `ClockAlignmentRealViewAnimationsCaptureTest`, `TouchSimulatorTest` |
| 9 | Robolectric | Window requested-size placement and window focus dispatch | `VerifierCapture`, `ActionExecutor` | Robolectric upgrade | `WindowEndToEndTest`, `ActionExecutorTest` |
| 10 | Material Views | Canvas-drawn `TextInputLayout` floating label, `Chip` icons, and `Switch` drawables | `TextInputLayoutLabelCapture`, `ChipIcons`, `SwitchDrawables` | `com.google.android.material` or `androidx.appcompat` upgrade | `MaterialTextInputCaptureTest`, `MaterialImageCaptureTest` |
| 11 | Image loaders | Coil `ContentPainterElement` `InspectorInfo` & Glide semantics `State<Drawable>` | `CoilAdapter`, `GlideAdapter`, `GlideIdling` | `io.coil-kt.coil3` or `com.github.bumptech.glide` upgrade | `CoilAdapterTest`, `GlideAdapterTest`, `GlideIdlingCaptureTest` |
| 12 | Kotlin compiler | Embedded Kotlin PSI AST parser for `SeamLint` (`:seamlint` isolated from `:seamlint-report`) | `SeamLint`, `KotlinParser`, `SeamLintReport` | Kotlin compiler (`org.jetbrains.kotlin`) upgrade | `SeamLintTest`, `SeamLintReportTest` |

---

## How to upgrade a dependency (step-by-step playbook)

Because UI frameworks (especially Jetpack Compose, Material, and Robolectric)
evolve across releases, **we explicitly assume that our verification mechanisms
may need to adapt when a framework version bumps.** Simply bumping a version
number and checking whether the code still compiles is not enough—some changes
alter pixel rendering, modifier chains, accessibility mappings, or Kotlin binary
mangling without causing any compile error.

Follow this four-step playbook whenever you evaluate or adopt a new version of
Compose, Material, Robolectric, Coil, Glide, or Kotlin.

### Step 1: Run a source-level upgrade experiment

In a temporary copy (or branch) of the repository, bump the target version in
`gradle/libs.versions.toml` (for example `compose = "1.13.1"`,
`composeMaterial3 = "1.5.0"`) and run the verification suites listed for that
domain in the summary table above:

```bash
# Example: verifying a Compose + Material 3 upgrade in Gradle
gradle :capture:testDebugUnitTest \
  --tests "*LayoutNodeBridgeTest" \
  --tests "*ComposeTraversalTest" \
  --tests "*ComposeImageCaptureTest" \
  --tests "*ComposeTraversalLayerPixelTest" \
  --tests "*ComposeImageClipTest" \
  --tests "*ComposeTextCaptureTest" \
  --tests "*ComposeSemanticsTest" \
  --tests "*ViewComposeTextEquivalenceTest" \
  --tests "*TextOpacityCaptureTest" \
  --tests "*ImageCandidatesTest" \
  --tests "*NodeOriginTest"
gradle :capture-coil:testDebugUnitTest :capture-glide:testDebugUnitTest
gradle :testkit:testDebugUnitTest \
  --tests "*TouchModeCaptureTest" \
  --tests "*ReflectionAllowlistTest" \
  --tests "*SampleEndToEndTest"
```

These suites are not ordinary unit tests—several of them are **ground-truth
experiments** that compare the oracle's captured data directly against
hardware-rendered pixels (`PixelCopy`), real View captures across `mdpi`/`xhdpi`/`xxhdpi`,
or Compose's real `AccessibilityNodeProvider`.

### Step 2: Check prebuilt binary compatibility (Compose only)

Passing Step 1 proves the **source code** supports the new Compose version, but
it does **not** prove that an already-published binary JAR compiled against the
old minimum Compose version can run on the new Compose runtime.

*   Kotlin compiles calls to `internal` Compose methods using a mangled name
    that includes Compose's Gradle module name (for example
    `LayoutNode.getChildren$ui()` vs
    `LayoutNode.getChildren$androidx_compose_ui_ui()`).
*   To test binary compatibility, publish `:capture` compiled against the *old*
    minimum Compose version to `mavenLocal()` and run an app or test suite that
    resolves the *new* Compose version at runtime.
*   If the binary hits `NoSuchMethodError`, `LayoutNodeBridge` catches it as
    `ComposeBridgeLinkageException` and reports `UNVERIFIED`—meaning users on
    the new Compose line need a new oracle release built with the raised minimum
    Compose version (see `docs/gradle.md`, "Supported Compose versions").

### Step 3: Diagnose failures and decide how to adapt

When a test fails in Step 1 or Step 2, **do not blindly relax test assertions.**
Match the failure to the table below to determine whether the framework changed
an internal signature, a modifier structure, or actual visual/accessibility
behavior:

| Failure symptom | What changed in the framework | What to do |
| :--- | :--- | :--- |
| Compile error in `LayoutNodeBridge.kt` or `KotlinParser.kt` | An `internal` Compose member or Kotlin compiler PSI API was renamed or changed signature | Update the single bridge file (`LayoutNodeBridge.kt` or `KotlinParser.kt`). Check whether the new call also works on the current minimum version; if not, raise the minimum version in `gradle/libs.versions.toml` and update `docs/gradle.md`. |
| Runtime `ComposeBridgeLinkageException` / `UNVERIFIED` on prebuilt JAR | Kotlin `internal` module-name mangling or ABI changed between the compiled version and runtime version | Source stays compatible, but the prebuilt binary line is split. Raise the minimum Compose version in `gradle/libs.versions.toml` when consumers move to the new line, rebuild, and republish. |
| `ComposeImageCaptureTest` fails (wrong `ImageAspect` vs `DrawableAspect`) | A Compose/Material3/Coil widget changed its `Nodes.Draw` / `Nodes.Layout` modifier chain | Inspect the widget's `NodeChain` in a failing test. Update the classification or text-exclusion rule in `ComposeImageCapture.kt` (never add `java.lang.reflect`). |
| Pixel ground-truth test fails (`ComposeTraversalLayerPixelTest`, `ComposeImageClipTest`, `ViewComposeTextEquivalenceTest`, `MaterialTextInputCaptureTest`) | Actual rendering, clipping, or label inset math changed in the framework | Re-run the pixel experiment against hardware rendering (`PixelCopy`) to measure the new behavior. Update the capture formula (e.g., `TextInputLayoutLabelCapture` or `LayoutNodeBridge`), or if no public/compile-time invariant can measure it cleanly anymore, mark that style dimension `UNOBSERVABLE` rather than guessing. |
| `ComposeSemanticsTest` or `ToggleDiffTest` fails | Compose changed how its accessibility delegate maps roles, states, or covered nodes | Compare `ComposeSemantics` output against Compose's real `AccessibilityNodeProvider` on the failing node, and update `ComposeSemantics` (or the equivalence rule in `diff`) to match. |
| `TouchModeCaptureTest` or `ClockAlignmentCaptureTest` fails | Robolectric changed window touch mode, `Choreographer`, `AnimationUtils`, or `VelocityTracker` | Check whether Robolectric **fixed** an upstream bug (for example implementing `IWindowManager.isInTouchMode` on API 34, which lets us *delete* `TouchModeWindowManager`) or introduced a new quirk requiring a `ScreenSettle` / `TouchSimulator` adjustment. |

### Step 4: Record the result and clean up obsolete workarounds

After the suites pass:

1.  Update `gradle/libs.versions.toml` and `docs/gradle.md` if the minimum
    supported version changed.
2.  Remove any workaround that the new version made unnecessary (for example
    `TouchModeWindowManager` once Robolectric fixes API 34 touch mode).
3.  Update the relevant section below so future maintainers know what changed.

### Reference experiment: Compose `1.11.0` -> `1.13.1` and Material 3 `1.4.0` -> `1.5.0`

As a concrete example of Steps 1–2, we ran the upgrade experiment from the
`1.11.0` / `1.4.0` baseline to Compose `1.13.1` + Material 3 `1.5.0` (using
Gradle 9.9.3 and JDK 21):

*   **Source compatibility (Step 1):** All 11 Domain A suites (`196 / 196`
    tests across `LayoutNodeBridgeTest`, `ComposeTraversalTest`,
    `ComposeImageCaptureTest`, `ComposeTraversalLayerPixelTest`,
    `ComposeImageClipTest`, `ComposeTextCaptureTest`, `ComposeSemanticsTest`,
    `ViewComposeTextEquivalenceTest`, `TextOpacityCaptureTest`,
    `ImageCandidatesTest`, and `NodeOriginTest`), plus `:capture-coil`,
    `:capture-glide`, and `:testkit` (`TouchModeCaptureTest`,
    `ReflectionAllowlistTest`, `SampleEndToEndTest`) compiled with **zero code
    changes** and passed **100%**. Every internal member in `LayoutNodeBridge`,
    every `Nodes.Draw` / `Nodes.Layout` bitmask, every `InspectorInfo` read, and
    every pixel/semantics invariant held across two minor Compose releases.
*   **Binary compatibility (Step 2):** Despite 100% source compatibility,
    Compose `1.13.0-beta01` changed its Kotlin internal module-name mangling
    (`$ui` -> `$androidx_compose_ui_ui`). Therefore, a prebuilt JAR compiled
    against Compose `1.11.0` runs on `1.11.x` and `1.12.x`, whereas apps on
    Compose `1.13.x` require an oracle binary compiled against `1.13.x`
    (`docs/gradle.md`, "Supported Compose versions"). This demonstrates why
    upgrading Compose always requires checking **both** source tests and
    prebuilt binary linkage.

---

## Domain A: Jetpack Compose (`androidx.compose.*`)

For the full background experiments and rejected alternatives, see
[Compose internals bridge](compose_internals_bridge.md).

### A1. `LayoutNode` tree traversal and binary linkage (`LayoutNodeBridge`)

*   **What it does.** To walk a Compose screen's UI tree, `LayoutNodeBridge`
    casts the host `View` to Compose's `Owner` interface to get the root
    `LayoutInfo`, then casts each `LayoutInfo` to Compose's `internal`
    `LayoutNode` class to read `.children`, `.semanticsConfiguration`, and
    `.innerCoordinator.isTransparent()`. It also reads embedded `AndroidView`
    instances via `InteroperableComposeUiNode.getInteropView()`.
    *   Every entry point is wrapped in `bridgeCall`, which catches JVM
        `LinkageError` and throws `ComposeBridgeLinkageException` so
        `ScreenCapture` reports an explicit `UnverifiedAspect` if the runtime
        Compose binary is incompatible.
*   **Workaround or contract?** Compile-time access to Kotlin `internal` Compose
    declarations (`@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")`), not
    runtime Java reflection.
*   **Only viable way?** Yes. Public `LayoutInfo` has no `children` property,
    and the public semantics tree (`SemanticsOwner`) omits decorative nodes
    (`contentDescription = null`) and hides descendants inside
    `clearAndSetSemantics` or `null`-callback controls.
*   **Edge cases.**
    *   *Handled (source builds):* If Compose renames an internal member, the
        build fails immediately in one file (`LayoutNodeBridge.kt`).
    *   *Handled (prebuilt binary JARs):* Kotlin compiles `internal` methods
        with a module suffix (like `$ui_release`). If a host app upgrades
        Compose at runtime and changes a signature, `LinkageError` is caught and
        reported as `UNVERIFIED` instead of crashing or falsely passing.
    *   *Upgrade check:* Run `LayoutNodeBridgeTest`, `ComposeTraversalTest`, and
        `NodeOriginTest` on every Compose upgrade.

### A2. Image vs. drawable classification by `Nodes.Draw` and `Nodes.Layout`

*   **What it does.** Every `LayoutNode` holds a chain of modifier nodes
    (`NodeChain`). `LayoutNodeBridge` walks this chain and selects attached
    `DrawModifierNode` instances whose bitmask includes `Nodes.Draw.mask`. Each
    drawing node is rendered by itself onto a transparent offscreen bitmap by
    calling the public `DrawModifierNode.draw` method with a `ContentDrawScope`
    whose `drawContent()` is a no-op (so child content is not mixed in).
    *   **Image (`measures == true`):** If the modifier's bitmask also includes
        `Nodes.Layout.mask` (meaning it both measures its own size and draws)
        and the node has no text semantics, it is emitted as an `ImageAspect`
        (or `UnverifiedAspect` if it draws zero opaque pixels).
    *   **Drawable (`measures == false`):** If the modifier only draws inside
        bounds measured by something else, it is emitted as a `DrawableAspect`.
        A `DrawableAspect` is never compared drawable-to-drawable; it is only
        used to pair a custom image on the other screen or to diagnose hidden
        toggle state in `ToggleDiff`.
*   **Workaround or contract?** Heuristic workaround
    (`@ComposeInternalsWorkaround`). Compose has no public tag saying "this
    modifier is an image." This rule works because image modifiers
    (`PainterNode`, Coil's `ContentPainterNode`) both measure their intrinsic
    size and draw pixels, whereas backgrounds, borders, `Canvas`, and Material 3
    toggles (`Checkbox`, `RadioButton`, `Switch`) separate layout from drawing.
*   **Only viable way?** Yes, without modifying app code (such as adding
    `testTag`s) or reflecting on private modifier fields. Full-screen pixel
    comparison blends container backgrounds into semi-transparent icons and
    misses `1 dp` defects at `mdpi`.
*   **Edge cases.**
    *   *Handled (`Text` and `TextField` painter nodes):* `BasicText` and the
        inner text node of `BasicTextField` also set both `Nodes.Draw` and
        `Nodes.Layout`. They are excluded because they carry
        `GetTextLayoutResult` or `EditableText` semantics
        (`textFields_drawNoImage` in `ComposeImageCaptureTest`).
    *   *Handled (legacy `Modifier.Element` wrappers):* Compose wraps older
        `DrawModifier` implementations in `BackwardsCompatNode`, which
        implements both `DrawModifierNode` and `LayoutModifierNode` in Kotlin's
        type system. Checking the bitmask (`kindSet and Nodes.Layout.mask`)
        instead of `is LayoutModifierNode` classifies draw-only legacy modifiers
        correctly as `measures = false`.
    *   *Known limitation (non-image `Layout + Draw` modifiers):* A modifier
        that implements both `LayoutModifierNode` and `DrawModifierNode` solely
        to clip or shift its children—such as `Modifier.basicMarquee()`
        (`MarqueeModifierNode`) on a non-text container—draws zero pixels when
        `drawContent()` is suppressed, so it is reported as an
        `UnverifiedAspect` (`image node draws nothing`). Conversely, a custom
        `Layout + Draw` node that draws vector art is classified as an
        `ImageAspect`, matching a custom `ImageView` drawable on View.
    *   *Upgrade check:* Re-run `ComposeImageCaptureTest` whenever Compose
        Foundation, Material 3, or Coil 3 is upgraded to confirm that `Image`,
        `Icon`, `AsyncImage`, `Canvas`, `background`, `TextField`, and M3
        toggles keep their expected `Nodes.Draw` / `Nodes.Layout` bitmasks.

### A3. `GraphicsLayer` and `Painter` inspection via `InspectorInfo`

*   **What it does.** At startup, `LayoutNodeBridge` grabs two exact runtime
    `Class<*>` tokens from public Compose factories:
    `Modifier.graphicsLayer(alpha = 0.5f).javaClass` (`graphicsLayerElementType`)
    and `Modifier.paint(EmptyPainter).javaClass` (`painterElementType`). When
    walking a node's modifiers, if `element.javaClass ===` one of those two
    built-in classes, `LayoutNodeBridge` calls
    `ModifierNodeElement.inspectableProperties(InspectorInfo)` to read `alpha`,
    `CompositingStrategy`, `BlendMode`, `ColorFilter`, `RenderEffect`, `clip`,
    `Shape`, or `Painter`.
*   **Workaround or contract?** Behavioral workaround
    (`@ComposeInternalsWorkaround`). Because the active `GraphicsLayer` on
    `NodeCoordinator` is private, we read the settings from the modifier element
    that configured it. This relies on two assumptions:
    1.  `Modifier.graphicsLayer(...)` with parameters always produces the same
        element class and populates `InspectorInfo` explicitly.
    2.  A layer modifier's layer lives on the `NodeCoordinator` wrapped by that
        modifier, while `RootMeasurePolicy` places root children with a default
        non-offscreen layer (`alpha = 1f`).
*   **Only viable way?** Yes, without reflecting on private fields
    (`GraphicsLayerOwnerLayer.graphicsLayer` or `PainterElement.painter`). The
    strict `===` class check is critical: if a custom `ModifierNodeElement` does
    not override `inspectableProperties`, Compose's base class falls back to
    `tryPopulateReflectively`, which uses Java reflection.
*   **Edge cases.**
    *   *Handled (custom `ModifierNodeElement`s):* Custom modifiers are never
        inspected by default (`LayoutNodeBridgeTest` and
        `ComposeImageCaptureTest` verify this using a test modifier whose
        `inspectableProperties` throws if called).
    *   *Known limitation (lambda `Modifier.graphicsLayer { ... }` and
        `placeWithLayer` / `LazyColumn`):* Layers configured inside a lambda or
        placed by a parent layout cannot be read without reflection or
        re-running user lambdas. `LazyColumn` item contents are verified
        normally with only item-level `opacity` marked `UNOBSERVABLE`;
        descendants overflowing outside an unknown layer's bounds are marked
        `UNVERIFIED`; and `Image(Modifier.graphicsLayer { clip = true; shape = ... })`
        does not apply the block clip.
    *   *Upgrade check:* Run `ComposeTraversalLayerPixelTest`,
        `TextOpacityCaptureTest`, `ComposeImageClipTest`, and
        `ImageCandidatesTest` after every Compose upgrade; each test compares
        bridge outputs against hardware-rendered window pixels.

### A4. Decorated text-field inner node and `BasicText` layout reproduction

*   **What it does.**
    *   In `BasicTextField` and `OutlinedTextField`, the outer decorated box
        holds the text semantics, while an inner child node draws the actual
        characters. `ComposeTextCapture` walks descendant `LayoutNode`s to find
        the unique placed leaf (ignoring sub-texts like labels, placeholders,
        prefixes, or suffixes) whose size equals `TextLayoutResult.size` and
        whose parent's `FirstBaseline` alignment line matches
        `(offset.y + layout.firstBaseline).roundToInt()`.
    *   For `BasicText`, string-based fast-path optimizations can omit some
        layout details, so `drawnLayout` re-measures `TextLayoutInput` with
        `TextMeasurer` when needed to get consistent multi-line geometry.
*   **Workaround or contract?** Structural invariant over public layout
    coordinates and alignment lines (uses `LayoutNodeBridge.children`).
*   **Edge cases.**
    *   *Handled:* If zero or multiple descendant leaves match both size and
        `FirstBaseline` (for instance, if a future Compose rewrite stops
        publishing `FirstBaseline` on the drawing node's parent), capture never
        guesses and emits `UnverifiedAspect` (`NO_DRAWING_NODE`).
    *   *Upgrade check:* Run `ComposeTextCaptureTest` and
        `ViewComposeTextEquivalenceTest` (at `mdpi`, `xhdpi`, `xxhdpi`).

### A5. Uncovered semantics (`ComposeSemantics`) and raw `A11yNode`

*   **What it does.** Compose's Android accessibility bridge
    (`AccessibilityNodeProvider`) has two quirks compared to View: it drops
    nodes covered by a sibling clickable overlay (like a modal scrim), and it
    moves a merging container's own `contentDescription` onto a synthetic
    virtual child node. `ComposeSemantics` and
    `ComposeContentDescriptionCapture` mirror
    `AndroidComposeViewAccessibilityDelegateCompat`'s rules over the public
    `RootForTest.semanticsOwner.unmergedRootSemanticsNode` tree so covered
    toggles and merged descriptions match View's `AccessibilityNodeInfo`.
    *   Each framework's raw accessibility fields (`role`, `stateDescription`,
        `checked`, `selected`, `actionLabels`) are stored as-is in `A11yNode`
        during `capture` without cross-toolkit normalization. All equivalence
        rules (such as View `RadioButton` `isChecked` vs Compose
        `Role.RadioButton` `Selected`, or View `Tab` `isSelected` vs Compose
        `Role.Tab`) live in `diff` (`AccessibilityStops`, `AccessibilityDiff`,
        `ToggleDiff`), while tri-state checkboxes preserve
        `AffordanceAspect.indeterminate` (`State.Mixed`).
*   **Workaround or contract?** Behavioral mirror of Compose's accessibility
    delegate built purely on public semantics APIs (`overview.md P4`).
*   **Edge cases & upgrade check.** If Compose changes how
    `populateAccessibilityNodeInfoProperties` maps `Role.Tab`,
    `Role.RadioButton`, `ToggleableState`, or `Selected`, `ComposeSemanticsTest`
    (which checks field-for-field parity against the provider on uncovered
    nodes) and `ToggleDiffTest` fail immediately. Re-run `ComposeSemanticsTest`,
    `ContentDescriptionCaptureTest`, and `ToggleDiffTest` on every Compose
    upgrade.

---

## Domain B: Robolectric and Android Framework

### B1. Window touch mode on API 34 (`TouchModeWindowManager`)

*   **What it does.** On a real phone, touch mode is `true`, so opening a screen
    does not automatically focus the first focusable `View`. On Android API 34
    (`UPSIDE_DOWN_CAKE`) in Robolectric, `ViewRootImpl.isInTouchMode()` queries
    `WindowManagerGlobal.sWindowManagerService.isInTouchMode(...)`, which
    Robolectric leaves as a null-returning stub (`false`), causing every window
    to auto-focus its first focusable `View`.
    *   On API 34 only, `TouchModeWindowManager.ensureInstalled()` (in
        `java/com/google/uiverification/testkit/touchmode/`) wraps that stub in
        a single dynamic `Proxy` whose `isInTouchMode` method returns
        `ShadowWindowManagerGlobal.getInTouchMode()` and forwards all other
        calls unchanged.
    *   API 33 (`IWindowSession.getInTouchMode`) and API 35+
        (`mAttachInfo.mInTouchMode`) already honor
        `Instrumentation.setInTouchMode(true)` in Robolectric and are untouched.
*   **Workaround or contract?** This is the **only** `java.lang.reflect` or
    `kotlin.reflect` usage in the entire repository. It is isolated in
    `testkit/touchmode` (never in `capture`, `aspect`, `diff`, `marker`, or
    `seamlint`), gated strictly on `SDK_INT == 34`, and enforced across all
    compiled `.class` files by `ReflectionAllowlistTest`.
*   **Only viable way?** Yes. Four non-reflective alternatives were tested and
    ruled out:
    1.  *Public `ViewTreeObserver` / `FOCUS_BLOCK_DESCENDANTS` hook:* Runs
        before app `OnGlobalLayoutListener` callbacks registered in `onCreate`,
        breaking legitimate app `requestFocus()` calls, and misses `Dialog` and
        `PopupWindow` windows.
    2.  *Custom `@Implements` Robolectric shadow (`ShadowViewRootImpl`):*
        Forbidden by strict Bazel test runners that ban custom shadows of
        Android framework classes.
    3.  *Patching Robolectric's global `ShadowViewRootImpl`:* Changing launch
        focus globally on API 34 breaks hundreds of existing unrelated unit
        tests in large monorepos that assume the first focusable `View` gets
        focus.
    4.  *Forcing API 35 everywhere:* Breaks test suites and baselines explicitly
        pinned to `@Config(sdk = [34])` or `targetSdkVersion = 34`.
    Because `android.view.IWindowManager` and `android.view.WindowManagerGlobal`
    are `@hide` framework classes absent from `android.jar`, a dynamic `Proxy`
    scoped to `TouchModeWindowManager` on API 34 is the only solution that works
    in both Bazel and Gradle without affecting other tests.
*   **Edge cases.**
    *   *Handled (idempotency):* Checks `Proxy.isProxyClass` and the handler
        type before wrapping so repeated scenarios never stack proxies.
    *   *Handled (app-requested focus):* Preserves focus explicitly requested in
        `onCreate`, `OnGlobalLayoutListener`, `<requestFocus/>`, dialogs, and
        Compose `LaunchedEffect { focusRequester.requestFocus() }`.
    *   *Upgrade check:* Run `TouchModeCaptureTest`, `TouchModeFocusTest`, and
        `ReflectionAllowlistTest` (covering API 33, 34, and 35) whenever
        Robolectric is upgraded. Once Robolectric implements
        `IWindowManager.isInTouchMode` upstream and supported consumers upgrade
        past that release, `TouchModeWindowManager` can be deleted.

### B2. Static window and popup state across scenarios (`VerifierCapture`)

*   **What it does.** Robolectric stores dialogs, toasts, pending intents, and
    popup windows in process-wide static shadows (`ShadowAlertDialog`,
    `ShadowDialog`, `ShadowPendingIntent`, `ShadowToast`). `VerifierCapture`
    resets these shadows whenever a scenario opens or closes so leftover windows
    from one trace never leak into the next trace or retain destroyed `Activity`
    instances.
*   **Upgrade check.** Run `WindowEndToEndTest`, `VerifierCaptureFilesTest`, and
    multi-scenario memory soak checks after Robolectric upgrades.

### B3. `Choreographer`, `AnimationUtils`, and `VelocityTracker` quirks

*   **What it does.**
    1.  *Infinite vsync loops (`ScreenSettle`):* `Choreographer` drives frame
        callbacks. `ScreenSettle` pauses `ShadowChoreographer` during
        zero-duration looper idles so `RippleDrawable` / `RippleHostView`
        `scheduleVsync()` calls do not advance `ShadowSystemClock` by `15 ms`
        per frame forever.
    2.  *Rewound clock (`VerifierCapture.rebaseAnimationClock`):* Between tests,
        `ShadowPausedSystemClock.reset()` rewinds the fake clock, but Android's
        `AnimationUtils` keeps a forward-only thread-local timestamp. Reading
        `AnimationUtils.currentAnimationTimeMillis()` outside a frame before a
        scenario starts resets that timestamp to the current clock.
    3.  *Fling velocity (`TouchSimulator`):* Android's `VelocityTracker` measures
        swipe/fling speed from recent touch events. `TouchSimulator` starts
        every swipe and drag with a move step just past touch slop and spaces
        move events within Robolectric `ShadowVelocityTracker`'s `200 ms` window
        so `VelocityTracker` does not clear its history (`Movement.clear()`) or
        report `0 px/s`.
*   **Upgrade check.** Run `ClockAlignmentCaptureTest`,
    `ClockAlignmentRealViewAnimationsCaptureTest`, `TouchSimulatorTest`, and
    `ActionExecutorTest` on every Robolectric upgrade.

### B4. Window placement (`useRequestedSize`) and focus dispatch

*   **What it does.** Requires
    `robolectric.windowManager.useRequestedSize=true` so dialogs and popups are
    placed at actual device dimensions rather than `(0, 0)`, and dispatches
    window focus transitions via `ShadowViewRootImpl.callWindowFocusChanged`.
*   **Upgrade check.** Run `WindowEndToEndTest` and `ActionExecutorTest`.

---

## Domain C: Material Components for Android (`com.google.android.material`)

### C1. Measured formulas for canvas-drawn Material widgets

*   **What it does.** Material's `TextInputLayout` draws its floating/expanded
    hint label directly onto a `Canvas` using an internal `CollapsingTextHelper`
    rather than a child `TextView`. `TextInputLayoutLabelCapture` computes
    whether and where that label is drawn using only public getters
    (`boxBackgroundMode`, `editText` bounds and padding, `isHintExpanded`, hint
    `TextAppearance`), leaving the collapsed vertical baseline `UNOBSERVABLE`
    where internal animation math is not public. Similarly, `ChipIcons` and
    `SwitchDrawables` read candidate `Drawable` references from public `Chip`
    and `SwitchCompat` getters so they can be drawn in isolation.
*   **Workaround or contract?** Typed library adapter using public APIs only
    (`overview.md R6`), verified directly against rendered pixels.
*   **Edge cases & upgrade check.** If a new Material Components release changes
    `TextInputLayout` label insets or `ChipDrawable` child-drawable behavior,
    `MaterialTextInputCaptureTest` and `MaterialImageCaptureTest` compare the
    adapter's bounds and fingerprints against hardware-rendered ink and fail
    loudly. Re-run both suites whenever `com.google.android.material` or
    `androidx.appcompat` is upgraded.

---

## Domain D: Third-Party Image Loaders (`Coil 3`, `Glide`)

### D1. Report-only image source adapters (`CoilAdapter`, `GlideAdapter`)

*   **What it does.** These optional adapters attach the human-readable image
    source (such as a URL or resource name) to `ImageAspect.source` for easier
    debugging:
    *   `CoilAdapter`: reads `CoilUtils.result(imageView)?.request` on View, and
        reads `ImageRequest` or `AsyncImagePainter` from `InspectorInfo` values
        populated by Coil's `ContentPainterElement` / `PainterElement` on
        Compose.
    *   `GlideAdapter`: records loaded `(resource, model)` pairs via a public
        `RequestListener` and matches the `State<Drawable>` that `GlideImage`
        attaches to its Compose semantics node by object identity.
*   **Edge cases & upgrade check.** `ImageAspect.source` is strictly
    `@ReportOnly` and never affects the pass/fail `Verdict`. If a future Coil or
    Glide release stops exposing those values, `source` degrades safely to
    `null` (never a wrong source name), and `CoilAdapterTest` /
    `GlideAdapterTest` catch the change immediately.

---

## Domain E: Kotlin Compiler PSI (`:seamlint`)

### E1. Kotlin compiler embedded PSI tree (`KotlinParser`)

*   **What it does.** `SeamLint` statically checks `VerifierSeam` Kotlin source
    files before tests run (rejecting asymmetric hooks, reflection, clock
    manipulation, and environment leaks). To parse Kotlin accurately,
    `KotlinParser` uses the Kotlin compiler's own AST parser
    (`KotlinCoreEnvironment` and `KtTreeVisitorVoid`, known as the PSI tree).
    *   Pure-Kotlin report and coverage models live in a separate compiler-free
        module `:seamlint-report` (`//.../seamlint:report`), and `:seamlint`'s
        Gradle publication keeps `kotlin-compiler` out of its published Maven
        runtime POM so downstream consumers never pull in unshaded
        `com.intellij.*` classes.
*   **Edge cases & upgrade check.** `KotlinCoreEnvironment` is an internal
    compiler API whose setup methods can change across major Kotlin compiler
    releases (for example during K2 FIR frontend transitions). Run
    `SeamLintTest` in both the Bazel build and the Gradle build whenever the
    Kotlin version in `libs.versions.toml` is upgraded.
