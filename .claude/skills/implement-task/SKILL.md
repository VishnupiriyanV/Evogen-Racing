---
name: implement-task
description: Executes exactly one Evogen Racing task card from docs/07-TASKS.md end to end (read specs, plan, code, test, review, update STATUS). Invoke as /implement-task E-NET-1, or /implement-task with no argument for the next unticked task.
argument-hint: "[task-id, e.g. E-NET-1]"
disable-model-invocation: true
---

# Implement one task card

Requested task: **$ARGUMENTS** (if empty: the first unticked Phase 2 `E-*` task in `docs/STATUS.md`;
Phase 1 `T00`–`T14` is finished history).

Follow these steps in order. Do not skip steps. Do not combine two task cards in one run.

## 1. Locate the task
- Read `docs/STATUS.md` and the task card in `docs/07-TASKS.md`.
- Check its "Depends on" line. If a dependency is unticked, stop and tell the user.

## 2. Load context (read, do not skim)
- The full task card.
- Every document section the card links to.
- Every existing file the card says you will modify (read the current contents first).
- If the card references `docs/reference/...`, open those files: you will copy them.
- If the card touches the car on track, also follow the `add-race-feature` skill.

## 3. Plan, then wait
Write a short plan: files to create, files to modify, public classes/methods with signatures, tests
to add, commands you will run, and any spec ambiguity with the simplest resolution.
**Stop and wait for the user to approve the plan** (the user may already be in plan mode).

## 4. Implement
- Create files exactly at the paths given. Package = path under `src/main/java`.
- When the card says "copy (R)", copy the file verbatim (use `cp`, not retyping), then compile.
- Constants come from the spec. If a number is missing, choose one, put it in a named constant, and
  record it in `docs/STATUS.md` → Decisions.
- Keep methods short. No dead code, no TODO placeholders unless the card says "stub".

## 5. Verify
Run, in this order, and show the last lines of output:
1. `./gradlew build --console=plain` (on Windows `gradlew.bat build --console=plain`)
2. The card's specific acceptance commands
3. For checks marked 🧑, tell the user exactly what to look at; do not claim them yourself.

If something fails, use the `verify-and-debug` skill. Maximum three fix attempts on the same error;
then stop and report the error, what you tried, and your best hypothesis.

## 6. Review
Ask the `protocol-reviewer` subagent to review your changes (`git diff` plus new files) against
`CLAUDE.md` and the task card. Fix every "must fix" item, re-run the build.

## 7. Record
- Tick the task box in `docs/STATUS.md`.
- Append to the Log: `YYYY-MM-DD E-XXX-n — what was built; numbers measured; anything surprising.`
- Stage the changes by name, commit with `E-XXX-n: <summary>` (no attribution lines) and `git push`
  (build must be green; never force-push). Create the card's git tag only if the user says so.

## Decision tree when stuck
- Compile error in code you did not touch → you broke an API; revert your signature change.
- Test fails only sometimes → a hidden source of non-determinism (clock, HashMap order, thread).
- Works on localhost, fails between machines → firewall / IP / port; see `docs/08-TESTING.md` §3.
- libGDX "No OpenGL context" / native crash → a GL call happened off the render thread, or in a
  constructor that runs before `create()`.
- Gradle cannot resolve libGDX → check `gdxVersion` in `gradle.properties` and network access.
