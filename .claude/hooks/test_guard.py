#!/usr/bin/env python3
"""Checks guard.py. Run: python3 .claude/hooks/test_guard.py"""
import os, subprocess, sys, tempfile
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from guard import decide

CASES = [
    ("ask", "git push"), ("ask", "cd x && git push origin main"), ("ask", "git -C /a/b push"), ("ask", "gh pr create --fill"),
    (None, "git stash push"), (None, "git commit -m 'git push later'"), (None, 'git commit -m "fix; git push note"'), (None, "git log --grep push"),
    ("deny", "adb shell input tap 1 2"), ("deny", '"$ADB" install -r a.apk'), ("deny", "$ADB -s emulator-5554 shell ls"),
    ("deny", "~/Library/Android/sdk/platform-tools/adb exec-out screencap -p > a.png"), ("deny", "for i in 1; do adb shell ls; done"),
    ("deny", "python3 scripts/ui_check.py 2"), ("deny", "scripts/ui_check.py"),
    (None, "adb devices"), (None, "$ADB devices | head"), (None, "grep -rn 'adb shell' ."), (None, "which adb"), (None, "cat scripts/ui_check.py"),
    (None, "scripts/dev.sh test /tmp/s 2 3"), (None, """scripts/dev.sh emu sh -c '"$ADB" shell ls'"""),
    (None, "cat > a.md <<'E'\nadb shell ls\ngit push\nE\necho ok"), ("deny", "cat > a.md <<'E'\nx\nE\nadb shell ls"),
    ("ask", """echo "it's done"; git push; echo 'ok'"""), ("deny", """echo "don't" && adb shell ls && echo "can't\""""),
    ("ask", "ls # don't\ngit push # it's"), (None, "ls # git push"), ("ask", 'echo "a \\" b"; git push'),
    ("deny", "if adb shell ls; then echo; fi"), ("deny", "while ! adb shell true; do sleep 1; done"),
    ("deny", "timeout 10 adb shell ls"), ("ask", "timeout 5 git push"), ("deny", 'x="$(adb shell getprop a)"'),
    ("deny", "python3 -B scripts/ui_check.py"), ("deny", 'python3 "/a b/ui_check.py" 2'), ("deny", '"/Users/a b/adb" shell ls'),
    (None, 'grep -E "foo|adb" x'), (None, 'grep -E "x|adb shell" y'), (None, 'rg "(adb)" x'),
]
bad = 0
def check(want, got, what):
    global bad
    got = got and got[0]
    if got != want:
        bad += 1
        print(f"FAIL {what!r}: wanted {want}, got {got}")

for want, cmd in CASES:
    check(want, decide("Bash", {"command": cmd}), cmd)

with tempfile.TemporaryDirectory() as t:
    def git(*a): subprocess.run(["git", "-C", t, "-c", "user.name=t", "-c", "user.email=t@t", *a], check=True, capture_output=True)
    git("init", "-b", "main"); git("commit", "--allow-empty", "-m", "x"); git("worktree", "add", ".claude/worktrees/w", "-b", "f")
    for want, p in [("deny", "app/src/New.java"), ("deny", "docs/index.html"), (None, "CLAUDE.md"), (None, "scripts/a.sh"),
                    (None, ".claude/worktrees/w/app/src/New.java")]:
        check(want, decide("Edit", {"file_path": os.path.join(t, p)}), p)
with tempfile.TemporaryDirectory() as t:
    check(None, decide("Write", {"file_path": t + "/app/x.html"}), "outside any repo")
print(f"{bad} failed")
sys.exit(1 if bad else 0)
