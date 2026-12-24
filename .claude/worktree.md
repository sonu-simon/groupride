# Worktrees: starting and merging a change

For the main session. Separate worktrees let several changes run side by side without affecting each other until they merge. Only a one-line edit to docs or these rules may be made directly in the main checkout. A hook blocks edits to `app/` and `docs/` there, and asks the user before a push.

## Start
`scripts/dev.sh start <slug>` creates `.claude/worktrees/<slug>` on branch `feature/<slug>` and prints its path. If it notes uncommitted work in the main checkout and the change needs that work, tell the user before going on.

The builder, reviewer and tester of one change all use that same worktree. Don't use `isolation: "worktree"`: it gives each agent a separate copy.

## Merge
You do this, not an agent, once review and tests have passed: `scripts/dev.sh merge <slug>`. It builds, runs the unit tests, merges into `main` and removes the worktree. If it stops:
- **`main` had moved:** retest on the emulator whatever the two changes both touch, then run it again.
- **Conflict:** the change's builder resolves and commits it. Then retest.
- **Uncommitted work in the way:** ask the user. Never stash, discard or force.

Merge one change at a time. If a check failed or was not tested, ask the user before merging.
