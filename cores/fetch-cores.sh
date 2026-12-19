#!/bin/bash
# Clone the libretro cores at the pinned commits (cores.lock) and apply CrossBar's patches (patches/).
set -e
cd "$(dirname "$0")"
grep -v '^#' cores.lock | while read -r name url commit; do
    [ -n "$name" ] || continue
    if [ ! -d "$name/.git" ]; then
        git init -q "$name"
        git -C "$name" remote add origin "$url"
    fi
    git -C "$name" fetch -q --depth 1 origin "$commit"
    git -C "$name" checkout -q -f "$commit"
    git -C "$name" apply "../patches/$name.patch"
    echo "$name @ ${commit:0:7} + patches/$name.patch"
done
