#!/usr/bin/env bash
# Negative regression: a failing external checker must preserve an explicit INCOMPLETE artifact set.
set -euo pipefail
(( $# == 1 )) || { printf 'Usage from verified Linux snapshot: bash scripts/test-bench-failure.sh NEW_OUTPUT_DIRECTORY\n' >&2; exit 2; }
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
[[ -f ../source.sha256 && -f ../environment.txt ]] || { printf 'A scripts/test-wsl.sh snapshot is required.\n' >&2; exit 2; }
[[ ! -e "$1" ]] || { printf 'Output already exists.\n' >&2; exit 2; }
sha256sum --quiet --check ../source.sha256
commit="$(awk -F': ' '/^Source HEAD: / { print $2; exit }' ../environment.txt)"
if bash quorum-bench/build/install/quorum-bench/bin/quorum-bench \
    --output "$1" --matrix smoke --warmup-ms 0 --duration-ms 100 --seed 20261201 --budget-seconds 30 \
    --commit "$commit" --checker /bin/false --source-manifest "$root/../source.sha256" --label negative-artifact-probe; then
    printf 'ERROR: checker failure was accepted\n' >&2
    exit 1
fi
python3 - "$1" <<'PY'
import json, pathlib, sys
root = pathlib.Path(sys.argv[1])
report = json.loads((root / 'summary.json').read_text())
assert report['status'] == 'INCOMPLETE', report
assert 'Independent history check failed' in report['failure'], report
assert list(root.glob('*/operations.csv'))
measurements = list(root.glob('*/measurement.json'))
assert len(measurements) == 1, 'Checker failure lost the exact measurement window'
measurement = json.loads(measurements[0].read_text())
assert measurement['windowEndNanos'] - measurement['windowStartNanos'] == 100_000_000
assert 'externalChecker' not in measurement, 'Unvalidated data cannot claim a verdict'
assert list(root.glob('*/lab/*/all-observed.history.json'))
assert (root / 'artifacts.sha256').is_file()
print('PASS: failed checker preserved INCOMPLETE, cause, raw history/operations, exact measurement window and checksums')
PY
