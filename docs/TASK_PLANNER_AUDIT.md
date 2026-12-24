# Task planner audit

## What it is

`core/agent/src/main/java/dev/localmind/agent/TaskPlanner.kt` classifies a prompt
into a `Kind` and returns the tool set for it.

## Findings

**AG-002 (P1) — English-only, substring-based. FIXED in 1.4.0.**

| Input (from the brief) | Expected | Today |
|---|---|---|
| "Is file ko theek kar do" | EDIT | GENERAL — read-only tools |
| "Code mein galti dhundo" | INSPECT | GENERAL — accidentally right |
| "Kuch change mat karna, sirf explain karo" | EXPLAIN | likely EDIT — "change" matches, the negation does not |
| "Don't change anything" | READ_ONLY | likely EDIT — same reason |
| "Don't run tests" | no execution | likely EXECUTE — "tests" matches |
| "Build error ka reason batao" | INSPECT | GENERAL — right, by accident |
| "Is function ko fix karo aur tests chalao" | EDIT + EXECUTE | both tool sets, now |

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

## What replaced it

`TaskPlanner` now tokenises instead of matching substrings, and the rules are:

1. **Clause split first.** `[,.!?;\n]` divides the prompt, so a negation in one
   sentence cannot reach the next. "No problem here, fix the typo" is an edit.
2. **Tokens, not substrings.** Words are split on anything that is not a letter,
   mark, digit or apostrophe, so `fix,` and `FIX!` are `fix`, and Devanagari stays
   whole (`\p{M}` keeps the matras with their consonant).
3. **Negation both ways.** English puts it before the verb ("don't change"), Hindi
   and Hinglish often put it after ("change mat karna", "badlo mat"), so the window
   is three tokens in each direction.
4. **Nouns are not verbs.** `build` and `test` are run signals only as imperatives
   or when nothing is being explained; "build error ka reason batao" is read-only,
   "sirf tests chalao" is execute.
5. **Every un-negated intention is kept.** The kind is the strongest one for the
   round budget; the tool set is the union, so "fix this and run the tests" gets
   both.
6. **GENERAL is now reachable and is the safe default**: no signal matched means
   read-only tools and a short round budget, not every tool.

`PolicyGate` is unchanged and remains the authority on whether an operation may
run. The planner only decides which tools are offered.

### Tests

`core/agent/src/test/java/dev/localmind/agent/TaskPlannerTest.kt` — 20 cases:

- the brief's table: Hinglish edit, Hinglish bug hunt, negated change, "don't
  change anything", "don't run tests", build-error question, "sirf tests chalao",
  docs search, and fix + tests in one sentence
- Hindi edit, Hindi explain, Hindi negation
- English edit and English question
- the safe default, and that GENERAL is reachable
- punctuation cannot hide a word; a negation three tokens away still applies; a
  negation does not leak across a comma; Devanagari tokenises whole
