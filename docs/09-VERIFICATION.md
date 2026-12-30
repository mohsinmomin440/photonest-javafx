# 09. Independent verification

For the final review by a different assistant (Claude Code) or person. The reviewer does not trust `08-PROGRESS.md`; they check everything again.

Open Claude Code in this folder and paste:

> Verify the Photonest project. Follow `docs/09-VERIFICATION.md` step by step. Report first; do not fix anything until I agree.

## Steps
1. **Build:** `.\mvnw.cmd -ntp clean verify`. Record test counts, skipped tests and compiler warnings.
2. **Run:** `.\mvnw.cmd -ntp javafx:run`. Watch the console for exceptions.
3. **Requirements:** for every P1 and P2 ID in `01-PRD.md`, find the code, the UI entry and the test. Mark Done, Partial, Missing or Not checkable.
4. **Architecture:** forbidden imports, document changes outside `Edit`, work off the FX thread touching the document, UI-blocking I/O.
5. **Algorithms:** compare the code with `04-ALGORITHMS.md`: straight versus premultiplied alpha, rounding, clamping, edge pixels, dirty rectangles.
6. **Undo:** every kind of edit, including canvas size, masks, groups and cancelled gestures.
7. **Files:** round trip, failed save, hostile `.pnest` (wrong sizes, huge images, missing entries).
8. **Honesty of tests:** disabled tests, tests without assertions, expected values copied from output.
9. **Leftovers:** `TODO`, empty `catch`, dead buttons, unused classes, copied code without a licence.
10. **Memory:** listeners removed when a tab closes, timers stopped, history budget respected.

## Report
A verdict (ready / ready with fixes / not ready), then findings by severity with `file:line`, how to reproduce, and the suggested fix. List separately what could not be checked.
