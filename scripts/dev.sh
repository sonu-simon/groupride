#!/bin/bash
# Helper commands for GroupRide work. Quiet on success, short on failure.
#
#   scripts/dev.sh start <slug>             new worktree .claude/worktrees/<slug> on branch feature/<slug>
#   scripts/dev.sh build [gradle args]      unit tests + debug APK of this checkout (args replace the default tasks)
#   scripts/dev.sh test <shots-dir> [nums]  build, then lock the emulator, install and run ui_check.py
#   scripts/dev.sh emu <command...>         run one command holding the emulator lock ($ADB is set)
#   scripts/dev.sh emulator                 start the emulator if none is running
#   scripts/dev.sh sheet <out.png> <png...> combine screenshots into one labelled sheet
#   scripts/dev.sh shot <page.html> <out.png> [WxH]   screenshot of an HTML page
#   scripts/dev.sh merge <slug>             merge a finished change into main and remove its worktree
#
# build, test and emu act on the checkout this script is in. The lock is freed even if a run crashes.
set -u
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=advice.ignoredHook GIT_CONFIG_VALUE_0=false
HERE=$(cd "$(dirname "$0")/.." && pwd -P)
MAIN=$(dirname "$(cd "$HERE" && git rev-parse --path-format=absolute --git-common-dir)")
LOCK=${EMU_LOCK:-/tmp/groupride-emulator.lock}
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

die() { echo "dev.sh: $*" >&2; exit 1; }
usage() { sed -n '4,11s/^# *//p' "$0"; exit 2; }

sdk_env() {
  export JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home -v 17)}
  local sdk; sdk=$(sed -n 's/^sdk.dir=//p' "$HERE/local.properties" 2>/dev/null)
  [ -n "$sdk" ] || die "no sdk.dir in $HERE/local.properties"
  export ADB=$sdk/platform-tools/adb EMULATOR=$sdk/emulator/emulator
}

build() {
  sdk_env
  local log; log=$(mktemp -t groupride-build)
  [ $# -gt 0 ] || set -- testDebugUnitTest assembleDebug
  if (cd "$HERE" && ./gradlew -q "$@") > "$log" 2>&1; then echo "BUILD PASS ($*)"; return 0; fi
  echo "BUILD FAIL ($*), full log: $log"
  grep -E -A2 'error:|FAILED|What went wrong|AssertionError|Exception' "$log" | grep -vE '^$|^--$|^> (Run with|Get more|For more)' | head -25
  return 1
}

emu() {
  [ $# -gt 0 ] || usage
  sdk_env
  lockf -k -t "${EMU_WAIT:-540}" "$LOCK" "$@"
  local rc=$?
  [ $rc -ne 75 ] || echo "dev.sh: the emulator is still in use by someone else; nothing was run" >&2
  return $rc
}

# Runs inside the lock. Another branch's build may be on the emulator, so always install first.
locked_test() {
  "$ADB" get-state >/dev/null 2>&1 || die "no emulator running; start one with: scripts/dev.sh emulator"
  local out; out=$("$ADB" install -r "$HERE/app/build/outputs/apk/debug/app-debug.apk" 2>&1) || die "install failed: $(echo "$out" | tail -2)"
  python3 "$HERE/scripts/ui_check.py" --shots "$@"
}

shot() {
  [ $# -ge 2 ] || usage
  [ -f "$1" ] || die "no such page: $1"
  local page out size tmp pid i
  page=$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1"); out=$2; size=${3:-1200x900}
  tmp=$(mktemp -d -t groupride-chrome); rm -f "$out"
  "$CHROME" --headless --hide-scrollbars --user-data-dir="$tmp" --screenshot="$tmp/out.png" \
    --window-size="${size/x/,}" "file://$page" >/dev/null 2>&1 & pid=$!
  for i in $(seq 60); do [ -s "$tmp/out.png" ] && break; sleep 0.5; done
  sleep 0.5; kill $pid 2>/dev/null; wait $pid 2>/dev/null
  [ -s "$tmp/out.png" ] && mv "$tmp/out.png" "$out"
  rm -rf "$tmp"
  [ -s "$out" ] || die "Chrome made no screenshot"
  echo "$out"
}

sheet() {
  [ $# -ge 2 ] || usage
  local out=$1 html f w h x=0 rows=1; shift
  html=$(mktemp -d -t groupride-sheet)/sheet.html
  echo '<meta charset=utf-8><style>body{margin:8px;display:flex;flex-wrap:wrap;gap:8px;font:13px sans-serif}figure{margin:0}img{display:block;height:460px}</style>' > "$html"
  for f in "$@"; do
    [ -f "$f" ] || die "no such image: $f"
    w=$(sips -g pixelWidth "$f" | awk '/pixelWidth/{print $2}'); h=$(sips -g pixelHeight "$f" | awk '/pixelHeight/{print $2}')
    w=$((w * 460 / h + 8))
    x=$((x + w)); [ $x -le 1384 ] || { rows=$((rows + 1)); x=$w; }
    f=$(cd "$(dirname "$f")" && pwd -P)/$(basename "$f")
    echo "<figure><figcaption>$(basename "$f" .png)</figcaption><img src=\"file://$f\"></figure>" >> "$html"
  done
  shot "$html" "$out" "1400x$((rows * 486 + 16))"
  rm -rf "$(dirname "$html")"
}

slug_ok() { [[ "${1:-}" =~ ^[a-z0-9][a-z0-9-]*$ ]] || die "the slug must be lower-case letters, digits and dashes"; }

start() {
  slug_ok "${1:-}"
  local w=$MAIN/.claude/worktrees/$1
  git -C "$MAIN" worktree add -q "$w" -b "feature/$1" main || exit 1
  cp "$MAIN/local.properties" "$w/" || exit 1
  echo "$w"
  [ -z "$(git -C "$MAIN" status --porcelain -- app docs scripts)" ] || echo "Note: the main checkout has uncommitted work that this worktree does not include."
}

merge() {
  slug_ok "${1:-}"
  local b=feature/$1 w=$MAIN/.claude/worktrees/$1
  [ -d "$w" ] || die "no worktree $w"
  [ "$(git -C "$w" branch --show-current)" = "$b" ] || die "$w is not on $b"
  [ -z "$(git -C "$w" status --porcelain)" ] || die "$w has uncommitted changes"
  [ "$(git -C "$MAIN" branch --show-current)" = main ] || die "the main checkout is not on main"
  if ! git -C "$w" merge-base --is-ancestor main "$b"; then
    git -C "$w" merge -q --no-edit main || die "conflict with main in $w; the change's builder must resolve and commit it"
    echo "main had moved and is now merged into $b. Retest what both changes touch, then run merge again."
    exit 3
  fi
  "$w/scripts/dev.sh" build || exit 1
  git -C "$w" merge-base --is-ancestor main "$b" || { echo "main moved during the build; nothing merged. Run merge again."; exit 3; }
  # Git refuses by itself if this would overwrite uncommitted work in the main checkout.
  git -C "$MAIN" merge -q --no-ff --no-edit "$b" || die "not merged; the main checkout is unchanged unless git says otherwise above"
  git -C "$MAIN" worktree remove "$w" && git -C "$MAIN" branch -q -d "$b" && echo "MERGED $b into main (not pushed)"
}

cmd=${1:-}; [ $# -gt 0 ] && shift
case "$cmd" in
  start|build|emu|sheet|shot|merge) "$cmd" "$@" ;;
  test) [ $# -gt 0 ] || usage; build assembleDebug || exit 1; emu "$HERE/scripts/dev.sh" _locked_test "$@" ;;
  _locked_test) sdk_env; locked_test "$@" ;;
  emulator) sdk_env; "$ADB" get-state >/dev/null 2>&1 && { echo "already running"; exit 0; }
    nohup "$EMULATOR" -avd groupride >/dev/null 2>&1 &
    for i in $(seq 90); do [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { echo "emulator ready"; exit 0; }; sleep 2; done
    die "the emulator did not start in 3 minutes" ;;
  *) usage ;;
esac
