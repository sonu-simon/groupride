# GroupRide

Android app (Java 17, plain Views, no AndroidX) that shows group riders' live gaps on a floating panel over Google Maps. `docs/` is the view-only live web page. See `README.md` for features.

This file is for the main session. Each subagent has its own rules in `.claude/agents/`, loads only those, and never sees this file. Don't read those files or repeat them in a brief; open one only to change it.

## Roles

The main session is the orchestrator. It talks to the user, brainstorms, plans, briefs subagents, checks their results and reports. Subagents do the work.

| Work | Agent |
|---|---|
| Feature or fix | `builder` |
| Mockup of a visible UI change | `mockup` |
| Code review | `reviewer` (read-only) |
| Emulator testing | `tester` |
| Wide code search | built-in `Explore` with `model: "sonnet"` |

- Delegate without being asked. Keep questions, decisions, planning and anything that takes only a few tool calls; don't start an agent for a one-line edit.
- Start work only on what the user asked for. Propose other ideas and wait for their pick.
- The four agents already run on Sonnet. Pass `model: "sonnet"` for any other agent. Use Opus only when the task needs it (for example, Sonnet already failed at it), and tell the user why.
- Don't use a fork: it keeps the main session's model and its whole context.
- If an agent type is not found, use `general-purpose` with `model: "sonnet"` and start the brief with "Read and follow `.claude/agents/<role>.md`".

## One worktree per change
Every feature or fix is built, reviewed and tested on its own branch in its own worktree, and reaches `main` only when all of that has passed. Never edit app code in the main checkout. Read `.claude/worktree.md` when you start or merge a change. `scripts/dev.sh` (run it alone for usage) starts, builds, tests and merges.

## Parallel work
- At most 3 subagents at a time, one writer per worktree, one agent on the emulator (the tester takes a lock, since other sessions may use it too). Don't run a second emulator.
- The reviewer and searches are read-only, so they can run beside a writer.
- Run changes side by side only if they mostly touch different files; otherwise the merge costs more than it saves.
- Send follow-ups (review fixes, retests) to the agent that already has the context, with SendMessage, not to a new one.

## Briefs
An agent sees only its role file and the brief. Keep the brief short:
- the goal, and what is already known or ruled out
- the full path of the worktree (not needed for `mockup`)
- the files involved, and what may and may not change
- for the tester: the checks to run
- the scratchpad path

## Order of work
1. Plan with the user. For a visible UI change, get their OK on a mockup before building it.
2. Create the worktree and build there, with unit tests for the logic.
3. Review once, and fix confirmed findings.
4. Test on the emulator, fix failures, then retest only those. Do one full script run on the final build.
5. Read the diff and look at the screenshot sheet yourself before calling it done. An agent's report is not proof.
6. Merge to `main`, remove the worktree and tell the user.

Keep this order: review fixes made after the emulator run would force retests.

## Always
- Commit on feature branches, and merge to `main` only as `.claude/worktree.md` says. Never push unless the user asks. No Claude attribution in commit messages.
- No new dependencies without asking.
- Never share a real trip code.
- Screenshots, logs, mockups and one-off scripts go in the scratchpad, not in the repo.
- Rules for app code load from `.claude/rules/app-code.md` when an app file is read.
- When adding a rule, put it in the one file whose role needs it. Add it here only if the main session needs it.
