# Image capture

How the capture observes images, and the experiments behind it. The diff of
images is described in [Diff](diff.md#images).

## What an image is

An image aspect (`ImageAspect`) is what one image drew: the ink box of its own
pixels in window pixels, and the fingerprint of those pixels
(`ImageFingerprint`). "Own" means without what is drawn under the image, such as
the background of a button, so that the same icon on two different backgrounds
is the same image. The capture never decides what an image is from a class name,
a resource name, or a role ([overview.md R4], [P2]): a component's API may name
a candidate, and the drawn pixels decide whether, where, and what was drawn
([P1]).

`ImageInk` turns the pixels of an image drawn alone into the aspect, for both
toolkits: the ink is every pixel with an alpha above zero inside the node's
visible part, the bounds are the box of that ink mapped to the window, and the
fingerprint is computed from the pixels in the box.

### Opacity

An image is drawn alone, without the alpha that its node and its ancestors
draw everything with, so the fingerprint is the same for an icon faded with
`View.setAlpha(0.38f)` or `Modifier.alpha(0.38f)` and for the icon not faded.
`ImageAspect.opacity` records that alpha: the opacity of the image's node
(`ViewNode.opacity`, `ComposeNode.opacity`), read as for a text, with the same
rule when it cannot be read: before Compose 1.13, a Compose layer configured by
a block, placed by a parent layout, or placed by a lazy list leaves it `null`;
from Compose 1.13 the alpha of every layer is read (see
[Text capture: Opacity](text_capture.md#opacity)). The diff then compares it
as style (see [diff: Opacity](diff.md#opacity)). An alpha that the image draws
with itself, such as the alpha of its tint, is part of its own pixels and of
the fingerprint, not of the opacity. A drawable has no opacity: it never makes
a finding.

### Turned and mirrored images

An image is drawn alone in its node's local pixels, but the screen shows it
through the transforms of the node and its ancestors. When those turn it by a
multiple of 90 degrees or mirror it (a negative scale), the pixel grid stays a
grid, and only the order of the pixels changes: `PxAxisTransform` reorders the
local pixels as they are shown before `ImageInk` makes the aspect, so the box
and the fingerprint are those of the image on the screen. An icon that a View
turns with `android:rotation="90"` matches the icon that Compose turns with
`Modifier.rotate(90f)` or `graphicsLayer(rotationZ = 90f)`, and it does not
match the icon drawn upright (`ImageEndToEndTest`).

The map of a View is read from the View matrices
(`ViewToWindow.axisTransform`); `Matrix.setRotate` gives exact zeros for
multiples of 90 degrees, so its values are compared exactly. The map of a
Compose node is read from where its corners are shown (`localToWindow`).
Compose computes a layer's matrix with `sin` and `cos` in floats, and `cos` of
90 degrees is -4.4e-8, not 0: `Icon(Modifier.rotate(90f))` at the window's
origin leaned by 2e-6 pixels and was unverified. A component smaller than
1e-5 times the largest is read as zero; it moves no pixel by more than 1e-5
times the node's size, and hides no turn above 0.0006 degrees. A turn by
another angle, a skew, or a perspective cannot be described by an axis-aligned
box: the image is unverified.

## View images

`ViewImageCapture` captures the images of each visible View. `ViewCapture` and
`ScreenCapture` call it for every View, after its text and hint.

### Candidates

A View's public API names the drawables that it may draw:

*   `ImageView.getDrawable()`;
*   the compound drawables of a `TextView`, which include the icon of a
    `MaterialButton` (the button sets its icon as a compound drawable), except
    a choice indicator (see [Choice indicators](#choice-indicators));
*   the drawables that a library adapter names
    (`ViewCaptureAdapter.imageCandidates`), such as the icons of a Material
    `Chip`, which the chip draws from its background drawable (see
    [Material capture](material_capture.md#chip-icons)).

Selecting `ImageView` and `TextView` is a contract, as for text: these are the
classes that define the getters. A candidate is only a reference. A chip icon
that is hidden, the checked icon of a chip that is not checked, or a compound
drawable outside the visible part draws nothing and gives no image.

### Differential drawing

Unlike Compose, where an image node can be drawn in isolation, a `View` draws
its background, compound drawables, foreground, and content onto a single
`Canvas` inside `View.draw(Canvas)`, using standard Porter-Duff `SRC_OVER`
blending. To isolate one candidate drawable's own pixels from whatever the View
draws behind or around it, `ViewImageCapture.observe()` draws the View alone, in
software, into a bitmap the size of the View, as it is, and then three times for
each candidate, with a `SRC_IN` color filter that replaces the drawable's RGB
while keeping the alpha `a` of each pixel on the drawables that draw for it (see
[Restoring the View](#restoring-the-view)):

1.  transparent, which leaves what is under the image (`B`), as an alpha of 0
    would;
2.  white;
3.  black.

A drawable drawn with alpha `a` over `B` gives `a * white + (1 - a) * B` and
`(1 - a) * B`, so the two filtered renderings differ by `a` times white: their
difference is the image's own alpha in each pixel, and the rendering as it is
minus the black one is the image's own color, premultiplied by that alpha. The
image is separated from the View's background and from anything else under it,
as the Compose capture draws an image node alone.

Only the pixels that the hidden rendering changes belong to the image.
Some drawables draw more under a color filter: a `GradientDrawable` without a
fill color fills its shape with the filter's color, which would make the hole
of a ring part of the image. A pixel that hiding the drawable leaves as it is
shows nothing of the drawable, so an icon drawn in exactly the color under it
has no ink there. In the other pixels, the hidden rendering checks the
model: the black rendering must be `(1 - a)` times it, in its alpha too, and
the image's own color must lie between 0 and `a`, within 2 levels for the
rounding of each rendering. The colors of faint edge pixels are recovered from
8-bit renderings, so the same image over two backgrounds can differ by one
fingerprint level.

After all candidates are restored, the View is drawn once more, and the result
must equal the first rendering pixel for pixel.

### When an image is unverified

Instead of guessing ([overview.md R2]), the capture reports an
`UnverifiedAspect` at the View's visible bounds when:

*   the View drawn again after the candidates were restored differs from the
    first rendering (for example a drawable that animates);
*   a drawable that draws for the candidate cannot be changed and restored
    exactly (see [Restoring the View](#restoring-the-view)) and cannot be hidden
    by its alpha either, or the renderings
    do not fit the model above (for example a drawable that ignores color
    filters);
*   a vector drawable shows a rendering made for another size (see below);
*   the View or an ancestor turns it by an angle that is not a multiple of 90
    degrees, skews it, or applies a perspective, since the aspect describes an
    axis-aligned box (see
    [Turned and mirrored images](#turned-and-mirrored-images));
*   the drawable of an `ImageView` draws nothing: a View that exists to show an
    image and shows nothing usually has an image that did not load, for example
    a transparent placeholder under Robolectric. An `ImageView` without a
    drawable is not reported, since layouts use it as a spacer or a divider.
    Nothing is reported either when the drawable draws only where ancestors
    clip the View away (the last row of a list cut by the window's edge to a
    sliver above its centered icon): the image is not shown, which is not an
    image that did not load.

When the renderings do not fit the model (`image does not draw as its color
filters predict`, including the vector icon below), or the image cannot be
recolored and hiding it by its alpha changed the View (see
[Restoring the View](#restoring-the-view)), the image did draw: hiding
it changed pixels. Only its own pixels are unknown, so the aspect is marked
`unobservable` (JSON `"unobservable": true`), and the diff checks that the other
screen draws an image or a drawable there instead of reporting the node as
unverified (see [diff.md](diff.md#unobserved-nodes)). Its pixels are listed as
unobservable, a style dimension; an image lost on the other screen is still
missing.

**A vector icon that reuses another size's rendering.** A `VectorDrawable`
draws from a cached rendering. Drawables inflated from one resource share their
state, and a drawable whose state was copied from a shared one can draw the
rendering that another drawable of the same resource made at another size,
resampled, with softer edges. Under the capture's color filters it does not
draw that rendering pixel for pixel: in the case measured, a filter chip's 18 dp
checked icon drawn after an `ImageButton` had drawn the same star resource at
24 dp, the edge pixels of the filtered renderings differed from the rendering
as it is by up to 12 levels, and the image's own color came out darker than the
image itself. The model check rejects it, so the image's pixels are
unobservable: what the screen shows is a resampled copy that the capture cannot
separate from the filtered renderings. No public API makes the drawable draw
the same way under a filter without first changing what it draws (a new tint or
`mutate()` makes it render again, at its own size, so the screen would no
longer show what it showed), so the capture does not try. It happens only when
the same vector resource is drawn at two sizes in one process, the smaller
after the larger, through drawables that share state: drawing the 18 dp star
first, drawing the 24 dp star from a copy made with `mutate()` (as `ImageView`
tinting does), or drawing another icon at 24 dp did not cause it. In an
experiment that captured 40 screens one after the other in one process (icon
buttons, toolbars, tabs, chips, toggles, and common widgets, at three
densities), it happened in one screen, and only when an earlier screen had drawn
the same star at 24 dp. `MaterialImageCaptureTest` reproduces it.

### Choice indicators

A checkable `TextView` can show its toggle state with a compound drawable
instead of a button drawable: for example, `CheckedTextView` folder rows
with `android:checkMark="@null"` and
`android:drawableRight="?android:attr/listChoiceIndicatorMultiple"`. That
drawable is the toggle's glyph, as a `CheckBox`'s button drawable is, and a
Compose `Checkbox` draws it as a drawable, so it is captured as a drawable, not
an image, and pairs the checkbox's drawing. A compound drawable is a choice
indicator when the View is checkable, as its accessibility node says
(`isCheckable`), and a copy of the drawable (from its constant state; the
drawable itself is not changed) draws other pixels with `state_checked` than
without it, the rest of the View's drawable state kept. An icon of a checkable
row that looks the same either way stays an image. The check mark drawable of a
`CheckedTextView` (`getCheckMarkDrawable`) is a drawable too. The toggle state
itself is compared from the accessibility node, as for any toggle (see
[diff.md](diff.md#toggle-state)).

### Drawing declared by the seam

Some framework widgets draw a visible element themselves, with a public setter
but no getter: an `ExpandableListView` draws each group row's expand or collapse
indicator in `dispatchDraw`, at the bounds given to `setIndicatorBounds`, from
the drawable given to `setGroupIndicator`. The general capture cannot see it,
and reading the framework's fields would break [overview.md R4]. The app knows
what it set, so its seam declares it with an adapter
(`VerifierSeam.adapters`): `ExpandableListIndicatorAdapter` takes the same
horizontal range the app passes to `setIndicatorBounds` and captures, on each
group row's node, an image whose pixels are unobservable (see
[When an image is unverified](#when-an-image-is-unverified)). The diff then
checks that the other screen draws an image that overlaps it, without
comparing the pixels, so a migration that drops the chevron is caught
and one that draws it as an icon matches. A declaration is part of the seam,
applies only to Views of its type (a Compose screen has no such Views), and is
listed in the report through the aspect's reason.

### What is not captured

*   Backgrounds, foregrounds, and the other drawables that a View names, such
    as the button drawable of a `CheckBox` or the thumb icon of a
    `MaterialSwitch`, are not images: backgrounds and toggle glyphs are out of
    scope for migrations (see [overview.md Verification Scope]). They are
    captured as drawables, which only pair images of the other screen in a
    migration (see [Drawable tier](#drawable-tier)), and pair and decide
    against each other in a Compose-to-Compose comparison (see
    [diff.md: Drawables](diff.md#drawables)).
*   An icon that a View draws itself in `onDraw`, rather than through a
    drawable that a getter returns, has no candidate in either tier (see
    [Limitations](limitation.md#icons-drawn-without-a-drawable)).
*   A clip by an ancestor: the image's ink box is cut by the visible part of
    the View, and the pixels are the drawable's. The View's own clip is part
    of the image; see [The image's own clip](#the-images-own-clip).

### Source

Nothing above says which resource or URL an image came from: an `ImageView`
keeps the id of `setImageResource` private, and the drawable does not know it.
So that a report can still name the image, an adapter may name its source
(`ViewCaptureAdapter.imageSource`) from a library's public API, for example
what an image library was asked to load. The first adapter that returns one
names it in `ImageAspect.source`; otherwise it is `null`. The source is
report-only (see [Diff](diff.md#images)): the pixels alone decide whether,
where, and what was drawn.

### Restoring the View

The capture leaves the app's Views and drawables as they were. It changes only
color filters, through the public setters, and sets each back to the value its
getter returned. That restores a drawable only if its getter returns what its
setter was given, which is not the case for every drawable:

*   A container passes a filter to the drawables it holds and does not report
    it back: `ImageView.setColorFilter` on a `StateListDrawable` or a
    `LevelListDrawable` sets the filter of the current drawable, while the
    container's `getColorFilter()` returns `null`; a `LayerDrawable` sets the
    filter of every layer. Setting `null` back would clear the filter of the
    drawable that draws, and the app would draw it without its tint from then
    on. So the capture changes the drawables that draw instead: the current
    drawable of a container (`Drawable.getCurrent`), every layer of a
    `LayerDrawable`, and the drawable that a `DrawableWrapper` wraps, down to
    the drawables that draw themselves.
*   A drawable whose getter is not overridden returns `null` whatever filter it
    has. Before changing a drawable, the capture sets a filter on a new copy of
    it (`getConstantState().newDrawable().mutate()`, which shares nothing that
    the check changes) and checks that the getter returns it. A drawable that
    fails, or that has no constant state (for example the
    `CircularProgressDrawable` of a `SwipeRefreshLayout` spinner), is not
    recolored; see below.

The alpha is not changed for recoloring: some getters do not return what the
setter was given (a `LayerDrawable` returns the alpha of its first layer). A
transparent `SRC_IN` filter hides the drawable as an alpha of 0 would.

An image whose drawables cannot be cloned and recolored through
`ConstantState` is never mutated. Instead, the capture draws each underlying
drawable onto an offscreen bitmap at its current bounds without calling any
setter (`observeWithoutRecolor`): if any part draws non-transparent ink (and an
`ImageView` does not have `imageAlpha == 0`), the image draws and only its
pixels are unknown, so the aspect is unverified with `image draws but cannot be
recolored through its public API` and marked `unobservable`, as when the
renderings do not fit the model; otherwise it draws nothing. The View drawn
once more must still equal the first rendering.

A drawable whose state is shared with other drawables (such as two drawables
loaded from one resource without `mutate()`) changes them too while it is
drawn, but only the candidate's View is drawn, and the shared values are set
back before anything else. `ViewImageRestoreTest` checks the image idioms (an
`ImageView` with a color filter, a tint list, or both, over a
`StateListDrawable`, a `LevelListDrawable`, a `LayerDrawable`, a
`VectorDrawable`, and a `BitmapDrawable`): the screen draws the same pixels
after the capture, every drawable that draws keeps its filter and alpha, and
the image is captured.

### Cost

Each candidate costs three renderings of its View, and each View with
candidates two more. Measured under Robolectric at xhdpi: 1.5 to 2.5 ms for an
`ImageView`, a compound drawable, or a `MaterialButton` icon, and 6 to 13 ms
for each icon of a `Chip`. Only the legacy screen usually has Views with
candidates, and it is captured once ([overview.md R5]).

## Compose images

`ComposeImageCapture` captures the images of each visible Compose node.
`ScreenCapture` calls it for every Compose node, after its text.

### Image nodes

An image node is a modifier node that both draws and decides the size of its
content, the counterpart of a View drawable with an intrinsic size. `Image`,
`Icon`, `Modifier.paint`, and Coil's `AsyncImage` draw with such a node;
`Modifier.background`, `border`, `drawBehind`, `Canvas`, and the Material 3
toggles (`Checkbox`, `RadioButton`, `Switch`) only draw. Text nodes also draw
and measure, and are left out through the text semantics that every text
composable sets: a text layout result, or editable text. A `TextFieldState`
field paints its text with a node that draws and measures below the node that
holds its semantics; the text capture finds that node from the field's layout
(see [Text capture](text_capture.md#compose-text-fields)), and the image
capture leaves it out too, whether the field is empty or not.

No API lists a node's modifier nodes, so `LayoutNodeBridge.drawNodes` reads
them from Compose's internal node chain, with the kinds that Compose dispatches
drawing and measuring with. A modifier written with the older `Modifier`
element API is wrapped in a node that implements every interface, so the kinds,
not the interfaces, tell what it does. This depends on how Compose works inside,
so it is marked `@ComposeInternalsWorkaround`, and `ComposeImageCaptureTest`
checks against pixels that images, backgrounds, `Canvas`, text, and the toggles
are told apart (see
[Compose internals bridge](compose_internals_bridge.md) for the experiments that
ruled out `SemanticsNode`-only and full-screen pixel alternatives).

### Own drawing

The node's public `DrawModifierNode.draw` runs on a bitmap the size of the area
it draws in, with a draw scope whose `drawContent()` draws nothing: the image is
drawn without the backgrounds of earlier modifiers and without children, as the
View capture separates a drawable from what is under it. Content scale,
alignment, tint, and alpha are applied by the node's own code. `ImageInk` makes
the aspect, cut to the node's visible part, which includes the clips of its
ancestors.

An image node is reported as an `UnverifiedAspect` when its visibility is
uncertain (see [Visibility capture](visibility_capture.md)), when it is turned
by an angle that is not a multiple of 90 degrees or skewed (see
[Turned and mirrored images](#turned-and-mirrored-images)), when its drawing
fails outside the real draw pass, and when
it draws nothing. The last is how an image that did not load shows: Coil's
`AsyncImage` draws nothing while it loads or after it fails, unless it has a
placeholder or an error image, which is captured as it is drawn.

The drawing is then masked by the node's own clip; see
[The image's own clip](#the-images-own-clip). Not part of the image: a clip
that an ancestor sets, and what a node draws outside its area, for example a
painter scaled with `ContentScale.None` larger than the node without a clip.

### Source

`painterResource` keeps no resource id: its painter holds only the vector or
the bitmap. As on View, an adapter may name the image's source instead
(`ComposeCaptureAdapter.imageSource`). It reads the inspectable values of the
modifier element that created the image node, found with the public
`LayoutInfo.getModifierInfo` as the last element laid out in the node's
coordinates, for example the request of an image library's composable. An
adapter for a library with both toolkits implements both adapter interfaces
and is passed once to `ScreenCapture.capture`. The first adapter that returns a
source names it; otherwise it is `null`.

### Coil

Coil is a first-class case: `ComposeImageCaptureTest` loads a bitmap through an
`ImageLoader` with Coil's `FakeImageLoaderEngine` and checks that `AsyncImage`
gives the same image as `Image` with the same bitmap; an `AsyncImage` that does
not load is unverified, and its error image is captured. Tests give the loader
`Dispatchers.Unconfined`, so that the image is loaded before the screen
settles.

`CoilAdapter` (package `capture.coil`, the only part that depends on Coil) names
the source of what Coil loads, on both toolkits: on View from the request of
`CoilUtils.result(imageView)` for the `ImageView`'s drawable, and on Compose
from the `ImageRequest` that `AsyncImage` lists among its element's inspectable
values, or from the `AsyncImagePainter` of `rememberAsyncImagePainter`, whose
input holds the request. The request's data is named by its type and scheme:

*   A string or a `Uri` (Android's or Coil's) whose scheme is `http` or
    `https` is a URL, named `url:<url>`.
*   A string or a `Uri` with another scheme, such as `file:`, `content:`, or
    `android.resource:`, is named `uri:<uri>`.
*   A string without a scheme that is an absolute path, and a `File`, are
    named `file:<path>`.
*   A resource id is named `@<type>/<entry name>`, such as
    `@drawable/ic_star`.

Anything else, such as a string without a scheme that is not an absolute
path, or a bitmap, gives no source. The source is what was requested, also
while Coil draws a placeholder or an error image. `CoilAdapterTest` checks a
URL, a `Uri`, a `File`, and a resource id on both toolkits.

### Glide

Glide needs no change to the capture. On View it sets a `BitmapDrawable` or
the resource's drawable on the `ImageView`, which the View capture draws as any
drawable. `GlideImage` (Glide's Compose integration) draws with foundation's
`Image` and a painter, a standard image node; while it loads it draws its
placeholder, and with none it draws nothing and is unverified, as `AsyncImage`
is. An experiment compared the two toolkits on resources, files, URIs, URLs,
bitmaps, transformations, placeholders, and error images: the fingerprints
were equal or one level apart, within the tolerance. The one-level cases are
real differences of Glide between the toolkits: for an `ImageView` with
`FIT_CENTER` Glide fits the image to the View, scaling a bitmap up, while
`GlideImage` with `ContentScale.Fit` never scales up and leaves the scaling to
`Image`. A migration that needs the same pixels passes
`requestBuilderTransform = { it.fitCenter() }`.

**Timing.** Glide decodes on its own threads, which the settle cannot see, so a
load slower than the settle is captured as its placeholder. A seam waits for it
with `GlideIdling` in `awaitIdle()`
([Test kit: Images loaded by Glide](test_kit.md#images-loaded-by-glide)).

**Source.** Neither toolkit exposes what Glide was asked to load: Glide's
`Request` has no getter for its model, and the painter of `GlideImage` is
internal. `GlideAdapter` (package `capture.glide`) records what each load
delivered through a global `RequestListener`, which the test setup registers
with `GlideBuilder.addGlobalRequestListener`, and names:

*   on View, the drawable of an `ImageView` by the model of the load that
    delivered that drawable, otherwise by the last load whose `ViewTarget` is
    the View, while that load's request is not cleared (an error image, or a
    resource that a transition wraps);
*   on Compose, the drawable that `GlideImage` puts in its image node's
    semantics, a `State` of a `Drawable`, matched by identity with what a load
    delivered. `ComposeImageCapture` passes the values of the node's own
    semantics properties to the adapters for this
    (`ComposeCaptureAdapter.imageSource(values, semanticsValues)`), read by
    type, not by key. Matching the painter's pixels instead was ambiguous: two
    loads with the same pixels, or a bitmap drawn like an earlier load, got
    the wrong name.

Models are named as for Coil; a bitmap has no source. Unlike Coil, there is no
source while a load is in progress, since Glide calls the listener only when a
load ends, and in Compose none for an error image. A request that sets its
listeners with `RequestBuilder.listener` replaces the global listener, and its
images have no source; `RequestBuilder.addListener` keeps it. If Glide stops
setting the semantics value, the Compose source is `null`, never a wrong name.
`GlideAdapterTest` checks each case on both toolkits.

### Cost

Each image node costs one drawing of the node alone, the size of its area:
0.3 to 1 ms per node under Robolectric at xhdpi. The other draw nodes are drawn
for the [drawable tier](#drawable-tier), which has its own cost.

## The image's own clip

An image is the node's own drawing after the node's own clip, on both sides.
A Material `ShapeableImageView` masks its drawable in `onDraw` with an
anti-aliased path; a plain `ImageView` with `setClipToOutline` and a Compose
`Image(Modifier.clip(CircleShape))` are clipped by the renderer, which the
capture of their own pixels does not see. Without the clip, equivalent avatars
(a `ShapeableImageView` circle against `Image(Modifier.clip(CircleShape))`)
differed by 15 fingerprint levels in the corner cells at every size and
density, and 10 of 230 app screens surveyed had such a pair. So both captures
apply the clip themselves, the same way (`ClipMask`): the alpha of each own
pixel is multiplied by the anti-aliased coverage of the clip's path in that
pixel, which is what the renderers draw for a round-rect outline and what the
Material mask draws.

*   **Compose.** The clips are the `Modifier.graphicsLayer(...)` elements with
    `clip = true` among the node's own modifiers before the paint node
    (`Modifier.clip` and `clipToBounds` are built on it), read from the
    element's inspectable values as the compositing values are
    (`LayoutNodeBridge.ownClips`, a workaround checked by
    `ComposeImageClipTest`). Each clip's outline is built for the clip's own
    size and placed where the clip lies relative to the paint node, so
    `Modifier.clip(CircleShape).padding(4.dp)` cuts the corners of the padded
    image. A rectangle that covers the whole drawing changes nothing, which is
    why the `clipToBounds` of every `Image` costs nothing. A clip that is
    rotated or scaled relative to the paint node makes the image unverified.
*   **View.** When `View.getClipToOutline` is set and the outline provider
    gives a rectangle or a round rectangle (`Outline.getRect`, `getRadius`),
    the mask is applied to the own pixels of the View's images and drawables.
    A path outline cannot be read through the public API, and the images are
    unverified ("image is clipped by an outline that cannot be read"); an empty
    outline clips nothing. A `ShapeableImageView` sets no `clipToOutline`; its
    mask is in the software drawing already, and the capture applies nothing.
*   **Not part of the image.** A clip on an ancestor (`Box(Modifier.clip(...))
    { Image(...) }`, a `CardView` around an `ImageView`): the renderer does
    clip the image, but it is not the image's own clip, and the capture does
    not know which ancestors' clips the other toolkit would express on the
    image. The visible part still cuts the ink box. A migration therefore has
    to clip the image, not its container, when the View clips the image; see
    [Limitations](limitation.md#a-clip-on-an-ancestor-of-an-image). The block
    form `Modifier.graphicsLayer { clip = true; shape = ... }` is not read
    either; see
    [Limitations](limitation.md#a-clip-set-by-a-graphicslayer-block).

**Measured.** `ShapeableImageView` against `Image(Modifier.clip(...))` with
photo-like, flat, scaled, and vector contents, as a circle, rounded 8 dp and
16 dp, and cut 8 dp corners, at 24, 40, 56, and 96 dp and one pixel more, at
mdpi, xhdpi, and xxhdpi: 366 equivalent pairs differ by 0 levels in 306 and by
1 level in 60, never by 2, with at most 10 of the 144 values at 1 level. The
same screen captured twice differs by 0, the same image one pixel away by
0 or 1. The screenshots of the two screens agree within 1 level in the same
pairs. A plain `ImageView` with `clipToOutline` against the clipped `Image`
differs by up to 15 levels before the View mask and by 0 in all 33 pairs after
it. The only equivalent-looking pairs above 1 level are a 16 dp radius on a
24 dp image, where Material draws overlapping arcs and Compose clamps the radii:
the screenshots differ by 4 to 6 levels too, so the report is right. A
`ShapeableImageView` with a stroke is unverified before and after: the stroke's
anti-aliased edge over the drawable breaks the color-filter model.

## Drawable tier

A screen may draw an image as something that is not an image on the other
screen: an icon set as a View's background against `Modifier.paint`, an
`ImageView` against a `Canvas` that draws the same icon, or a custom
`CheckBox` button against an `Icon` in a toggleable row. Images alone would
report such an image as missing on one screen and unexpected on the other,
although the pixels are the same.

So both captures also report the other drawing they can observe alone as
drawables (`DrawableAspect`): the same ink box and fingerprint as an image,
made by `ImageInk` the same way. A drawable never makes a finding of its own;
the diff uses it only to pair an image that no image of the other screen pairs
with (see [Diff](diff.md#drawables)). Backgrounds and toggle glyphs therefore
stay out of scope ([overview.md Verification Scope]).

*   **View background.** The background of every View, `ViewGroup`s
    included (`View.getBackground()`), is drawn alone, as a Compose node's
    drawing is: the drawable's own `draw` runs on a transparent bitmap the size
    of the View, so its pixels are its own and nothing is under it or drawn over
    it. A View draws its background at its top left corner with the bounds
    `(0, 0, width, height)`, which it sets before drawing; a background with
    other bounds has not been drawn since the View changed size and is left
    out. The drawable is drawn twice and must give the same pixels, which
    leaves out one that animates. No View is drawn and no setter is called, so
    a Compose host among the View's children is not touched.
*   **Other View drawables.** `View.getForeground()`,
    `CompoundButton.getButtonDrawable()`, the thumb and track of a `Switch`,
    the drawable that a `ProgressBar` shows, the thumb of an `AbsSeekBar`, and
    the drawables that an adapter names
    (`ViewCaptureAdapter.drawableCandidates`, such as the thumb, thumb icon,
    track, and track decoration of a `MaterialSwitch`). Where these are drawn
    depends on the View's own drawing code (padding, scroll, gravity), so they
    are observed by the same differential drawing as images, and only for a
    View that is not a `ViewGroup`: drawing a `ViewGroup` draws its children,
    and a child that hosts Compose lays out its content when it is drawn, which
    would change the screen during its capture.

A drawable that is also an image candidate is an image only.

*   **Compose.** Every draw node that does not measure (`background`,
    `border`, `drawBehind`, `Canvas`, and the drawing of the Material 3
    toggles), drawn alone as an image node is, on text nodes too. The node that
    paints a text field's text is left out.

A drawable that draws nothing, that does not take the alpha or the color
filters, or whose node's visibility is uncertain, is left out rather than
reported as unverified: it can only pair an image, and an unpaired image is
reported anyway. If a View does not draw the same pixels after its candidates
are restored as it drew before, its images are unverified, as in the image tier,
and its drawables are left out: a View with only drawables reports nothing.

Both tiers are captured eagerly on both screens. The legacy screen is captured
once and never again, so its drawables cannot wait until the migrated screen
shows which images need them, and capturing them only on demand on one side
would make the two captures depend on each other.

### Cost

Measured under Robolectric over 40 scenes (common screens with buttons, a card,
chips, a list row, toggles, a divider, a progress indicator, a slider, toolbars,
tabs, and text fields), the median time per scene of the image capture with
both tiers:

| Density | View  | Compose |
| :------ | :---- | :------ |
| mdpi    | 7 ms  | 5 ms    |
| xhdpi   | 24 ms | 15 ms   |
| xxhdpi  | 55 ms | 33 ms   |

Without the drawable tier, the median was 0.13 ms for View images and 0.36 ms
for Compose image nodes at xhdpi. A drawable is drawn on a bitmap the size of
its View or node, and its fingerprint reads every pixel of its ink box, so a
background that fills the window dominates the cost on both sides.

What the tier changes in the diff of the same scenes is in
[Diff](diff.md#drawables).

## Candidate resources

When no adapter names an image, the caller may list resource ids of drawables
(`ScreenCapture.capture(imageCandidates = listOf(R.drawable.ic_star, ...))`,
also taken by `TextProbe.capture`). `ImageCandidates` then names the image after
the listed resources that draw the same, as `matches @drawable/ic_star`. The
name says what the image looks like, not what it was loaded from: an icon drawn
from code that looks like a listed resource gets its name. The app's resources
are never enumerated, and the source stays report-only.

Each candidate is loaded once with the activity's theme and mutated before it
is drawn, so that drawing it at another size never changes the state that the
app's own drawables share with it (see *A vector icon that reuses another
size's rendering* above for why that matters). It is drawn at its intrinsic size
to find its ink box, and again so that its ink is as wide as the image's ink
when the two ink boxes have the same aspect ratio (within 15%); the fingerprint
of its ink is then compared with the image's. The policy, from an experiment
over 289 drawables (27 test icons and the AppCompat, Material, and framework
drawables of the test app) on both toolkits:

1.  Only candidates whose intrinsic size is that of the image's drawable (View,
    `Drawable.intrinsicWidth`) or painter (Compose, `Painter.intrinsicSize` of
    the element's inspectable `Painter`) are compared, within a pixel, so that
    a 48 dp copy of a 24 dp icon is not named.
2.  A candidate matches when no channel of any cell differs by more than 3
    levels. At 2, a curved icon was missed: its drawing differed by 3 alpha
    levels in one edge cell from both renderings on screen. The nearest
    different icon was always at least 7 levels away.
3.  If none matches, and the image has a shape (some cell is not opaque) and a
    single color, as a tinted icon has, a candidate matches when no cell's
    alpha differs by more than 3 levels, and the source ends with `(tinted)`,
    as in `matches @drawable/ic_star (tinted)`. Alpha alone is not used for
    other images: every opaque rectangle would match every photo.

Several matches, such as an alias and its target, are listed nearest first and
then by name, joined by `|`, at most four and then `|…+N`. In the experiment
every ambiguous name included the right one, and no image got only a wrong
name. `ImageCandidatesTest` checks a match, no match, several matches, the
intrinsic size, and a tint, on both toolkits.

**Cost.** Loading and drawing a candidate costs about 3 ms; each new ink size
draws each candidate of the same aspect ratio once more, and renderings are
kept per size. List only the resources the screen may show.

## Experiment: the image's own pixels

### Research question

The planned mechanism hides the candidate (alpha 0) and takes the pixels that
change. Its box is the image's ink, but the pixels inside it mix the image
with what is under it. Do those pixels give the same fingerprint as the
Compose image, which is drawn alone, and if not, does the differential drawing
with two color filters?

### Design

Equivalent View and Compose scenes drew the same vector icon, in red, at mdpi,
xhdpi, and xxhdpi: in an `ImageView` and an `Icon`, over a blue background with
padding, as a `MaterialButton` icon against a Material 3 `Button` icon, and as
a `Chip` icon against an `AssistChip` icon. Each View image was taken both
ways, and compared with the Compose image drawn alone; the box was also
compared with the red pixels of a hardware rendering.

### Results

| Scene                   | Hidden, pixels as drawn | Two color filters |
| :---------------------- | :---------------------- | :---------------- |
| Plain `ImageView`       | 0                       | 0                 |
| Over a blue background  | 2 to 5                  | 0                 |
| `MaterialButton` icon   | 3 to 7                  | 0                 |
| `Chip` icon             | 3 to 7                  | 0                 |

The values are the largest difference in fingerprint levels from the Compose
image, over the three densities. The boxes were identical both ways, and
within one pixel of the red hardware ink (the red threshold leaves out the
faintest edge pixels). The model check of the filters (black against `(1 - a)`
times hidden) was off by at most one level.

### Decision

The capture uses the two color filters, with the hidden rendering as the check
of the model. Hiding alone would report a `MaterialButton` icon and a Material
3 `Button` icon as different images.

[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[overview.md R4]: ../overview.md#r4-no-reflection-avoid-case-by-case-hacks
[overview.md R5]: ../overview.md#r5-the-compose-side-is-the-performance-budget
[overview.md Verification Scope]: ../overview.md#verification-scope
[P1]: ../overview.md#design-principles
[P2]: ../overview.md#design-principles
