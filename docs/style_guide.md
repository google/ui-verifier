# Style guide

Conventions for Kotlin code, tests, and Markdown documentation in the UI
Verification Oracle.

## Rules every change must follow

These rules have no exceptions. Check every changed file against them before a
change is sent for review; a change that breaks one is not ready.

*   **No `if` / `else if` chains.** Write a `when` expression or block instead
    of chaining `else if` branches, in production code and in tests.
*   **No `forEach` or `forEachIndexed`.** Iterate with a plain `for` loop, for
    example `for (view in views) { ... }` or
    `for ((index, child) in children.withIndex()) { ... }`.
*   **No `!!`.** Read a nullable value into a local `val` and let the compiler
    smart-cast it, or use `checkNotNull` / `requireNotNull` with a message that
    says what is missing.
*   **No machine-specific paths.** Code, tests, and documentation never name a
    path on a developer's machine or workspace (a home directory, a user name,
    a local checkout). Tests build their inputs or read them from test data.
*   **No references to an internal build or infrastructure.** Name the build
    tool Bazel, and describe builds as "the Bazel build" and "the Gradle build".

## Formatting

*   **Kotlin.** Format every `.kt` file in Google style (`ktfmt --google-style`,
    100-column lines, 2-space indent).
*   **Markdown.** Wrap prose and bullet items at 80 columns, using 4-space list
    indentation (`*   ...`).

## Strings and `StringBuilder`

*   **Prefer string templates and `joinToString` over chained `append` calls.**
    Write `appendLine("== ${profile.name} ==")` rather than
    `append("== ").append(profile.name).append(" ==\n")`, and join lists of
    formatted items with `joinToString("; ") { ... }` rather than tracking a
    `first` flag across a loop.
*   **Prefer `appendLine` over `append('\n')`.** Use `appendLine(...)` for every
    complete line in `buildString` or on a `StringBuilder`, reserving `append`
    for fragments within a line or a final line that has no trailing newline.

## Loops and collections

*   **Plain `for` loops for iteration.** Write `for (view in views) { ... }` or
    `for ((index, child) in children.withIndex()) { ... }`; do not use
    `forEach` or `forEachIndexed`, in production code or in tests.
*   **Collection transforms for values.** When building a collection or testing
    a predicate without side effects, prefer `map`, `filter`,
    `filterIsInstance`, `any`, `none`, or `joinToString` over mutating an
    `ArrayList` in a loop.
*   **Braces on multi-line bodies.** Put braces around any `for` or `if` body
    that does not fit on one line rather than wrapping a chained call without
    braces.
*   **Prefer `when` over `if` / `else if` chains.** Use a `when` expression or
    block rather than chaining `else if` branches.
*   **Separate `getOrPut` lookup from mutation.** Bind the collection returned
    by `getOrPut` (or call `.add(...)` on a braced line) rather than chaining
    `map.getOrPut(key) { ArrayList() } += value`.
*   **Stop early when a loop's answer is known.** Break out of a search loop (or
    use `any` / `none`) once a match decides the result.

## Nullability

*   **Avoid `!!`.** Structure `when` and `if` branches on local `val`s so the
    compiler smart-casts nullable values, and handle unreachable combinations
    explicitly (`else -> error(...)`) or check invariants with `checkNotNull` /
    `requireNotNull` and a message.

## Value types and operators

*   **Named constants for repeated literals.** Give a string, number, or color
    literal that a file uses more than once a name (`private const val` or a
    companion `val`), such as an error message (`END_OF_STREAM`), a fact name
    (`PASSWORD_VISIBLE`), a character (`ELLIPSIS`), or a test color (`BLUE`).
*   **Named value types over tuples.** Represent coordinates, colors, and ids
    with named types (`PxPoint`, `PxRect`, `Argb`, `NodeId`) rather than
    `Pair<Float, Float>` or bare primitives.
*   **Shared operators and `infix` functions.** Put geometry operations on the
    shared type (`point in rect`, `inner in outer`, `a overlaps b`,
    `rect.center`) instead of repeating private helpers in callers or tests.

## Tests

*   **Shared test helpers.** Put a helper that more than one test file needs,
    such as reading the pixels of a window (`WindowPixels`), in the `testing`
    library of `javatests/com/google/uiverification/testing` rather than
    copying it into each test.

## Documentation (Markdown)

*   **GitHub Flavored Markdown.** Write each table row on one line
    (`| a | b |`), however long; tables are exempt from the 80-column limit.
    Do not use multiline table continuation rows (`:`) or a `[TOC]` marker:
    GitHub renders neither, and shows its own outline of the headings. Skim
    the rendered page before sending a change.
*   **Consistent terms.** Use one term per concept across `overview.md` and
    `docs/` (for example `content descriptions`, not `speech`). Avoid elliptical
    phrases such as `has none` or `is none`; name what is or is not captured.
