#!/usr/bin/env bash
# Invoke from an unmodified ext4 source snapshot created by scripts/test-wsl.sh.
set -euo pipefail
if (( $# < 1 || $# > 2 )); then
    printf 'Usage: bash scripts/benchmark-wsl.sh NEW_OUTPUT_DIRECTORY [full|full-from-N|smoke|fault-smoke|target]\n' >&2
    exit 2
fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
[[ "$(findmnt -n -o FSTYPE -T "$root")" == ext4 ]] || { printf 'Use a fresh ext4 lab snapshot.\n' >&2; exit 2; }
[[ -f ../source.sha256 && -f ../environment.txt ]] || { printf 'Run scripts/test-wsl.sh first, then use its source snapshot.\n' >&2; exit 2; }
sha256sum --quiet --check ../source.sha256
[[ ! -e "$1" ]] || { printf 'Output already exists; choose a new directory.\n' >&2; exit 2; }
docker info >/dev/null
checker="$root/validation/porcupine/build/quorumlab-porcupine"
[[ -x "$checker" ]] || bash scripts/test-porcupine.sh
./gradlew --no-daemon --no-build-cache --console=plain :quorum-bench:installDist :quorum-node:installDist
docker build --tag quorumlab:local --file deploy/Dockerfile quorum-node/build/install/quorum-node
commit="$(awk -F': ' '/^Source HEAD: / { print $2; exit }' ../environment.txt)"
quorum-bench/build/install/quorum-bench/bin/quorum-bench \
    --output "$1" --matrix "${2:-full}" --warmup-ms "${QUORUMLAB_WARMUP_MS:-2000}" \
    --duration-ms "${QUORUMLAB_DURATION_MS:-5000}" --seed 20261201 --budget-seconds 3600 \
    --commit "$commit" --checker "$checker" --source-manifest "$root/../source.sha256" --label local-wsl-ext4
