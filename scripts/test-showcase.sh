#!/usr/bin/env bash
# Starts only this demo process; cleanup never targets other Docker projects.
set -euo pipefail
if (( $# != 1 )); then printf 'Usage: bash scripts/test-showcase.sh NEW_OUTPUT_DIRECTORY\n' >&2; exit 2; fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
[[ ! -e "$1" ]] || { printf 'Output already exists.\n' >&2; exit 2; }
mkdir -p -- "$(dirname "$1")"
output="$(realpath -m -- "$1")"
[[ ! -e "$output-server.log" && ! -e "$output-http" ]] || { printf 'Sibling output already exists.\n' >&2; exit 2; }
bash "$root/scripts/demo-wsl.sh" "$output" 0 >"$output-server.log" 2>&1 &
lab_pid=$!
cleanup() { kill -TERM "$lab_pid" 2>/dev/null || true; wait "$lab_pid" || true; }
trap cleanup EXIT
origin=''
for ((i=0;i<600;i++)); do
    kill -0 "$lab_pid" 2>/dev/null || { tail -n 35 "$output-server.log"; exit 1; }
    origin="$(sed -n 's/^QuorumLab showcase: //p' "$output-server.log" | tail -n 1)"
    [[ -n "$origin" ]] && break
    sleep 1
done
[[ -n "$origin" ]] || { printf 'Server startup deadline exceeded.\n' >&2; exit 1; }
python3 "$root/scripts/test-showcase.py" --origin "$origin" --output "$output-http"
