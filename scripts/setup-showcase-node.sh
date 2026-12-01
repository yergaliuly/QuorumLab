#!/usr/bin/env bash
# User-local build toolchain; no global PATH or system Node installation changes.
set -euo pipefail
version=v24.22.1
expected=6c172a9ab6718f7b801fb5a7bd486af2ee5e32758086a04b84fcce2aa77095e6
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 ]] || { printf 'Bootstrap supports Linux x86_64.\n' >&2; exit 2; }
toolchains="$HOME/.local/share/quorumlab/toolchains"
destination="$toolchains/node-$version"
if [[ -x "$destination/bin/node" ]]; then "$destination/bin/node" --version; exit 0; fi
[[ ! -e "$destination" ]] || { printf 'Refusing to overwrite %s\n' "$destination" >&2; exit 2; }
mkdir -p -- "$toolchains"
staging="$(mktemp -d "$toolchains/.node-download-XXXXXXXX")"
archive="$staging/node-$version-linux-x64.tar.xz"
curl --fail --location --silent --show-error --retry 2 "https://nodejs.org/dist/$version/node-$version-linux-x64.tar.xz" --output "$archive"
printf '%s  %s\n' "$expected" "$archive" | sha256sum --check
tar -xJf "$archive" -C "$staging"
[[ "$("$staging/node-$version-linux-x64/bin/node" --version)" == "$version" ]] || exit 2
mv -T --no-clobber -- "$staging/node-$version-linux-x64" "$destination"
printf 'Toolchain: %s\nVerified download retained: %s\n' "$destination" "$archive"
