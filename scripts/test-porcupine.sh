#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
go_bin="${QUORUMLAB_GO:-$HOME/.local/share/quorumlab/toolchains/go1.27.4/bin/go}"
[[ -x "$go_bin" ]] || { printf 'Missing Go; run scripts/setup-validation-go.sh or set QUORUMLAB_GO to Go1.27.4.\n' >&2; exit 2; }
[[ "$("$go_bin" version)" == 'go version go1.27.4 linux/amd64' ]] || { printf 'Go1.27.4 linux/amd64 is required for this gate.\n' >&2; exit 2; }
cd "$root/validation/porcupine"
"$go_bin" mod verify
"$go_bin" test -count=1 ./...
mkdir -p build
"$go_bin" build -trimpath -o build/quorumlab-porcupine .
checker="$root/validation/porcupine/build/quorumlab-porcupine"
cd "$root"
./gradlew --no-daemon --no-build-cache --console=plain :quorum-integration:externalTest "-PexternalChecker=$checker"
