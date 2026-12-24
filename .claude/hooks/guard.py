#!/usr/bin/env python3
"""PreToolUse guard for the rules that matter most. It catches mistakes, not deliberate workarounds.

- git push, and gh commands that publish: ask the user.
- editing app/ or docs/ in the main checkout: blocked, use a worktree.
- adb or ui_check.py outside `scripts/dev.sh`: blocked, because it skips the emulator lock.
Test: python3 .claude/hooks/test_guard.py
"""
import json, os, re, subprocess, sys

START = r"(?:^|[;&|(\n`]|\b(?:do|then|else|elif|if|while|until|time|nohup|exec)\s|\btimeout\s+(?:-\S+\s+)*\S+\s)\s*(?:!\s+)?(?:\w+=\S*\s+)*"
PUSH = re.compile(START + r"git\s+(?:-\S+\s+(?:[^-\s]\S*\s+)?)*?push\b")
GH = re.compile(START + r"gh\s+(?:pr\s+(?:create|merge)|release\s+(?:create|upload))\b")
ADB = re.compile(START + r"(?:\$\{?ADB\}?|(?:[^\s\"';|&]*/)?adb)\s+([^;&|\n]*)")
CHECK = re.compile(START + r"(?:python3?\s+(?:-\S+\s+)*)?\S*ui_check\.py\b")
ADB_SAFE = {"devices", "version", "help", "get-state", "start-server", "wait-for-device"}


def code_only(cmd):
    """Drops heredoc bodies and quoted text, so words in messages and files don't count."""
    cmd = re.sub(r"<<-?\s*['\"]?(\w+)['\"]?([^\n]*)\n.*?\n\s*\1(?=\n|$)", r"\2", cmd, flags=re.S)
    # One left-to-right pass, so an apostrophe inside double quotes or a comment doesn't open a string.
    return re.sub(r"""'[^']*'|"((?:[^"\\]|\\.)*)"|(?<!\S)#[^\n]*""", unquote, cmd, flags=re.S)


def unquote(m):
    s = m.group(1)
    if s is None:
        return "''"
    if "$(" in s:                                   # runs even inside double quotes
        return s[s.index("$("):]
    if re.fullmatch(r"\$\{?ADB\}?|(?:.*/)?adb", s):
        return "adb"
    if re.search(r"ui_check\.py$", s):
        return "ui_check.py"
    return '""' if re.search(r"[\s;&|()`]", s) else s


def in_main_checkout(path):
    """Path relative to the main checkout, or None if it is elsewhere (a worktree, the scratchpad)."""
    d = os.path.dirname(os.path.realpath(path))
    while not os.path.isdir(d):
        d = os.path.dirname(d)
    r = subprocess.run(["git", "-C", d, "rev-parse", "--path-format=absolute", "--show-toplevel", "--git-dir", "--git-common-dir"],
                       capture_output=True, text=True)
    if r.returncode:
        return None
    top, git_dir, common = r.stdout.split("\n")[:3]
    return os.path.relpath(os.path.realpath(path), top) if git_dir == common else None


def decide(tool, args):
    if tool == "Bash":
        cmd = code_only(args.get("command", ""))
        if PUSH.search(cmd) or GH.search(cmd):
            return "ask", "This publishes to GitHub. GroupRide work is pushed only when the user asks."
        for m in ADB.finditer(cmd):
            words = [w for w in re.sub(r"-s\s+\S+", "", m.group(1)).split() if not w.startswith("-")]
            if words and words[0] not in ADB_SAFE and not words[0].startswith((">", "2>")):
                return "deny", "Use the emulator through the lock: scripts/dev.sh test <shots-dir> [checks], or scripts/dev.sh emu sh -c '\"$ADB\" ...' for anything else."
        if CHECK.search(cmd) and "--help" not in cmd:
            return "deny", "Run the UI checks with scripts/dev.sh test <shots-dir> [checks]. It takes the emulator lock and installs this branch's build."
    elif tool in ("Edit", "Write", "NotebookEdit"):
        path = args.get("file_path") or args.get("notebook_path") or ""
        rel = in_main_checkout(path) if path else None
        if rel and rel.split(os.sep)[0] in ("app", "docs"):
            return "deny", "App code is not edited in the main checkout. Create a worktree with scripts/dev.sh start <slug> and edit the file there."
    return None


if __name__ == "__main__":
    data = json.load(sys.stdin)
    verdict = decide(data.get("tool_name"), data.get("tool_input") or {})
    if verdict:
        print(json.dumps({"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": verdict[0],
                                                 "permissionDecisionReason": verdict[1]}}))
