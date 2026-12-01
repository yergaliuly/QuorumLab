#!/usr/bin/env bash
# Explicit user-local toolchain setup for the external validation executable; never changes global PATH.
set -euo pipefail
version=go1.27.4
expected=7226736c2339719cda28fbf3a54d71aa63bcefe376e98cef00034268dab24840
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 ]] || { printf 'This bootstrap supports Linux x86_64 only.\n' >&2; exit 2; }
toolchains="$HOME/.local/share/quorumlab/toolchains"
destination="$toolchains/$version"
if [[ -x "$destination/bin/go" ]]; then
    "$destination/bin/go" version
    exit 0
fi
[[ ! -e "$destination" ]] || { printf 'Refusing to overwrite %s\n' "$destination" >&2; exit 2; }
mkdir -p -- "$toolchains"
staging="$(mktemp -d "$toolchains/.download-XXXXXXXX")"
archive="$staging/$version.linux-amd64.tar.gz"
curl --fail --location --silent --show-error --retry 2 "https://go.dev/dl/$version.linux-amd64.tar.gz" --output "$archive"
printf '%s  %s\n' "$expected" "$archive" | sha256sum --check
tar -xzf "$archive" -C "$staging"
[[ "$("$staging/go/bin/go" version)" == "go version $version linux/amd64" ]] || { printf 'Unexpected toolchain version\n' >&2; exit 2; }
# Both paths are known directories below the dedicated user-local toolchain root.
mv -T --no-clobber -- "$staging/go" "$destination"
"$destination/bin/go" version
printf 'Toolchain: %s\nVerified download retained: %s\n' "$destination" "$archive"
