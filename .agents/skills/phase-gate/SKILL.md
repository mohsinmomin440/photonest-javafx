---
name: phase-gate
description: Checklist for closing a Photonest development phase with build, launch, review and progress update. Use when all tasks of a phase are merged, before starting the next phase. Don't use for single commits.
---
# Phase gate

Do these in order. If one fails, fix it and start again from step 1.

1. `.\mvnw.cmd -ntp clean verify` passes with no skipped tests. Note the test count.
2. Search `src/main` for `TODO`, `FIXME`, `UnsupportedOperationException` and empty `catch` blocks. None may remain.
3. Launch with `.\mvnw.cmd -ntp javafx:run`. There must be no exception in the console.
4. Do the **Check** list of the phase in `docs/06-PHASES.md`. Mark each item Passed, Failed or NOT CHECKED. Never guess.
5. Check every PRD ID of the phase against its acceptance text, starting from the user interface.
6. Invoke `code-reviewer` on the diff of the phase. Fix every blocker and major finding, then review again. Record minor ones that are left.
7. Update `docs/08-PROGRESS.md`: status "Done" if every step passed, results, unchecked items, known problems, decisions. Update `docs/03-FILE-PLAN.md` if files changed.
8. Commit, and tag `phase-N`.
9. Continue with the next phase immediately. Do not wait for the user.
