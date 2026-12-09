# Configuration

One configuration file can set every option of the verifier: the tolerances and
modes of the diff (below), and the options of the capture and diff tests, which
are otherwise system properties named `ui_verification.<name>` (see
[Run options](#run-options)).
[`config/example.config`](../config/example.config) lists every option with its
default and how to use it; copy it, change what you need, and pass it with
`-Dui.verifier.config=/absolute/path/to/my.config`.

The tolerances of the diff can be configured. A configuration is an immutable
`DiffConfig`, passed to `Diff.diff`; the diff reads no global state. The
entry point that runs the diff loads it once with
`DiffConfig.load(System.getProperties())`.

## Keys

A tolerance is the largest of up to three terms, each a number followed by a
unit, joined by `or` in any order:

*   `px`: pixels (a number without a unit is in pixels);
*   `dp`: density-independent pixels, converted with the density of the
    captures (see [Capture conditions](diff.md#capture-conditions));
*   `%`: a share of the legacy element's size along the compared axis (its
    width for a horizontal position, its height for a vertical one, the font
    size for a font size).

| Key                          | Default      | Description                                                                                                       |
| :--------------------------- | :----------- | :---------------------------------------------------------------------------------------------------------------- |
| `position_tolerance`         | `2px or 1dp` | edges and baselines of text; edges of images                                                                      |
| `font_size_tolerance`        | `3px or 8%`  | font sizes                                                                                                        |
| `accessibility`              | `off`        | accessibility diff mode: `off`, `report`, or `strict` ([Accessibility](accessibility.md))                         |
| `test_selectors`             | `off`        | test selector diff mode: `off`, `report`, or `strict`                                                             |
| `test_selectors_uiautomator` | `false`      | require `testTagsAsResourceId = true` for Compose test tags (`true` or `false`)                                   |
| `test_selector_ids`          | (unset)      | file of the selector names to compare, one per line (`#` starts a comment); required by `test_selectors = strict` |
| `held`                       | `report`     | held screens of a gesture: `report` (or `off`, the same), or `strict` to decide ([Motion](regression_motion.md))  |
| `frames`                     | `report`     | frames sampled while a step moves: `off`, `report`, or `strict` to decide ([Motion](regression_motion.md))        |

The defaults are measured values; [Tolerances](diff.md#tolerances) gives the
reasons and the effective values per density, and so does the KDoc of each
`DiffConfig.DEFAULT_` constant.

Each term must be a finite number, at least 0, and each unit may be given
once. No value switches a check off: a negative term is rejected, not read as
"skip the check".

## Capture properties

The keys above configure the diff. The capture reads its own system
properties, `ui_verification.<name>`, listed in [Test kit](test_kit.md). Two
of them change what the capture runs:

| Property                                | Default | Description |
| :-------------------------------------- | :------ | :---------- |
| `ui_verification.real_view_animations`  | `false` | `true` runs legacy View animations in the View's draw, as a device does, so `View.onAnimationEnd` is called (a `SwipeRefreshLayout` refreshes); [View animations](test_kit.md#view-animations) |
| `ui_verification.gesture_probes`        | `false` | `true` adds probe traces: each target of the legacy traces also gets the tap or long press its step does not send, and the response, also "nothing happens", is compared and decides; [Gesture probes](trace_explorer.md#gesture-probes) |

`ui_verification.gesture_probes=true` makes the legacy capture write
`<profile>/probes.json`, which the migrated capture replays from its baseline
directory (`ui_verification.baseline_dir`, needed then also for seams with
hand-written traces only). It covers, among others, a reorder handle that
the migrated row's click area covers and a tooltip that answers a long press
on a button that the traces only click. It needs an unsharded capture. Off by
default, the captures are those without it, and a target's response to a
gesture other than its step's is not compared
([limitation](limitation.md#gestures-that-a-trace-does-not-send)). Capture both
apps with the same setting, and record it in the run configuration of a
measurement that depends on it.

`ui_verification.real_view_animations=true` needs API 33 or later, native
graphics, and Robolectric 4.17 or later. It turns on Robolectric's real draw
traversals with Robolectric's own system property
`robolectric.useRealDrawTraversals`, which
`ShadowView.areRealDrawTraversalsEnabled()` reads from Robolectric 4.17
(`shadows/framework/src/main/java/org/robolectric/shadows/ShadowView.java`).
An older Robolectric ignores that property; the capture then fails when the
first scenario closes and names the cause, rather than capture without it.
Off by default, the captures are those without the property
([limitation](limitation.md#callbacks-at-the-end-of-a-view-animation)).
Capture both apps with the same setting.

## Precedence

A diff value is resolved from the highest precedence to the lowest:

1.  Command-line arguments to `equivalence_matcher`: `--accessibility <mode>`,
    `--test-selectors <mode>`, `--held <mode>`, and `--frames <mode>` (plus
    `--hide-ungraded` for `hideUngraded`).
2.  The system property `ui.verifier.<key>`, for example
    `-Dui.verifier.position_tolerance="3px or 1dp"`.
3.  The configuration file named by the system property `ui.verifier.config`,
    for example `-Dui.verifier.config=/path/to/verifier.conf`.
4.  The default.

Run options (`ui_verification.<name>`) resolve from `-Dui_verification.<name>`,
then the configuration file, then any environment variable, then the seam's own
default (see [Run options](#run-options)).

## File format

```
# Tolerances of the grader.
position_tolerance = 3px or 1dp or 1%   # the largest of the three terms
font_size_tolerance = 3px or 8%
```

*   Each line is `key = value`.
*   Text after `#` is a comment.
*   Whitespace around keys and values is trimmed.
*   Blank lines are skipped.

## Run options

A key of the file that starts with `ui_verification.` is a run option: the full
name of the system property that the capture test, the diff test, or
`equivalence_matcher` reads, for example

```
ui_verification.autotraces = explore
ui_verification.output_dir = captures/legacy     # relative to this file
ui_verification.screenshots = true
ui_verification.hide_ungraded = true
```

`VerifierConfigFile.install` reads the file named by `ui.verifier.config`,
checks every key and value, and sets each run option as a system property,
unless that property is already set: a `-D` property on the command line wins
over the file. The capture test (`VerifierCaptureTest.capture`,
`VerifierCapture.capture`), the diff test (`VerifierDiffTest.compare`) and
`equivalence_matcher` (and its alias `file_diff`) install the file before they
read any option. Code that reads the
options itself (for example a subclass that overrides `outputDirectory()` with
`defaultOutputDirectory()` before the test method runs) calls
`VerifierConfigFile.install()` first.

The run options are listed in `VerifierConfigFile.RunKey` with their kind and
default, and in the example file with their documentation:

| Option | Default | What |
| :-- | :-- | :-- |
| `output_dir` | unset | directory the capture writes to |
| `baseline_dir` | unset | captures of the original app whose auto traces a capture replays |
| `autotraces` | `replay` | `explore` explores the original app and generates the traces |
| `explore_every_profile` | `false` | explore under every profile, not only the first |
| `explore_max_probes`, `explore_max_seconds` | `1500`, `1200` | exploration budget |
| `synthesis` | `depth` | `depth`, `edges`, or `paths` ([Trace synthesis](trace_synthesis.md)) |
| `max_traces`, `edge_top_up` | unset (80, 20) | trace budgets of the synthesis |
| `coverage_explore`, `check_suggested` | `false`, `true` | score hand-written traces by the depth policy |
| `profiles` | unset (all) | comma-separated display profiles |
| `screenshots` | `false` | take screenshots ([Screenshots](screenshots.md)) |
| `accessibility`, `test_selectors` | `false` | record what the diff keys of the same names compare |
| `frames`, `frames.interval_ms`, `frames.max`, `frames.infinite`, `frames.step_period_ms` | `false`, `48`, `20`, `true`, `0` | sample frames of moving steps ([Motion](regression_motion.md)) |
| `comparison` | unset | `compose-to-compose` asserts a Compose-to-Compose regression check ([Diff](diff.md#compose-to-compose-comparisons)) |
| `settle_duration_ms` | unset | fixed virtual-clock settle duration (ms) for continuous animations in `compose-to-compose` |
| `real_view_animations` | `false` | run legacy View animations in the View's draw ([View animations](test_kit.md#view-animations)) |
| `gesture_probes` | `false` | add the gesture probe traces ([Gesture probes](trace_explorer.md#gesture-probes)) |
| `strict` | `false` | ignore exclusion markers (captures and diff) |
| `legacy_dir`, `migrated_dir` | unset | the directories the diff test compares |
| `report_file` | unset | file the diff test writes the report to |
| `html_file` | unset | HTML page of the screenshots of both sides, written by the diff test |
| `hide_ungraded` | `false` | leave findings that decide neither behavior nor component out of the report |

(each prefixed with `ui_verification.` in the file and on the command line).

*   A value must be of the option's kind (`true`/`false`, a positive integer,
    one of the listed choices, comma-separated names, or a path); otherwise it
    is an error that names the key and the line.
*   An empty value (`ui_verification.baseline_dir =`) is the same as not
    setting the option.
*   A relative path, of a run option or of `test_selector_ids`, is resolved
    against the directory of the file, not the working directory of the test
    JVM (Gradle runs unit tests in the module directory).
*   `ui_verification.shard`, `ui_verification.parallel_run`, and
    `ui_verification.parallel_forks` cannot be set in a file: they belong to
    one test JVM or one Gradle invocation (the build script reads
    `parallel_forks` before any test runs). Give them with `-D`.
*   For `synthesis`, `max_traces`, and `edge_top_up`, a run option set in the
    file wins over its environment variable (`UI_VERIFICATION_SYNTHESIS`,
    `UI_VERIFICATION_MAX_TRACES`, `UI_VERIFICATION_EDGE_TOP_UP`), which wins
    over the value the seam sets in code (`traceSynthesis`, `maxAutoTraces`,
    `edgeTopUpTraces`). Setting `UI_VERIFICATION_HIDE_UNGRADED=1` (or `true`)
    turns `hide_ungraded` on regardless of the file.
*   The Gradle build of an app must forward both `-Dui.verifier.*` and
    `-Dui_verification.*` from the command line to the test JVM
    ([Test kit](test_kit.md)).

## Errors

A configuration that cannot be read as written is an error, never ignored:
an unknown key (a diff key, or a `ui_verification.` key that is not a run
option), a value that is not a tolerance as written above, a line without `=`,
an empty key, a key given twice in a file, or a file that cannot be read. The
exception names the key and where it came from. When an unknown key is close
to a known one, the message also suggests the known key, as a question. For
example, a file whose second line sets `position_tolerance_px` fails with
`Unknown key 'position_tolerance_px' in file verifier.conf, line 2; did you
mean 'position_tolerance'?`.

Every system property with the prefix `ui.verifier.` is read, so a property
for a key that does not exist is also an error.

## Report

The report records the configuration that the diff used
(`DiffReport.config`). `ReportText.summary` adds one line for each value
that is not the default, with the default and where the value came from:

```
config: position_tolerance 3px (not default: 2px or 1dp; from property ui.verifier.position_tolerance)
```

`ReportText.config` lists every value. A value set in code, rather than
loaded, is marked `from code`.
