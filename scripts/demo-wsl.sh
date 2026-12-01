#!/usr/bin/env bash
# Run in a verified ext4 snapshot. Keeps the server in the foreground for a human reviewer.
set -euo pipefail
if (( $# < 1 || $# > 2 )); then printf 'Usage: bash scripts/demo-wsl.sh NEW_OUTPUT_DIRECTORY [port, default8787]\n' >&2; exit 2; fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
[[ "$(findmnt -n -o FSTYPE -T "$root")" == ext4 && -f ../source.sha256 && -f ../environment.txt ]] || { printf 'Use the source snapshot printed by scripts/test-wsl.sh.\n' >&2; exit 2; }
[[ -f ../build-passed.sha256 ]] || { printf 'Snapshot build has not passed or is still running. Wait for scripts/test-wsl.sh to finish successfully.\n' >&2; exit 2; }
(cd .. && sha256sum --quiet --check build-passed.sha256)
sha256sum --quiet --check ../source.sha256
[[ ! -e "$1" ]] || { printf 'Output already exists; choose a new directory.\n' >&2; exit 2; }
for suffix in source.sha256 environment.txt; do
    [[ ! -e "$1-$suffix" ]] || { printf 'Provenance output already exists.\n' >&2; exit 2; }
done
docker info >/dev/null
node_home="${QUORUMLAB_NODE_HOME:-$HOME/.local/share/quorumlab/toolchains/node-v24.22.1}"
[[ -x "$node_home/bin/node" ]] || { printf 'Run scripts/setup-showcase-node.sh or set QUORUMLAB_NODE_HOME.\n' >&2; exit 2; }
[[ "$("$node_home/bin/node" --version)" == v24.22.1 ]] || { printf 'Node24.22.1 required.\n' >&2; exit 2; }
export PATH="$node_home/bin:$PATH"
(cd quorum-dashboard && npm ci --ignore-scripts --no-fund --no-audit && npm test && npm run build)
# Rebuild the actual Go model from this snapshot, never reuse a different source's binary.
bash scripts/test-porcupine.sh
checker="$root/validation/porcupine/build/quorumlab-porcupine"
./gradlew --no-daemon --no-build-cache --console=plain :quorum-lab:installDist :quorum-node:installDist
docker build --tag quorumlab:local --file deploy/Dockerfile quorum-node/build/install/quorum-node
mkdir -p -- "$1"
output="$(realpath -e -- "$1")"
cp -- ../source.sha256 "$output-source.sha256"
cp -- ../environment.txt "$output-environment.txt"
commit="$(awk -F': ' '/^Source HEAD: / { print $2; exit }' ../environment.txt)"
printf '\nOpen http://127.0.0.1:%s in your browser, then click full demo. Ctrl+C closes owned containers.\n' "${2:-8787}"
export JAVA_OPTS="-Dquorumlab.externalChecker=$checker -Dquorumlab.networkReports=$output-clusters"
exec quorum-lab/build/install/quorum-lab/bin/quorum-lab \
    --port "${2:-8787}" --ui "$root/quorum-dashboard/dist" \
    --regressions "$root/quorum-lab/build/install/quorum-lab/regressions" \
    --evidence "$root/quorum-lab/build/install/quorum-lab/evidence" --output "$output" --source "$commit (source manifest retained alongside output)"
