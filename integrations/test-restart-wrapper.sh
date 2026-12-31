#!/usr/bin/env bash
# Test the wrapper with an inert fake child, no real Minecraft process.
set -euo pipefail
wrapper="$(cd "$(dirname "$0")" && pwd)/eloadoa-restart.sh"
root=$(mktemp -d)
cleanup(){ rm -rf -- "$root"; }
trap cleanup EXIT
fake="$root/child.sh"
cat > "$fake" <<'FAKE'
#!/usr/bin/env bash
set -eu
mode=$1
dir="plugins/EloadoaCore"
echo "$ELOADOA_RESTART_TOKEN:$ELOADOA_RESTART_RESUME" >> launches
if [[ -n "$ELOADOA_RESTART_RESUME" ]]; then
    read -r token state stamp <"$dir/restart-resume.txt"
    [[ "$token" == "$ELOADOA_RESTART_RESUME" && "$state" == "open" && "$ELOADOA_RESTART_TOKEN" != "$token" ]] || exit 88
    rm "$dir/restart-resume.txt"
    exit 0
fi
case "$mode" in
    normal) exit 0 ;;
    console)
        read -r line; [[ "$line" == "hello console" && "$2" == "argument with spaces" ]]; exit ;;
    clean|crash|signal|wrong|malformed)
        token=$ELOADOA_RESTART_TOKEN
        [[ "$mode" != wrong ]] || token="00000000-0000-0000-0000-000000000000"
        echo "$token open 2000000" >"$dir/restart-request.txt"
        [[ "$mode" != malformed ]] || echo "extra" >>"$dir/restart-request.txt"
        if [[ "$mode" == signal ]]; then
            trap 'exit 0' TERM
            : >ready
            while :; do sleep 0.1; done
        fi
        [[ "$mode" != crash ]] || exit 42
        exit 0 ;;
    *) exit 99 ;;
esac
FAKE
check(){ local wanted=$1; shift; "$@" || { echo "FAIL: $* ($wanted)" >&2; exit 1; }; }
run_case(){
    local mode=$1 expected_count=$2 expected_exit=$3
    mkdir -p "$root/$mode"
    (
      cd "$root/$mode"
      set +e
      timeout 10s bash "$wrapper" bash "$fake" "$mode"
      status=$?
      set -e
      [[ "$status" == "$expected_exit" ]]
      [[ $(wc -l <launches) == "$expected_count" ]]
      [[ ! -f plugins/EloadoaCore/restart-request.txt && ! -f plugins/EloadoaCore/restart-resume.txt ]]
    )
}
run_case normal 1 0
run_case clean 2 0
run_case crash 1 42
run_case wrong 1 0
run_case malformed 1 0
mkdir -p "$root/stale/plugins/EloadoaCore"
(
  cd "$root/stale"
  echo "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee open 2000000" >plugins/EloadoaCore/restart-request.txt
  bash "$wrapper" bash "$fake" normal
  [[ $(wc -l <launches) == 1 ]]
)
mkdir "$root/console"
(
  cd "$root/console"
  printf 'hello console\n' | bash "$wrapper" bash "$fake" console 'argument with spaces'
  [[ $(wc -l <launches) == 1 ]]
)
mkdir "$root/signal"
(
  cd "$root/signal"
  bash "$wrapper" bash "$fake" signal &
  pid=$!
  for i in {1..50}; do [[ ! -f ready ]] || break; sleep 0.05; done
  if [[ ! -f ready ]]; then kill -TERM "$pid" 2>/dev/null || true; wait "$pid" || true; exit 1; fi
  # A second wrapper cannot launch while the first holds its lock.
  if bash "$wrapper" bash "$fake" normal; then exit 1; else [[ "$?" == 75 ]]; fi
  kill -TERM "$pid"
  wait "$pid"
  [[ $(wc -l <launches) == 1 ]]
  [[ ! -f plugins/EloadoaCore/restart-request.txt && ! -f plugins/EloadoaCore/restart-resume.txt ]]
)
echo "PASS: wrapper normal exit, explicit restart, nonzero crash, wrong token, malformed/stale request, console arguments, duplicate launch and termination."
