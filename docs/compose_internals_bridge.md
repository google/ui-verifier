# Compose internals bridge

This document explains why the Compose capture layer reads Compose's internal
`LayoutNode` tree through a single compile-time bridge (`LayoutNodeBridge`)
instead of using public APIs alone or Java runtime reflection. It also records
the experiments that ruled out alternative designs and the trade-offs of this
boundary.

## Why public Compose APIs alone are not enough

To verify that a migrated Jetpack Compose screen matches a legacy Android View
screen, the oracle needs to inspect everything the user sees: every text string
and its position, every icon or image, every interactive control, and effects
like clipping or transparency.

Android Views and Jetpack Compose expose very different public APIs for this:

*   **Android View (everything is public).** Any widget in a `ViewGroup` lets
    you walk its child views (`ViewGroup.getChildAt`), inspect how text was laid
    out (`TextView.getLayout`), read its accessibility state
    (`View.createAccessibilityNodeInfo`), and fetch its drawables
    (`ImageView.getDrawable`, `TextView.getCompoundDrawables`). This works even
    when a widget has no accessibility label.
*   **Jetpack Compose (split into two trees, and the drawing tree is mostly
    hidden).** Compose exposes a public *semantics tree* (`SemanticsOwner`),
    which is built for screen readers and accessibility tools—so it only
    contains nodes that carry accessibility metadata. Meanwhile, the actual
    *layout and drawing tree* (`LayoutInfo`) is only partially public: it does
    not expose a node's children (`children`), its drawing modifiers
    (`DrawModifierNode`), or its graphics layer settings (`alpha`, `clip`,
    `shape`, `compositingStrategy`).

Because of this gap, three very common UI patterns cannot be verified accurately
using public Compose APIs alone.

### 1. Decorative images over backgrounds (`contentDescription = null`)

```kotlin
// Legacy View
ImageView(context).apply {
  setImageResource(R.drawable.ic_arrow_right)
  contentDescription = null
}

// Migrated Compose
Box(modifier = Modifier.size(48.dp).background(Color.LightGray)) {
  Image(
    painter = painterResource(R.drawable.ic_arrow_right),
    contentDescription = null,
  )
}
```

Two details of Compose make this hard to observe:

1.  **`painterResource` does not keep the resource ID.** When
    `painterResource(R.drawable.ic_arrow_right)` runs, it decodes the vector or
    bitmap into a `VectorPainter` or `BitmapPainter` and discards the resource
    ID and name. Not even Java reflection on the `Painter` can recover
    `R.drawable.ic_arrow_right`. Instead, the oracle compares images using a
    *perceptual fingerprint*—a compact visual signature computed from the
    image's rendered pixels ([Image capture](image_capture.md#what-an-image-is)).
2.  **`contentDescription = null` hides the image from the semantics tree.**
    Decorative icons (like arrows or dividers) normally set
    `contentDescription = null` so screen readers skip them. When that happens,
    `Image`, `Icon`, and Coil's `AsyncImage` do not emit `Role.Image` or any
    other semantics property. In the public `SemanticsOwner` tree, the image
    either disappears completely or looks like an empty container.
    *   If we simply cropped the full-screen screenshot at that spot, the
        `Color.LightGray` background behind the arrow would blend into the
        pixels and break the match against `ImageView.getDrawable()` (which only
        contains the arrow itself).
    *   Instead, the capture walks the `LayoutNode` tree to find the image's
        `DrawModifierNode` and asks it to draw onto a fresh, transparent bitmap.
        That isolates the arrow's own pixels from whatever is behind it.

### 2. Decorated text fields and semantics-free toggle drawings

```kotlin
OutlinedTextField(
  value = query,
  onValueChange = onQueryChange,
  label = { Text("Search") },
)

Row(modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
  Checkbox(checked = isChecked, onCheckedChange = null)
  Text(text = "Enable notifications")
}
```

These two snippets show two different places where the public semantics tree
does not match what is actually drawn on screen:

*   **Decorated text fields (`OutlinedTextField` / `BasicTextField`).**
    An `OutlinedTextField` has two layers: an *outer box* (which includes the
    border, padding, and `"Search"` label) and an *inner node* where the typed
    characters are actually painted.
    *   Compose attaches the public text semantics (`EditableText` and
        `GetTextLayoutResult`) to the **outer box**, not the inner node.
    *   If the oracle used the outer box's coordinates, the text position would
        be off by the border, padding, and scroll offset (up to `13 dp`
        vertically and `4 dp` horizontally), causing false position mismatches
        against a legacy `EditText`.
    *   To get the exact text coordinates, the capture walks
        `(node as LayoutNode).children` down into the field and finds the single
        placed leaf node whose size matches `TextLayoutResult.size` and whose
        parent's `FirstBaseline` alignment line matches the text's baseline
        ([Text capture][text-fields]).

*   **Semantics-free `Checkbox` inside a row.**
    In Compose, when an entire row should toggle a checkbox, the recommended
    accessibility pattern is to put `Modifier.toggleable(...)` on the `Row` and
    pass `onCheckedChange = null` to the child `Checkbox` (so a screen reader
    announces the whole row as one checkable item instead of two).
    *   In that pattern, the child `Checkbox` emits **no accessibility
        semantics** at all; the oracle reads the toggle state (`isCheckable`,
        `isChecked`) from the parent `Row`'s public `AccessibilityNodeInfo`.
    *   Still, when the capture walks the `Checkbox`'s `LayoutNode`, it finds an
        internal drawing node that paints pixels without measuring its own
        intrinsic size (its internal `Canvas`: `draws = true`,
        `measures = false`). The oracle renders those isolated pixels as a
        `DrawableAspect`.
    *   Keeping that `DrawableAspect` solves three problems:
        1.  On a normal screen, a `DrawableAspect` never triggers a failure by
            itself.
        2.  If one screen draws a custom toggle icon using an `Image`
            (`ImageAspect`) while the other uses a `Canvas` (`DrawableAspect`),
            the diff can still pair them.
        3.  It catches the subtle bug shown in the snippet above, where the
            developer accidentally wrote `Row(Modifier.clickable)` instead of
            `Row(Modifier.toggleable)`. Because `Checkbox` has
            `onCheckedChange = null` and `Row` only has `clickable`, the toggle
            state is completely hidden from accessibility tools. Thanks to the
            `DrawableAspect`, `ToggleDiff` sees that a checkbox *was* drawn at
            the legacy toggle's position, so it reports the exact root cause
            (`STATE_NOT_EXPOSED`) instead of a misleading `MISSING` error.

### 3. Shaped image clips and node opacity (`Modifier.clip`, `Modifier.alpha`)

```kotlin
Image(
  painter = painterResource(R.drawable.avatar),
  contentDescription = "Avatar",
  modifier = Modifier.size(40.dp).clip(CircleShape),
)

Text(
  text = "Submit",
  modifier = Modifier.alpha(0.5f),
)
```

Modifiers like `Modifier.clip(CircleShape)` and `Modifier.alpha(0.5f)` do not
run inside `DrawModifierNode.draw`. Instead, they configure a hardware
`GraphicsLayer`—a GPU rendering step that crops or fades the widget *after* it
finishes drawing.

Compose stores the active `GraphicsLayer` in a private field
(`GraphicsLayerOwnerLayer.graphicsLayer`), and `NodeCoordinator.layerBlock` is
`protected`. Neither can be read through any public or internal getter.

## Experiments and rejected alternatives

Before choosing `LayoutNodeBridge` (`overview.md P7`), we built and measured
alternative approaches.

### Experiment 1: Public `SemanticsNode`-only traversal

*   **Hypothesis.** Walking `SemanticsOwner.unmergedRootSemanticsNode` might be
    enough to capture every visible text, image, and control without touching
    `LayoutNode` internals.
*   **Design.** We compared a semantics-only capture against legacy `View`
    captures on real screens containing decorative icons, toggleable rows,
    buttons with icons, and `OutlinedTextField` forms.
*   **Results.**
    *   Every decorative `Image` or `Icon` with `contentDescription = null` had
        no `Role.Image` and produced no `ImageAspect` on Compose, while
        `ImageView.getDrawable()` produced one on View. This caused false
        `MISSING` failures on chevrons, toolbar icons, avatars, and
        illustrations.
    *   In `Row(Modifier.toggleable(...))` layouts, `Checkbox` and `Switch`
        children with `null` callbacks emitted no semantics nodes.
    *   In decorated text fields, using the outer semantics bounds missed the
        inner padding (up to `13 dp` vertical and `4 dp` horizontal error
        compared to where the characters were actually drawn).
*   **Conclusion.** Rejected. The semantics tree models what a screen reader
    announces, not the physical layout and drawing tree.

### Experiment 2: Full-screen composited `Canvas` pixel diff

*   **Hypothesis.** Instead of reading Compose internals to isolate individual
    draw nodes, we could render both screens to full bitmaps, mask out text
    boxes (which are compared structurally via `Layout` / `TextLayoutResult`),
    and compare all remaining pixels using CIE-Lab color distance with
    anti-aliasing tolerances.
*   **Design.** We built a prototype pixel-diff tool (`max(dE76_white,
    dE76_black)`, `1 px` neighborhood tolerance, `1 px` morphological erosion,
    connected-blob area threshold) and tested 336 parameter combinations across
    four screen densities—`mdpi` (`1x`), `hdpi` (`1.5x`), `xhdpi` (`2x`), and
    `xxhdpi` (`3x`)—over:
    *   12 equivalent View/Compose pairs (icons, rounded shapes, borders,
        `MaterialButton`, `MaterialCardView`, compound drawables),
    *   28 intentional single-defect mutants (`0.5`–`2 dp` shifts, `24 -> 20 dp`
        icon shrink, missing `1 dp` border, tint and color changes),
    *   6 equivalent Material toggle pairs (`CheckBox`, `RadioButton`, `Switch`)
        and 3 broken-state toggle mutants,
    *   34 Material component pairs and a full `360 x 800 dp` 12-row list screen
        to measure speed and memory.
*   **Results.**

| Metric or case | Measured result | Impact on verification |
| :--- | :--- | :--- |
| `mdpi` (`1x`) defect detection | `6 / 28` clear defects were falsely accepted (`1 dp` offset, `1 dp` width, `1 dp` icon shift, missing `1 dp` border); `0 / 336` parameter sets achieved zero error at `mdpi` or `hdpi` | At `1x` density, `1 dp = 1 px`, which is the same width as the `1 px` anti-aliasing tolerance—hiding real `1 dp` regressions |
| Semi-transparent icon over container background | Fingerprint differed by `2` to `7` quantization levels over colored, `MaterialButton`, and `Chip` backgrounds vs `0` levels when isolated ([Image capture](image_capture.md#experiment-the-images-own-pixels)) | Container backgrounds, ripples, or elevation shadows leak into the icon's pixels and cause false mismatches |
| Toggle widget chrome vs state change (`xxhdpi`) | Equivalent `CheckBox` (`18 dp` vs `20 dp` box): `79.1 dp^2` mismatch; equivalent `RadioButton` alignment: `243.6 dp^2`; actual `RadioButton` state bug (selected vs unselected): `303.4 dp^2` | Normal visual differences between View and Compose toggles are nearly as large as a real state bug, so no pixel threshold separates them |
| Full-screen cost at `xxhdpi` (`1080 x 2400`) | `348 ms` median diff time and `~130 MB` buffer allocation per screen comparison vs `0.36 ms` median per isolated Compose image node at `xhdpi` | Too slow and memory-heavy for multi-step interaction traces (`overview.md R5`) |

*   **Conclusion.** Rejected as the main diff mechanism (`overview.md R5`).
    Pixels are used only for small, isolated element fingerprints where each
    image is drawn without whatever sits behind it.

### Experiment 3: Per-image own-clip masking

*   **Hypothesis.** Running `DrawModifierNode.draw` alone might be enough to
    match View and Compose images without reading `Modifier.clip`.
*   **Design.** We surveyed 230 app screens (10 had circular/shaped avatars
    using `ShapeableImageView` or `View.setClipToOutline` on View vs
    `Image(Modifier.clip(...))` on Compose) and measured 366 equivalent pairs
    across `mdpi`, `xhdpi`, and `xxhdpi`.
*   **Results.** `ShapeableImageView` clips its corners directly inside
    `onDraw`, so its isolated pixels are already circular. In contrast,
    `Image(Modifier.clip(CircleShape))` draws a full unclipped square inside
    `DrawModifierNode.draw` and applies the circle later in its `GraphicsLayer`.
    Without applying that clip mask, corner fingerprint cells differed by up to
    `15` levels (the entire `[0, 15]` scale). Applying the anti-aliased
    `ClipMask` from `LayoutNodeBridge.ownClips` reduced the difference to at
    most `1` level across all 366 pairs
    ([Image capture: The image's own clip][own-clip]).
*   **Conclusion.** Reading the clip `Shape` from `Modifier.graphicsLayer(...)`
    on the image node is required to match shaped images.

### Experiment 4: Offscreen graphics layers and `LazyColumn` items

*   **Hypothesis.** An ancestor's offscreen `GraphicsLayer` crops children that
    overflow its box on hardware rendering. Meanwhile, layers whose settings
    cannot be inspected—such as `LazyColumn` items (placed via `placeWithLayer`)
    or lambda-configured `Modifier.graphicsLayer { ... }`—can be marked as
    "unknown" without flooding real screens with `UNVERIFIED` verdicts.
*   **Design.** We compared hardware (`PixelCopy`) vs software (`View.draw`)
    clipping across 26 layer setups in `ComposeTraversalLayerPixelTest`, and
    checked the impact across 17 Material component and animation screens (181
    captured aspects, 18 lambda layers).
*   **Results.**
    *   `Modifier.alpha(< 1f)` and `CompositingStrategy.Offscreen` clip
        overflowing descendants on hardware rendering; `ModulateAlpha` without
        effects does not ([Visibility capture][layer-clipping]).
    *   When a layer is marked unknown, a child is flagged `UNVERIFIED` **only
        if its visible bounds actually extend outside the layer's box** (so the
        unknown clip would change what is visible). Across all 17 screens (181
        aspects), marking all 18 lambda layers as unknown changed `0` aspects.
    *   Inside `LazyColumn` and `LazyRow` items (which Compose places via
        `placeWithLayer`), texts, images, bounds, styles, and affordances inside
        the item box are verified normally; only the item's node-level `opacity`
        style check is marked `UNOBSERVABLE` instead of being guessed
        ([Text capture: Opacity](text_capture.md#opacity)).

## Why runtime reflection was also rejected

An early prototype read Compose image and background fields using Java runtime
reflection (`java.lang.reflect`: `Class.getDeclaredFields` +
`Field.setAccessible(true)` on `PainterElement`, `BackgroundElement`, and
`GraphicsLayerOwnerLayer`). We rejected runtime reflection (`overview.md R4`)
for three reasons:

1.  **Silent runtime breakage.** Looking up private fields by string name is not
    checked by the compiler. If a minor Compose update renames a field—or R8
    obfuscates it—the code still compiles and fails silently at runtime with
    empty captures or exceptions.
2.  **Platform and JVM restrictions.** Android hidden-API enforcement and JDK
    module boundaries restrict reflective access to non-public members.
3.  **Unnecessary once `DrawModifierNode` is invoked directly.** Calling the
    public `DrawModifierNode.draw(ContentDrawScope)` method on a transparent
    bitmap automatically applies `ContentScale`, `Alignment`, `ColorFilter`,
    tint, and painter `alpha` using Compose's own drawing code. There is no need
    to reflectively read `PainterElement`'s private fields one by one.

## The chosen compromise: zero reflection, one compile-time bridge (`P7`)

| Approach | Decorative `Image(..., null)` | Semi-transparent background isolation | Shaped `Modifier.clip` avatars | `1 dp` defect sensitivity | Compose cost (`R5`) | `java.lang.reflect` | Version change failure mode |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Public `SemanticsNode` only | Fails (`MISSING`) | Yes (when described) | Fails (`15` levels) | Yes | Fast | Zero | Never breaks |
| Full-screen `Canvas` pixel diff | Yes | Fails (`2`–`7` levels) | Yes | Fails at `mdpi` (`6 / 28` missed); toggle state inseparable | Slow (`348 ms`, `130 MB` at `xxhdpi`) | Zero | Never breaks |
| Per-modifier `java.lang.reflect` | Yes | Yes | Fragile | Yes | Fast | Uses private field reflection (`R4` violation) | Breaks silently at runtime / under R8 |
| **`LayoutNodeBridge` (`P7`, chosen)** | **Yes** | **Yes (`0` levels)** | **Yes (`<= 1` level)** | **Yes** | **Fast (`0.36 ms` / image)** | **Zero** | **Checked at compile time; `LinkageError` -> `UNVERIFIED` at runtime** |

The oracle enforces two strict guardrails around Compose internals:

1.  **Zero `java.lang.reflect` in `capture` (enforced by
    `ReflectionAllowlistTest`).** All access to Compose `internal` members is
    confined to a single file, `LayoutNodeBridge.kt`, using
    `@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")`, and to
    `LayoutNodeBridgeCompat.kt`, which holds the internal members that only
    some Compose versions have and of which a build compiles the source for
    its Compose version
    ([Gradle build](gradle.md#members-that-only-newer-compose-versions-have)).
    Because these are normal Kotlin calls rather than string lookups, the
    Kotlin compiler type-checks every call at build time.
    *   If a prebuilt JAR of the oracle is later run against a binary-incompatible
        Compose runtime, the JVM throws `LinkageError`. `LayoutNodeBridge`
        catches it and `ScreenCapture` emits an explicit `UnverifiedAspect` on
        the Compose host instead of crashing or silently passing.
2.  **Guarded `InspectorInfo` reads that never trigger Compose's reflective
    fallback.** Compose modifiers have a debugging hook called
    `inspectableProperties(InspectorInfo)` used by Layout Inspector. However, if
    a custom `ModifierNodeElement` subclass does not override that method,
    Compose's base class falls back to `tryPopulateReflectively`, which uses
    Java reflection! To guarantee that fallback never runs:
    *   At initialization, `LayoutNodeBridge` creates two dummy built-in
        modifiers using public factories—`Modifier.graphicsLayer(alpha = 0.5f)`
        and `Modifier.paint(EmptyPainter)`—and saves their exact runtime classes
        (`graphicsLayerElementType` and `painterElementType`).
    *   `LayoutNodeBridge` only calls `inspectableProperties(InspectorInfo)`
        when `element.javaClass ===` one of those two built-in classes (both of
        which override `inspectableProperties()` explicitly without reflection).
        It also invokes `inspectableProperties` directly instead of going
        through `InspectableValue.inspectableElements` (which would call
        `KClass.simpleName`).
    *   Custom `ModifierNodeElement` subclasses are never inspected unless the
        caller explicitly passes an opt-in library adapter (such as
        `CoilAdapter`, whose `ContentPainterElement` also overrides
        `inspectableProperties` without reflection).

### Surface of `LayoutNodeBridge`

| Function | Internal or behavioral dependency | Why required | Verification test |
| :--- | :--- | :--- | :--- |
| `root(View)` | `(view as? Owner)?.root` | Locate the root `LayoutInfo` hosted by an `AndroidComposeView` | `LayoutNodeBridgeTest` |
| `children(LayoutInfo)` | `(node as LayoutNode).children` | Walk placed child `LayoutNode`s, including decorative leaves and text-field descendants | `LayoutNodeBridgeTest`, `ComposeTraversalTest` |
| `semanticsConfiguration(LayoutInfo)` | `(node as LayoutNode).semanticsConfiguration` | Read unmerged node semantics (`GetTextLayoutResult`, `EditableText`, `VerifierSkip`) in `O(1)` even inside `clearAndSetSemantics` subtrees | `LayoutNodeBridgeTest`, `ComposeTextCaptureTest` |
| `isTransparent(LayoutInfo)` | `layoutNode.innerCoordinator.isTransparent()` | Skip subtrees drawn with `alpha = 0f` | `ComposeTraversalTest` |
| `drawNodes(LayoutInfo)` | `layoutNode.nodes`, `Nodes.Draw`, `Nodes.Layout` | Distinguish `Draw + Layout` image nodes from draw-only backgrounds, borders, `Canvas`, and M3 toggles | `ComposeImageCaptureTest` |
| `layerClips(LayoutInfo)` & `layerAlpha(LayoutInfo)` | `NodeCoordinator` chain + `graphicsLayerElementType` `InspectorInfo` (`@ComposeInternalsWorkaround`); on Compose 1.13 and later, `layerAlpha` reads `NodeCoordinator.alpha` (`LayoutNodeBridgeCompat`); in a Compose-to-Compose comparison, `layerClips` runs the block of `blockGraphicsLayerElementType` again on `LayoutNodeBridgeCompat.RecordingScope` | Clip descendants to ancestor offscreen layers and read node `opacity` | `ComposeTraversalLayerPixelTest`, `TextOpacityCaptureTest` |
| `ownClips(LayoutInfo, DrawNode)` | `LayoutInfo.getModifierInfo()` + `graphicsLayerElementType` `InspectorInfo` (`@ComposeInternalsWorkaround`) | Mask isolated image drawings by `Modifier.clip(shape)` | `ComposeImageClipTest` |
| `painter(LayoutInfo, LayoutCoordinates)` | `LayoutInfo.getModifierInfo()` + `painterElementType` `InspectorInfo` (`@ComposeInternalsWorkaround`) | Read `Painter.intrinsicSize` for `ImageCandidates` without inspecting custom modifiers | `LayoutNodeBridgeTest`, `ImageCandidatesTest` |
| `interopView(LayoutInfo)` | `InteroperableComposeUiNode.getInteropView()` (`@InternalComposeUiApi`) | Traverse `AndroidView` subtrees embedded inside Compose | `LayoutNodeBridgeTest`, `NodeOriginTest` |

## Remaining trade-offs

1.  **Lambda `Modifier.graphicsLayer { ... }` and `placeWithLayer` (`LazyColumn`
    items).** Neither exposes its evaluated `clip` or `compositingStrategy`
    without private-field reflection or re-running user lambdas (which could
    have side effects or read changing state); the evaluated `alpha` is
    reachable only from Compose 1.13, as the internal `NodeCoordinator.alpha`.
    As a result:
    *   `Image(Modifier.graphicsLayer { clip = true; shape = CircleShape })` is
        not masked by its block clip ([Limitations][block-layer-image]).
    *   `LazyColumn` and `LazyRow` item contents are verified normally. On
        Compose 1.13 and later their node-level `opacity` is read too; before,
        only that style check is marked `UNOBSERVABLE`.
    *   Descendants that visually overflow outside an unknown layer's bounds are
        reported `UNVERIFIED` rather than guessed. In a Compose-to-Compose
        comparison only, the block of `Modifier.graphicsLayer { ... }` is run
        again on a recording scope, read from its element's explicit
        inspectable values, and decides the layer, marked as recomputed
        ([Visibility capture][layer-clipping]).
2.  **Custom modifiers that both measure and draw.** A custom modifier node that
    implements both `DrawModifierNode` and `LayoutModifierNode` without text
    semantics is treated as an image node, matching how a custom `ImageView`
    drawable is treated on View.
3.  **Compose version coupling.** Because `LayoutNodeBridge` compiles directly
    against Compose `internal` declarations, upgrading Compose to a version that
    renames one of those members fails loudly at compile time (when built from
    source) or produces an explicit `UnverifiedAspect` via
    `ComposeBridgeLinkageException` (when used as a prebuilt binary). It never
    silently produces a false `MATCHED` verdict.

[block-layer-image]: limitation.md#the-block-form-of-graphicslayer-on-an-image
[layer-clipping]: visibility_capture.md#compose-offscreen-layer-clipping
[own-clip]: image_capture.md#the-images-own-clip
[text-fields]: text_capture.md#compose-text-fields
