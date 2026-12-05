# Gradle build

The oracle also builds with Gradle, so that projects that build with Gradle
can use it from a Maven repository. Bazel ignores the Gradle files, and the
Gradle build reads the sources in place from `java/` and `javatests/`.

## Requirements

*   Gradle 9.6 or later. No wrapper is checked in, since the repository has
    no binary files; use an installed `gradle`, or create a wrapper with
    `gradle wrapper --gradle-version 9.6.1`.
*   A JDK 17 to 21 to run Gradle. The JVM modules compile with a JDK 17
    toolchain, which Gradle finds or provisions.
*   The Android SDK with platform `android-37.2`, in `ANDROID_HOME` or in
    `sdk.dir` of `local.properties`.

## Modules

Each module only has a build file, in `gradle/modules/<module>/`. The group is
`com.google.uiverification` and the version is `0.1.0-SNAPSHOT`
(`gradle.properties`).

| Artifact          | Kind | Sources                                            |
| :---------------- | :--- | :------------------------------------------------- |
| `marker-skip`     | JVM  | `marker/Skip.kt`                                   |
| `marker-view`     | AAR  | `marker/ViewVerifierSkip.kt` (Android View, API 21) |
| `marker`          | AAR  | `marker/VerifierSkip.kt` (re-exports `marker-view`) |
| `core`            | JVM  | `aspect/`, `diff/`                                 |
| `seamlint-report` | JVM  | `seamlint/SeamLintReport.kt` (no compiler dep)     |
| `seamlint`        | JVM  | `seamlint/` without `SeamLintReport.kt`            |
| `capture`         | AAR  | `capture/` without `coil/` and `glide/`            |
| `capture-coil`    | AAR  | `capture/coil/`                                    |
| `capture-glide`   | AAR  | `capture/glide/`                                   |
| `testkit`         | AAR  | `testkit/` without `glide/`                        |
| `testkit-glide`   | AAR  | `testkit/glide/`                                   |

Production code of an app depends on `marker` (or `marker-view` for pure-View
modules at `minSdk 21` without Compose). Its Robolectric tests depend on
`testkit`, on `capture-coil` if the app uses Coil, and on `capture-glide` and
`testkit-glide` if it uses Glide.

The `marker-view` artifact has minSdk 21 and zero Compose dependency; `marker`
has minSdk 23 and re-exports `marker-view`. Both are compiled with compileSdk 35
(an AAR asks apps for at least its own compileSdk) and have no resources, so
that apps can depend on them from production code. The other Android artifacts
have minSdk 24 and compileSdk 37.2.

## Versions

### Minimum versions

`gradle/libs.versions.toml` declares the oldest stable versions of Compose and
of the libraries that depend on Compose that the oracle supports, and the
artifacts are compiled against them. Gradle resolves the highest version that
any dependency asks for, so an app's own newer versions are used in its tests.

| Library | Minimum | Why |
| :-- | :-- | :-- |
| Compose `ui`, `foundation`, `runtime`, `animation`, `material` | 1.11.0 | supported range, see below |
| Material3 | 1.4.0 | the version of Compose BOM 2026.06.00, with Compose 1.11.3 |
| `activity`, `activity-compose` | 1.8.2 | required by Material3 1.4.0 |
| Material Components | 1.13.0 | |
| Robolectric | 4.17 | |
| Coil | 3.4.0 | uses Compose 1.9; Coil 3.5 needs Compose 1.11.2, 3.6 Compose 1.12 |
| Glide Compose | 1.0.0-beta10 | no stable release; uses Compose 1.5 |
| CameraX `camera-view` (tests only) | 1.6.2 | |

Tools (AGP, Kotlin) and libraries that do not depend on Compose follow the
Bazel build where that version is released.

### Supported Compose versions

A published build supports the Compose versions that it is binary compatible
with: those of the line it is compiled against and up to the next change of
Compose's internal names. `LayoutNodeBridge` calls internal members of
Compose UI, and Kotlin compiles such a call to a name that includes the
module's name. Compose 1.13.0-beta01 changed that name (for example
`LayoutNode.getChildren$ui()` became
`LayoutNode.getChildren$androidx_compose_ui_ui()`), so the build compiled
against Compose 1.11 runs on Compose 1.11 and 1.12, and fails with
`NoSuchMethodError` on Compose 1.13.

The source itself supports Compose 1.11 to tip of tree: it uses only members
that every supported version has, except those described below. When apps move
to a Compose version that the published build does not run on, the minimum is
raised to that version and the oracle is built again; there is one build at a
time, not one per Compose line.

### Members that only newer Compose versions have

`LayoutNodeBridgeCompat` holds the calls to internal members of Compose UI that
only some supported versions have, and has one source per range of versions:

| Source | Compose versions | What it reads |
| :-- | :-- | :-- |
| `capture/compose/LayoutNodeBridgeCompat.kt` | 1.13 and later | the alpha of every graphics layer (`NodeCoordinator.alpha`) |
| `capture/compose/before_compose_1_13/LayoutNodeBridgeCompat.kt` | 1.11 and 1.12 | nothing; the alpha is read from the modifiers that configured a layer where it can be |

Both declare the same object, and a build compiles exactly one of them: the
Gradle build of `capture` picks it from the `compose` version of
`gradle/libs.versions.toml`, and a Bazel build lists the source for the Compose
version it builds against. The gate is at build time, not at run time: a
build runs only on the Compose versions it is binary compatible with anyway
(see above), and a member that the Compose version the build is compiled
against does not have cannot be called without reflection. The tests that
depend on the difference check what `LayoutNodeBridge.readsEveryLayerAlpha`
says for the build.

### Aligning an app's versions

The oracle's artifacts never raise an app's Compose version above its own
when the app uses Compose 1.11 or later. An app should still resolve the same
Compose and Material3 versions in its production code and in its tests, for
example by importing its Compose BOM in both configurations:

```kotlin
dependencies {
  val composeBom = platform("androidx.compose:compose-bom:<version>")
  implementation(composeBom)
  testImplementation(composeBom)
  testImplementation("com.google.uiverification:testkit:0.1.0-SNAPSHOT")
}
```

An app on an older Compose version raises Compose and every library that
depends on it to at least the minimums above.

### Checking other versions

To run the tests on other versions, change `compose` and `composeMaterial3`
(and the libraries in the table, as needed) in `gradle/libs.versions.toml`
and run `gradle test`. Compose 1.12 and later ask for a higher compileSdk
(37; Compose 1.13 also a minor version of it), so `markerCompileSdk` must be
raised too to assemble `marker` against them. The
tests pass on Compose 1.11.0 with Material3 1.4.0 and on Compose 1.12.1 with
Material3 1.4.0, and the classes compiled against Compose 1.11.0 pass them on
Compose 1.12.1. They also pass on Compose 1.13.0-beta01 with Material3
1.5.0-beta01 when compiled against them.

## Build and publish

```shell
gradle publishToMavenLocal      # all artifacts, to ~/.m2/repository
gradle :core:test               # JVM tests of aspect/ and diff/
gradle :seamlint:test           # JVM tests of seamlint/
gradle test                     # all tests, with Robolectric
gradle check                    # all tests, and Android lint
gradle :core:equivalenceMatcher --args="--reference <dir> --candidate <dir>"
gradle :core:mergeCaptures --args="<dir>..."
gradle :core:legacyReplays --args="<replay1> <replay2> <baseline>"
gradle :seamlint:seamLint --args="--seam <file> --reference <dir>"
```

A project then adds `mavenLocal()` to its repositories and depends on, for
example, `com.google.uiverification:testkit:0.1.0-SNAPSHOT`.

Every artifact is compiled for Java 17 and its POM names the Apache License
2.0.

## Publishing

Every artifact carries what Maven Central requires: a POM with the project,
license, developers, and source control, a sources jar, a javadoc jar (which
points to the KDoc in the sources jar and to `docs/`), and, in a release, a PGP
signature of each file. `build.gradle.kts` sets these for all modules and adds
a local `staging` repository under `build/staging-deploy`:

```shell
gradle publishAllPublicationsToStagingRepository -PVERSION_NAME=0.1.0
python3 scripts/check_maven_bundle.py build/staging-deploy
```

The build signs only when the `SIGNING_KEY` environment variable holds an
ASCII-armored PGP private key (and `SIGNING_PASSWORD` its passphrase), so
`publishToMavenLocal` needs no key.

A release is a tag `v<version>`, such as `v0.1.0`.
`.github/workflows/release.yml` builds and signs every artifact at that
version, checks the bundle with `scripts/check_maven_bundle.py
--expect-signatures`, and uploads it to the Central Portal as a deployment that
a maintainer releases by hand on
<https://central.sonatype.com/publishing/deployments>. It needs these
repository secrets: `CENTRAL_PORTAL_USERNAME` and `CENTRAL_PORTAL_PASSWORD` (a
Central Portal user token with publishing rights to the
`com.google.uiverification` namespace), `SIGNING_KEY`, and `SIGNING_PASSWORD`.
The public key of `SIGNING_KEY` must be on a public key server.

`.github/workflows/ci.yml` runs the tests of every module on each push to
`main` and each pull request, and checks the staged artifacts without
signatures.

## Tests

The tests of `javatests/` run in the module of the code they test; the tests of
the marker and of the diff end to end run in `capture`. The tests that read
files of the repository find it with the `uiverifier.repo_root` system
property, which the build sets. Both builds compile and run the same tests: the
tests that use `RecyclerView` import it from `androidx.recyclerview`, and this
repository's Bazel build, which provides `RecyclerView` under its Support
Library package, rewrites those imports when it compiles them.

Robolectric runs the tests as this repository's Bazel build does: with native
graphics, which its test targets make the default and Robolectric does not (its
legacy graphics fake text measurement), each test class in a JVM of its own, as
each test target of Bazel, and with 4 GB of heap. Every `Test` task, including
the ones below, has these settings (see `build.gradle.kts`), and gets the
`-Dui_verification.*` and `-Dui.verifier.*` system properties of the Gradle
command line, as do the `JavaExec` tasks of `core` and `seamlint`.

The test targets of the Bazel build that set
`-Drobolectric.windowManager.useRequestedSize=true` and the diagnostic
experiments that it tags `manual` are listed in the build files of `capture`
and `testkit`, which run them as follows:

| Tests | Bazel build | Gradle build |
| :-- | :-- | :-- |
| `capture` tests with the requested window size | `jvm_flags` of their targets | `testDebugUnitTestRequestedSize`, which `gradle test` runs |
| `testkit` tests | the requested window size, but for five targets | `testDebugUnitTest` with it, `testDebugUnitTestDefaultSize` without it; `gradle test` runs both |
| `endtoend` experiments tagged `manual` | only when `bazel test` names their targets | only with `gradle :capture:testDebugUnitTestManual` |

The builds differ in three ways:

*   The test resources and the test manifest are in the debug variant, which
    is not published, since Gradle unit tests have no resources of their own.
    `capture` generates an R class for each test package that refers to its
    own, as Bazel does for the `custom_package` of each test. The `lint.xml`
    files in `gradle/modules/` keep lint from reporting what it does not see:
    the test activities that the test manifest declares, and the sources in a
    module's directory that another module compiles (`capture/coil/`,
    `capture/glide/`, `testkit/glide/`). Lint does not check the API levels
    of `testkit`, which runs on the JVM only.
*   `testkit/LegacyGraphicsCaptureTest` runs with Gradle only: this
    repository's Bazel test targets do not use legacy graphics, so it has no
    Bazel target. Bazel itself does not forbid them.
*   Robolectric downloads the Android SDK 34 jar that the tests run on from
    Maven Central on the first run.
