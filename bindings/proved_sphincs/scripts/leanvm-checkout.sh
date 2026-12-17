#!/bin/sh
# Print the root of the leanVM checkout that cargo fetched for the revision Cargo.toml pins: every
# leanVM crate of this workspace is built from it, and it holds formal/, whose assembly
# bindings/proved_sphincs links on Linux. (In leanVM's own tree that directory is the repository's.)
set -eu

repo_dir=$(CDPATH= cd -- "$(dirname -- "$0")/../../.." && pwd)
# --offline: by the time this runs, cargo has fetched the checkout it names. --filter-platform keeps
# the resolve to the platform being built, whose packages cargo has fetched as well; a build script
# has TARGET, and a check on the host uses the host's triple.
platform=${TARGET:-$(rustc -vV | sed -n 's/^host: //p')}
# Whitespace between tokens dropped, so the search works on compact and indented output alike.
manifest=$("${CARGO:-cargo}" metadata --format-version 1 --offline --filter-platform "$platform" \
    --manifest-path "$repo_dir/Cargo.toml" | tr -d ' \n\t\r' | awk '
    # The package record of lean_vm starts with its name and version, as no dependency record does,
    # and its manifest_path is the first one after that start.
    BEGIN { start = "{\"name\":\"lean_vm\",\"version\":\""; key = "\"manifest_path\":\"" }
    {
        at = index($0, start)
        if (at == 0) exit
        rest = substr($0, at + length(start))
        path = substr(rest, index(rest, key) + length(key))
        print substr(path, 1, index(path, "\"") - 1)
    }')
if [ -z "$manifest" ]; then
    echo "cannot name lean_vm's checkout for $platform: is the workspace resolved? (cargo fetch)" >&2
    exit 1
fi
CDPATH= cd -- "$(dirname -- "$manifest")/../.." && pwd
