# Edit Values in Automatic Exploration

`TraceExplorer` types values into the editable fields of the explored screen to
reach the states the app shows in response: validation errors, filtered lists,
enabled or disabled buttons. This page says which values it types where, and
which ones it keeps.

## Candidate values

`EditValueDictionary` holds one representative per input class:

| Tag | Value | Input class |
| :-- | :-- | :-- |
| `empty` | `""` | cleared field |
| `valid` | `"Alice123"` | plain letters and digits |
| `special` | `"!@#$"` | punctuation only |
| `spaces` | `"   "` | blank but not empty |
| `short` | `"a"` | one character |
| `digits` | `"1234567890"` | digits only |
| `unicode` | `"こんにちは"` | non-Latin script |
| `email` | `"alice@example.com"` | address-like |
| `long` | 252 `'A'`s | very long |

A seam adds values of the app's domain with `VerifierSeam.editValues()`:

```kotlin
class MyLoginSeam : VerifierSeam() {
  override val autoTraces = true

  override fun editValues(): List<String> = listOf("invalid##user", "admin@corp")
}
```

Which values a field gets:

*   In the first explored state (in exploration order) where the field appears:
    every dictionary value and every seam value—or, when the legacy field
    declares a character-restricting Android `InputType`
    (`AffordanceAspect.inputConstraint`, read from public
    `AccessibilityNodeInfo.getInputType()`), `empty`, `digits`, seam values,
    and pure-invalid constraint probes from `EditValueDictionary.constraintValues`:

    | `InputConstraint` | Legacy `InputType` flags | Constraint probes |
    | :-- | :-- | :-- |
    | `NUMBER` | `TYPE_CLASS_NUMBER` | `"abc"`, `"."`, `"-"` |
    | `NUMBER_SIGNED` | `TYPE_CLASS_NUMBER \| TYPE_NUMBER_FLAG_SIGNED` | `"abc"`, `"."` |
    | `NUMBER_DECIMAL` | `TYPE_CLASS_NUMBER \| TYPE_NUMBER_FLAG_DECIMAL` | `"abc"`, `"-"` |
    | `NUMBER_SIGNED_DECIMAL` | `TYPE_CLASS_NUMBER \| TYPE_NUMBER_FLAG_SIGNED \| TYPE_NUMBER_FLAG_DECIMAL` | `"abc"` |
    | `PHONE` | `TYPE_CLASS_PHONE` | `"xyz"` |

    `TYPE_NUMBER_VARIATION_PASSWORD` (numeric PIN fields) is excluded so
    password masking stays on the `ACTION_SET_TEXT` path, and
    `TYPE_CLASS_DATETIME` is out of scope. Every constraint probe contains only
    characters that BOTH View `DigitsKeyListener`/`DialerKeyListener` (strip)
    AND idiomatic Compose reject-on-invalid guards (`toDoubleOrNull()`, regex,
    `InputTransformation { revertAllChanges() }`) turn into `""`, avoiding
    false alarms from mixed-character inputs while still catching unfiltered or
    under-constrained Compose fields automatically without manual
    `inputCases()`. Constraint probes are kept as end-of-trace leaf edges
    (`reason = "input constraint probe"`) without expanding the exploration
    frontier or running deferred commit checks. On constrained legacy `TextView`
    fields, `ActionExecutor` applies `SetText` via `editableText.replace(...)`
    so `DigitsKeyListener` / `DialerKeyListener` filters run as they do for an
    IME commit.
*   In every later state: `empty`, `valid` (or `digits` for constrained fields),
    and every seam value, kept only if the app answers them beyond the field's
    own text (see "Later states").

Every value has its own action class (`set_text:<tag>`, and
`set_text:custom:<hash>` for a seam value), so no value hides another. A field
is identified by its hint (or label); a field without one by its position among
the hint-less fields of its window, never by its current text.

## Which values are kept: the response criterion

A value is kept if and only if the app's **observable response** to it is new
among the values of that field in that state. The response of a step is:

*   whether its target resolved, and the side effects of the step (intents,
    finish, toasts; network connections are not counted), and
*   the abstract state of the settled screen
    ([abstract_state.md](abstract_state.md)), in which every field shows only
    `empty`, `obfuscated`, or `filled` (never the typed text), and in which the
    typed value is masked where other texts or side effects echo it as a word
    ("Results for 'x'" is not a response).

The values are compared in the order above; the first value of each response is
the representative of that response. So a value is kept when it makes an error
text appear or disappear, changes the rows of a list, enables or disables a
control, or starts an intent, and dropped when the app answers it exactly like
an earlier value.

Search and filter fields follow from the same rule: each distinct list result
(all rows, some rows, no rows, all rows with a blank query) is kept once,
whatever the number of values that give it.

### Deferred responses: validation on submit

Many forms validate only when the user submits. A value whose immediate response
repeats an earlier value's is therefore checked once more before it is dropped:

1.  The other empty editable fields of the window are filled with the `valid`
    value first (one invalid input at a time, the rest of the form valid).
2.  The value, and the representative it repeats, are each typed and followed by
    every **commit action** of the representative's screen: a click or toggle
    outside list rows, and the IME action of the focused field, in reading
    order, at most `TraceExplorer.DEFAULT_MAX_COMMIT_ACTIONS` (8).
3.  If any commit gives the value another response (for example an error text
    instead of a login intent), the value is kept: its field gets its own fill
    token `<filled:TAG>` in the abstract state (`ScreenAnalysis.editTags`, for
    this field and value only), and exploration records the fills, the value,
    and the commit as edges, and expands the state that holds the value and the
    state the commit reaches (the app's response). Otherwise the value is
    dropped.

Every decision is written to `exploration.json` (`editDecisions`: state, field,
value, kept, reason), so a reviewer can see why a value was kept or dropped.

## Cost and limits

*   Each kept value adds edges; each repeated value costs up to `2 x 8` extra
    probes in the state where its field first appears (and in every state for
    seam values).
*   A value whose difference shows only after two or more commit actions, or
    only together with another invalid field, is dropped.
*   The `valid` value is generic. A field that rejects it (an email field)
    answers `valid` with an error, which is kept as a response; a valid email
    then comes from `email` or the seam.

## Later states

In a state after the first one where a field appears, a value is kept only if
the app's response differs from the state before the edit in more than what
typing does by itself: the field's own fill state and the input focus
(`ScreenAnalysis.responseKeyBeyondField`). An error text, a control enabled or
disabled, other rows, or a side effect is such a response; filling or clearing
the field alone is not (decision `changes only its own field`). Values with the
same response keep the first one. Later states get no deferred check: the
dictionary was decided in the first state, with the rest of the form valid.
Without this rule every fill state of every field multiplied the states of a
form (a 12-field form fixture: 184 states, 180 traces).

When a deferred check finds the commit that tells a value from its
representative, both outcomes are recorded and expanded: the value's path (for
example, the error of an invalid username) and the representative's path (the
login that the valid form gives), so the traces hold both sides of the
validation decision.

## Input cases

Client-side validation (a required field, a malformed address, a password rule)
is explored without help: the values above and the response criterion find it.
An outcome that depends on the app's data or a server cannot be guessed: which
credentials log in, which account is locked, which coupon is valid. A seam
declares those as input cases (`VerifierSeam.inputCases`):

```kotlin
override fun inputCases(): List<InputCase> =
  listOf(
    InputCase(
      "success",
      mapOf(UiTarget(hint = "Username") to "alice", UiTarget(hint = "Password") to "secret"),
      seed = { FakeServer.accept("alice", "secret") },
    ),
    InputCase(
      "wrong-password",
      mapOf(UiTarget(hint = "Username") to "alice", UiTarget(hint = "Password") to "nope"),
    ),
  )
```

Fields are named by the selectors of traces (a hint, a label, a text, a content
description), never by position. Case names must be unique across
`inputCases()`. For each case, the explore capture opens the screen after the
case's `seed` (which runs after `VerifierSeam.seed`, for example to set a mock
server's answer), types every value, and then runs each commit action of the
filled form (`TraceExplorer.commitActions`: a click or toggle outside list
rows, and the IME action of the focused field), one trace per commit, named
`auto_case_<name>_<k>`. When the filled form offers no commit action (for
example, entering a code immediately transitions to a read-only result),
`auto_case_<name>_0` still captures the filled screen, and the coverage report
records `<name>: nothing`. The traces are in `autotraces.json`; their replay
runs the same seed, and fails fast if a trace names an input case that
`inputCases()` no longer declares. Prefix pruning scopes by input case, so
traces with different seeds (or an input-case trace and a plain trace) never
prune one another. A case whose fields do not all resolve on the legacy app
gets no trace. The coverage report lists every case and commit
(`Input cases (case x commit ...)`).

The values of the first case are the valid values of the fields it names: the
deferred check fills the other fields with them (one field changed at a time,
the rest valid), and every case value is also tried as an edit value like the
seam's `editValues`.
