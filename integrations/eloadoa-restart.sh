#!/usr/bin/env bash
# Optional Linux/Nexus supervisor. Run in the SMP server working directory:
# bash eloadoa-restart.sh java [existing Java arguments]
# Never accepts executable text from Minecraft or from restart marker files.
set -u
if (( $# == 0 )); then
    echo "Usage: bash eloadoa-restart.sh java [existing arguments]" >&2
    exit 64
fi
command -v flock >/dev/null || { echo "Eloadoa restart needs flock." >&2; exit 69; }
[[ -r /proc/sys/kernel/random/uuid ]] || { echo "Linux launch token unavailable." >&2; exit 69; }
dir="plugins/EloadoaCore"
mkdir -p -- "$dir" || exit 73
exec 9>"$dir/restart-wrapper.lock" || exit 73
flock -n 9 || { echo "Eloadoa restart wrapper is already running." >&2; exit 75; }
request="$dir/restart-request.txt"
resume="$dir/restart-resume.txt"
rm -f -- "$request" "$resume" || exit 73
stopping=0
child=""
shutdown_signal() {
    stopping=1
    if [[ -n "$child" ]]; then kill -TERM "$child" 2>/dev/null || true; fi
}
trap shutdown_signal TERM INT HUP
# Preserve Nexus console stdin across background child launches.
exec 3<&0
previous=""
while (( ! stopping )); do
    IFS= read -r token </proc/sys/kernel/random/uuid || exit 69
    [[ "$token" =~ ^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$ ]] || exit 69
    export ELOADOA_RESTART_TOKEN="$token"
    export ELOADOA_RESTART_RESUME="$previous"
    "$@" <&3 3<&- &
    child=$!
    if (( stopping )); then kill -TERM "$child" 2>/dev/null || true; fi
    wait "$child"
    status=$?
    # wait can be interrupted by a trap before Java has finished.
    if (( stopping )); then
        wait "$child" 2>/dev/null || true
        rm -f -- "$request" "$resume"
        exit 0
    fi
    child=""
    # Only an exit-code-zero child with a fresh, exactly matching launch token may restart.
    if (( status == 0 )) && [[ -f "$request" && ! -L "$request" ]] && [[ $(wc -c <"$request") -le 128 ]]; then
        marker=$(<"$request")
        if [[ "$marker" =~ ^$token\ (open|locked)\ [0-9]{1,16}$ ]]; then
            mv -f -- "$request" "$resume" || exit 73
            previous="$token"
            echo "[Eloadoa Restart] Clean requested exit. Starting SMP again."
            continue
        fi
    fi
    rm -f -- "$request" "$resume"
    exit "$status"
done
rm -f -- "$request" "$resume"
exit 0
