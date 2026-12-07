# How to Contribute

We'd love to accept your patches and contributions to this project. There are
just a few small guidelines you need to follow.

## Contributor License Agreement

Contributions to this project must be accompanied by a Contributor License
Agreement (CLA). You (or your employer) retain the copyright to your
contribution; this simply gives us permission to use and redistribute your
contributions as part of the project. Head over to
<https://cla.developers.google.com/> to see your current agreements on file or
to sign a new one.

You generally only need to submit a CLA once, so if you've already submitted one
(even if it was for a different project), you probably don't need to do it
again.

## Code Reviews

All submissions, including submissions by project members, require review. We
use GitHub pull requests for this purpose. Consult
[GitHub Help](https://help.github.com/articles/about-pull-requests/) for more
information on using pull requests.

## Design Rules

All changes must follow the [Design Rules in `overview.md`](overview.md#design-rules).
A pull request that breaks one of them will be rejected:

*   **Verify every hypothesis with a test (R1):** Do not rely on prior
    knowledge, documentation, or guesswork about how View or Compose behaves.
    Back every rule or behavior with a real rendering verification test
    containing both an equivalent View/Compose pair (must report `MATCHED`) and
    mutants (must report `UNMATCHED`).
*   **Keep diff accuracy at ≥99.5% (R2):** Only compare a dimension if its diff
    accuracy reaches at least 99.5%; otherwise drop it instead of comparing it
    approximately.
*   **No reflection and no case-by-case hacks (R4):** Do not use
    `java.lang.reflect` to inspect framework or library internals, and do not
    classify nodes by string-matching class names. Keep only the narrow
    exceptions documented in `overview.md` (typed public-API library adapters
    under R6, explicit project exclusions, and the API 34 test-kit touch-mode
    proxy).
*   **Respect the Compose-side performance budget (R5)** and **build library
    adapters from measured formulas, not redrawing (R6).**

## Git History and Rebasing

This repository keeps a **linear commit history** on `main` (no merge commits).

*   Do not merge `main` into your feature branch (`git merge`).
*   When updating an open pull request with the latest changes from `main`,
    rebase your branch onto `origin/main` and force-push your PR branch:
    ```bash
    git fetch origin
    git rebase origin/main
    git push --force-with-lease
    ```

## Before you send a pull request

*   For a bug, open an issue with the two screens (or a small app) that show it,
    and what the oracle reported.
*   For a large change, such as a new aspect, a new comparison rule, or a change
    of the capture format, open an issue first so that we can agree on the
    approach before you write it.
*   Add or update the tests that cover your change, and make sure that all
    tests pass.
*   Format Kotlin code with [ktfmt](https://github.com/facebook/ktfmt) in its
    Google style (`--google-style`).
*   Keep the documents under `docs/` in step with the code: a change of what is
    captured or compared also changes the document that describes it.

Issues and pull requests are handled on a best-effort basis.

## Community Guidelines

This project follows
[Google's Open Source Community Guidelines](https://opensource.google/conduct/).
