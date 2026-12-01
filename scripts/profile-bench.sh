#!/usr/bin/env bash
# Separate instrumented run. The 72-cell baseline never uses the JFR image/options.
set -euo pipefail
(( $# == 1 )) || { printf 'Usage from verified ext4 snapshot: bash scripts/profile-bench.sh NEW_OUTPUT\n' >&2; exit 2; }
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
[[ "$(findmnt -n -o FSTYPE -T "$root")" == ext4 && -f ../source.sha256 && -f ../environment.txt ]] || exit 2
sha256sum --quiet --check ../source.sha256
[[ ! -e "$1" ]] || { printf 'Output already exists.\n' >&2; exit 2; }
output="$(realpath -m -- "$1")"
checker="$root/validation/porcupine/build/quorumlab-porcupine"
[[ -x "$checker" ]] || bash scripts/test-porcupine.sh
./gradlew --no-daemon --no-build-cache --console=plain :quorum-bench:installDist :quorum-node:installDist
docker build --tag quorumlab:local --file deploy/Dockerfile quorum-node/build/install/quorum-node
base_image="$(docker image inspect quorumlab:local --format '{{.Id}}')"
docker build --tag quorumlab:profile --build-arg "BASE_IMAGE=$base_image" - <<'DOCKERFILE'
ARG BASE_IMAGE
FROM ${BASE_IMAGE}
ENV JAVA_OPTS="-Xms64m -Xmx256m -XX:StartFlightRecording=name=quorumlab,settings=profile,duration=20s,filename=/tmp/quorumlab.jfr"
DOCKERFILE
commit="$(awk -F': ' '/^Source HEAD: / { print $2; exit }' ../environment.txt)"
JAVA_OPTS=-Dquorumlab.dockerImage=quorumlab:profile \
    quorum-bench/build/install/quorum-bench/bin/quorum-bench \
    --output "$output" --matrix target --warmup-ms 5000 --duration-ms 40000 --seed 20261201 --budget-seconds 180 \
    --commit "$commit" --checker "$checker" --source-manifest "$root/../source.sha256" --label jfr-profile &
driver_pid=$!
trap 'kill "$driver_pid" 2>/dev/null || true; wait "$driver_pid" 2>/dev/null || true' EXIT
containers="$output/c32-v1024-r0-none/containers.json"
for ((attempt=0; attempt<120; attempt++)); do
    [[ -s "$containers" ]] && break
    kill -0 "$driver_pid" 2>/dev/null || { wait "$driver_pid"; exit 1; }
    sleep .5
done
[[ -s "$containers" ]] || { printf 'No profiled containers\n' >&2; exit 1; }
mkdir "$output/profile"
docker image inspect quorumlab:profile > "$output/profile/image.json"
printf 'JFR settings=profile,duration=20s,starts at each node startup; includes setup/warmup and early measurement.\nBase image=%s\n' "$base_image" > "$output/profile/scope.txt"
mapfile -t ids < <(python3 - "$containers" <<'PY'
import json, sys
for node in json.load(open(sys.argv[1])):
    print(node['containerId'])
PY
)
(( ${#ids[@]} == 3 )) || exit 1
for node in 0 1 2; do
    for ((attempt=0; attempt<70; attempt++)); do
        docker exec "${ids[node]}" test -s /tmp/quorumlab.jfr && break
        kill -0 "$driver_pid" 2>/dev/null || { wait "$driver_pid"; exit 1; }
        sleep .5
    done
    docker cp "${ids[node]}:/tmp/quorumlab.jfr" "$output/profile/n$node.jfr"
    jfr summary "$output/profile/n$node.jfr" > "$output/profile/n$node.summary.txt"
    jfr print --json --events jdk.FileForce,jdk.FileWrite,jdk.ExecutionSample,jdk.ThreadPark,jdk.JavaMonitorEnter,jdk.GarbageCollection \
        "$output/profile/n$node.jfr" > "$output/profile/n$node.events.json"
done
wait "$driver_pid"
trap - EXIT
python3 scripts/verify-bench.py "$output"
