# Task planner audit

## What it is

`core/agent/src/main/java/dev/localmind/agent/TaskPlanner.kt` classifies a prompt
into a `Kind` and returns the tool set for it.

## Findings

**AG-002 (P1, open) — English-only, substring-based.**

| Input (from the brief) | Expected | Today |
|---|---|---|
| "Is file ko theek kar do" | EDIT | GENERAL — read-only tools |
| "Code mein galti dhundo" | INSPECT | GENERAL — accidentally right |
| "Kuch change mat karna, sirf explain karo" | EXPLAIN | likely EDIT — "change" matches, the negation does not |
| "Don't change anything" | READ_ONLY | likely EDIT — same reason |
| "Don't run tests" | no execution | likely EXECUTE — "tests" matches |
| "Build error ka reason batao" | INSPECT | GENERAL — right, by accident |
| "Is function ko fix karo aur tests chalao" | EDIT + EXECUTE | one of the two, whichever matched first |

The negated cases are the dangerous ones: the classifier sees the verb and not
the "don't".

**Why it is not fixed here.** The fix is a normalised token classifier: lowercase
and strip punctuation, detect negation markers within a window of the verb
(English *not/never/don't/without*, Hinglish *mat/na/mat karo*, Hindi *मत/न*),
then score intents and fall back to the safest scope. That needs its own test
table per language, and a wrong classifier is not a cosmetic bug — it decides
whether write tools are offered. `PolicyGate` would still refuse an unapproved
write, so the blast radius is "the model is given the wrong toolbox", not "the
file is changed". That is why it is deferred rather than rushed.

**GENERAL is unreachable.** The brief asks why. In the current code every branch
matches some keyword set and the final `else` never fires, so `GENERAL` is dead.
It should either be the explicit safe default (read-only tools, used when nothing
matches confidently) or removed. Removing it would leave a `when` with no default,
which is worse; making it the default is the right shape, and that comes with the
classifier rewrite above.

## What is not affected

`PolicyGate` decides whether an operation is allowed. The planner only decides
which tools are offered. No change here can grant a permission the gate would
refuse.
