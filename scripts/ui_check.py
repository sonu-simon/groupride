#!/usr/bin/env python3
"""Emulator tap-through for GroupRide: one PASS/FAIL line per check, exit 1 on any failure.

    scripts/ui_check.py [--shots DIR] [check numbers...]     e.g. scripts/ui_check.py 2 3

Needs: a running emulator with the debug APK installed. Check 8 also runs FakeRidersTest through
./gradlew (needs network; JAVA_HOME, and GRADLE_ARGS for proxy flags and the like).
Env: ADB, SERIAL (default emulator-5554). Screenshots go to --shots (default: a temp folder).
A run starts and ends a ride with a new trip code, and puts permissions back afterwards.
To add a check: write a function, call ok(name, condition, detail), add it to CHECKS.
"""
import os, re, shlex, struct, subprocess, sys, tempfile, time, traceback
from xml.etree import ElementTree

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ADB = [os.environ.get("ADB", os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")),
       "-s", os.environ.get("SERIAL", "emulator-5554")]
PKG = "com.groupride.app"
ACTIVITY = PKG + "/" + PKG + ".MainActivity"
PERMS = ["android.permission.POST_NOTIFICATIONS", "android.permission.CALL_PHONE",
         "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"]
SHOTS = ""
failures = 0


# ---------------- device ----------------

def adb(*args, binary=False):
    out = subprocess.run(ADB + list(args), capture_output=True, timeout=60).stdout
    return out if binary else out.decode(errors="replace")

def sh(cmd):
    return adb("shell", cmd + " 2>&1")

def key(code, wait=1.0):
    sh(f"input keyevent {code}")
    time.sleep(wait)

def home():
    key(3, 0)

def app():
    sh(f"am start -n {ACTIVITY}")
    wait(lambda: PKG + "/" in focus())
    time.sleep(1)

def focus():
    m = re.findall(r"mCurrentFocus=(.*)", sh("dumpsys window"))
    return m[-1] if m else ""

def wait(test, secs=5.0):
    """Polls test() until true; returns the seconds it took, or None."""
    start = time.time()
    while True:
        if test():
            return round(time.time() - start, 1)
        if time.time() - start > secs:
            return None
        time.sleep(0.2)

def panel():
    """'absent' (the app removed it), 'covered' (added, but Android isn't showing it) or 'shown'."""
    dump = sh("dumpsys window windows")
    blocks = re.split(r"(?m)^  Window #", dump)[1:]
    if not blocks:
        raise RuntimeError("could not parse dumpsys window: " + dump[:200])
    mine = [b for b in blocks if f"package={PKG} " in b and "ty=APPLICATION_OVERLAY" in b]
    if not mine:
        return "absent"
    shown = any("Surface: shown=true" in b and "isOnScreen=true" in b and "isVisible=true" in b for b in mine)
    return "shown" if shown else "covered"

def samples(secs):
    seen, end = [], time.time() + secs
    while time.time() < end:
        seen.append(panel())
        time.sleep(0.3)
    return seen

def flash(secs):
    """Watches closely for secs; returns how long the panel was on screen, in seconds."""
    first = last = None
    end = time.time() + secs
    while time.time() < end:
        if panel() == "shown":
            last = time.time()
            first = first or last
    return round(last - first, 1) if first else None

def stays(state, within=3.0, hold=2.0):
    """The panel reaches state within a few seconds and then stays there."""
    took = wait(lambda: panel() == state, within)
    seen = samples(hold) if took is not None else [panel()]
    good = took is not None and set(seen) == {state}
    return good, f"{state} after {took}s" if good else f"wanted {state}, got {sorted(set(seen))}"

def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/u.xml; uiautomator dump --windows /sdcard/u.xml")
        xml = sh("cat /sdcard/u.xml")
        if "<node" in xml:
            break
        time.sleep(1)
    else:
        raise RuntimeError("uiautomator could not read the screen")
    out = [dict(n.attrib) for n in ElementTree.fromstring(xml[xml.index("<?xml"):]).iter("node")]
    for n in out:
        n["b"] = [int(v) for v in re.findall(r"-?\d+", n["bounds"])]
    return out

def find(label=None, rid=None, pkg=None):
    for n in nodes():
        if pkg and n["package"] != pkg:
            continue
        if rid and n["resource-id"].endswith(rid) or label and label in (n["text"], n["content-desc"]):
            return n

def click(n, wait_after=1.0):
    x1, y1, x2, y2 = n["b"]
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    time.sleep(wait_after)

def tap(label, pkg=PKG, wait_after=1.0):
    """Taps the node with exactly this text or description, scrolling down to it if needed."""
    for _ in range(6):
        n = find(label, pkg=pkg)
        if n and n["b"][3] - n["b"][1] > 40:
            click(n, wait_after)
            return
        w, h = screen()
        sh(f"input swipe {w // 4} {h * 7 // 10} {w // 4} {h * 4 // 10} 400")
        time.sleep(0.8)
    seen = [n["text"] or n["content-desc"] for n in nodes() if n["package"] == pkg and (n["text"] or n["content-desc"])]
    raise RuntimeError(f"not on screen: {label}; saw {seen[:8]}, focus {focus()}")

def screen():
    return struct.unpack(">II", adb("exec-out", "screencap", "-p", binary=True)[16:24])

def shot(name):
    with open(os.path.join(SHOTS, name + ".png"), "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))

def prefs():
    return sh(f"run-as {PKG} sh -c 'cat shared_prefs/*.xml'")

def granted(perm):
    return f"{perm}: granted=true" in sh(f"dumpsys package {PKG}")

def whitelisted():
    return PKG in sh("dumpsys deviceidle whitelist")

def ok(name, good, detail=""):
    global failures
    failures += not good
    print(f"{'PASS' if good else 'FAIL'} {name}: {detail}", flush=True)


# ---------------- setup ----------------

def riding():
    return "RideService" in sh(f"dumpsys activity services {PKG}")

def setup():
    sh(f"am force-stop {PKG}")
    for p in PERMS[:2]:      # both denied and never asked, so their dialogs appear
        sh(f"pm revoke {PKG} {p}; pm clear-permission-flags {PKG} {p} user-set user-fixed")
    for p in PERMS[2:]:
        sh(f"pm grant {PKG} {p}")
    sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow; dumpsys deviceidle whitelist -{PKG}")
    sh("settings put system font_scale 1.0; settings put system accelerometer_rotation 0; "
       "settings put system user_rotation 0; logcat -c; input keyevent 224; wm dismiss-keyguard")
    # Panel expanded, at its default place, map closed.
    sh(f"""run-as {PKG} sh -c 'sed -i "/name=.ov[cxym]/d" shared_prefs/*.xml'""")
    time.sleep(2)
    app()
    n = find("Your name", pkg=PKG)
    if n and n["class"].endswith("EditText") and n["text"] in ("", "Name the others will see"):
        click(n)
        sh("input text Tester")
        key(111)
    tap("Create a ride")
    tap("Start ride", wait_after=3)
    if not riding():
        raise RuntimeError("the ride did not start")

def teardown(before):
    # Stopping the app ends the ride. Tapping "End ride" isn't reliable here: with riders in the
    # list the Ride page never goes idle, so uiautomator cannot read it.
    sh(f"am force-stop {PKG}")
    for p, was in before["perms"].items():
        sh(f"pm {'grant' if was else 'revoke'} {PKG} {p}")
    sh(f"dumpsys deviceidle whitelist {'+' if before['white'] else '-'}{PKG}")
    sh(f"settings put system accelerometer_rotation {before['auto']}; settings put system user_rotation 0; "
       "settings put system font_scale 1.0; input keyevent 3")


# ---------------- checks ----------------

def check1():
    app()
    ok("1a panel hidden with the app on screen", *stays("absent"))
    home()
    took = wait(lambda: panel() == "shown", 3)
    ok("1b panel visible after Home", took is not None, f"shown after {took}s" if took is not None else panel())
    time.sleep(1)
    shot("panel_home")
    app()
    ok("1c panel hidden again on return", *stays("absent"))

def dialog(num, name, button, deny_id):
    """Opens a system dialog from Settings > Permissions, then denies it with a single tap."""
    app()
    tap("Settings")
    if not find("Permissions", pkg=PKG) or not find("Needed for a ride", pkg=PKG):
        tap("Permissions")
    tap(button, wait_after=2)
    opened = focus()
    if PKG + "/" in opened:
        return ok(f"{num}a {name} dialog", False, "no dialog opened")
    seen = samples(3.5)
    ok(f"{num}a panel not visible over the {name} dialog", set(seen) == {"absent"} and focus() == opened,
       f"{len(seen)} samples over 3.5s: {sorted(set(seen))}")
    if num == "2n":
        shot("notifications_dialog")
    deny = find(rid=deny_id)
    if not deny:
        ok(f"{num}b {name}: one tap on deny closes it", False, "no deny button")
        return key(4)
    click(deny, 0)
    took = wait(lambda: PKG + "/" in focus(), 4)
    label = deny["text"]
    ok(f"{num}b {name}: one tap on '{label}' closes it", took is not None,
       f"app back after {took}s" if took is not None else "focus: " + focus())
    good, detail = stays("absent")
    ok(f"4 after the {name} dialog the panel stays hidden", good and took is not None, detail)
    home()
    ok(f"4 then Home shows the panel ({name})", *stays("shown"))

def check2():
    dialog("2n", "notifications", "Allow Notifications", ":id/permission_deny_button")
    dialog("2p", "phone calls", "Allow Phone calls", ":id/permission_deny_button")

def check3():
    dialog("3", "battery restrictions", "Allow No battery restrictions", "android:id/button2")

def check5():
    app()
    tap("Settings")
    if not find("Needed for a ride", pkg=PKG):
        tap("Permissions")
    tap("App info", wait_after=3)
    away = PKG + "/" not in focus()
    state = panel()
    # Settings pages may make Android cover overlays; the app must still have added the panel.
    ok("5a App info: app keeps the panel up", away and state != "absent",
       state + (" (Android hides overlays on this page)" if state == "covered" else ""))
    key(187, 2)
    ok("5b app switcher: panel visible", *stays("shown"))
    for num, name, intent in [("5c", "Clock", "-a android.intent.action.SHOW_ALARMS"),
                              ("5d", "Contacts", "-a android.intent.action.VIEW -t vnd.android.cursor.dir/contact")]:
        home()
        app()
        out = sh(f"am start {intent}")
        time.sleep(3)
        front = focus()
        good, detail = stays("shown")
        ok(f"{num} panel visible over {name}", good and PKG + "/" not in front, detail + ("" if "Error" not in out else " " + out))
        key(187, 2)
        ok(f"{num} panel visible in the app switcher after {name}", *stays("shown"))

def check6():
    app()
    tap("Ride")
    key(223, 3)
    off = "mWakefulness=Awake" not in sh("dumpsys power")
    key(224, 1)
    sh("wm dismiss-keyguard")
    back = wait(lambda: PKG + "/" in focus(), 5)
    good, detail = stays("absent")
    ok("6a screen off and on: panel hidden", off and back is not None and good,
       detail if off and back is not None else f"screen off={off}, app back={back is not None}")
    home()
    ok("6b then Home: panel visible", *stays("shown"))

def check7():
    app()
    for num, rot, name in [("7a", 1, "landscape"), ("7b", 0, "portrait")]:
        sh(f"settings put system user_rotation {rot}")
        shown = flash(4)
        w, h = screen()
        rotated = w > h if rot else h > w
        good, detail = stays("absent")
        ok(f"{num} rotate to {name}: panel stays hidden", rotated and PKG + "/" in focus() and good and shown is None,
           f"screen {w}x{h}, " + (f"panel flashed on during rotation (~{shown}s), then " if shown is not None else "") + detail)
    rotate_dialog()

def rotate_dialog():
    """Rotate while the notifications dialog is open: no panel, and deny still works in one tap."""
    sh(f"pm clear-permission-flags {PKG} {PERMS[0]} user-set user-fixed")   # ask as if for the first time
    app()
    tap("Settings")
    if not find("Needed for a ride", pkg=PKG):
        tap("Permissions")
    tap("Allow Notifications", wait_after=2)
    opened = PKG + "/" not in focus()
    try:
        sh("settings put system user_rotation 1")
        shown = flash(4)
        w, h = screen()
        seen = samples(2)
        deny = find(rid=":id/permission_deny_button")
        if deny:
            click(deny, 0)
        closed = bool(deny) and wait(lambda: PKG + "/" in focus(), 4) is not None
        good = opened and w > h and shown is None and set(seen) == {"absent"} and closed
        ok("7c rotate with the notifications dialog open: panel stays absent, one tap denies", good,
           f"dialog opened={opened}, screen {w}x{h}, panel flashed={shown}, then {sorted(set(seen))}, one tap closed it={closed}")
    finally:
        sh("settings put system user_rotation 0")
        time.sleep(2)

def check8():
    app()
    home()
    wait(lambda: panel() == "shown", 3)
    tap("Minimise panel")
    mini = find("GroupRide. Tap to expand.", pkg=PKG)
    ok("8a minimise", bool(mini) and not find("Minimise panel", pkg=PKG) and panel() == "shown", "collapsed bubble" if mini else "no bubble")
    if mini:
        click(mini)
    ok("8b expand", bool(find("Minimise panel", pkg=PKG)) and panel() == "shown", "full panel")
    if 'name="favourites"' in prefs() and re.search(r'name="favourites">\[.+\]<', prefs()):
        ok("8c Call > Favourites", False, "not tested: favourites already exist on this device")
    else:
        tap("Call")
        tap("Add favourite contacts in the app", wait_after=2)
        page = find("Favourite contacts", pkg=PKG)
        ok("8c Call > Favourites opens the Favourites page", bool(page) and PKG + "/" in focus(), "heading 'Favourite contacts'" if page else focus())
    message()

def message():
    sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    home()
    code = re.search(r'name="code">(\w+)<', prefs())[1]
    env = dict(os.environ)
    mac_jdk = "/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home"
    if "JAVA_HOME" not in env and os.path.isdir(mac_jdk):
        env["JAVA_HOME"] = mac_jdk
    log = os.path.join(SHOTS, "riders.log")
    with open(log, "w") as f:
        riders = subprocess.Popen(
            ["./gradlew", *shlex.split(env.get("GRADLE_ARGS", "")), "--console=plain", "testDebugUnitTest",
             "--tests", "*FakeRidersTest*", "--rerun", f"-Dfake={code}",
             f"-DfakeStart={int(time.time() * 1000)}", "-DfakeSecs=60"], cwd=ROOT, env=env, stdout=f, stderr=f)
    try:
        text = "Priya: Tea break"
        posted = wait(lambda: text in sh("dumpsys notification --noredact") or riders.poll() is not None, 240)
        if posted is None or text not in sh("dumpsys notification --noredact"):
            return ok("8d message notification opens Messages", False, "no notification from the simulated rider, see " + log)
        sh("cmd statusbar expand-notifications")
        time.sleep(1.5)
        n = next((n for n in nodes() if n["package"] == "com.android.systemui" and text in n["text"]), None)
        if n:
            click(n, 2)
        page = find("Everyone sees it on their panel and hears it.", pkg=PKG)
        ok("8d message notification opens Messages", bool(n and page) and PKG + "/" in focus(),
           "Messages page open" if page else "focus: " + focus())
    finally:
        sh("cmd statusbar collapse")
        try:
            riders.wait(90)
        except subprocess.TimeoutExpired:
            riders.kill()

def check9():
    log = adb("logcat", "-d")
    crashes = [l for l in log.splitlines() if "FATAL EXCEPTION" in l]
    ok("9 no FATAL EXCEPTION in logcat", bool(log) and not crashes, f"{len(crashes)} found in {len(log.splitlines())} lines")


# Check 4 (after a dialog) runs inside 2 and 3.
CHECKS = {"1": check1, "2": check2, "3": check3, "5": check5, "6": check6, "7": check7, "8": check8, "9": check9}

def main():
    global SHOTS
    args = sys.argv[1:]
    if "--shots" in args:
        i = args.index("--shots")
        SHOTS = os.path.abspath(args[i + 1])
        del args[i:i + 2]
    SHOTS = SHOTS or tempfile.mkdtemp(prefix="ui_check_")
    os.makedirs(SHOTS, exist_ok=True)
    unknown = [a for a in args if a not in CHECKS]
    if unknown:
        sys.exit(f"unknown check(s) {unknown}; choose from {list(CHECKS)}")
    before = {"perms": {p: granted(p) for p in PERMS}, "white": whitelisted(),
              "auto": sh("settings get system accelerometer_rotation").strip()}
    try:
        setup()
        for num in args or CHECKS:
            try:
                CHECKS[num]()
            except Exception as e:
                ok(f"{num} did not complete", False, f"{type(e).__name__}: {e} (line {traceback.extract_tb(e.__traceback__)[-1].lineno})")
    finally:
        teardown(before)
    print(f"{failures} failed; screenshots in {SHOTS}")
    sys.exit(1 if failures else 0)

if __name__ == "__main__":
    main()
