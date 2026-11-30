#!/usr/bin/env bash
# Fetch the native sources the receiver builds from, at the commits the upstream receiver
# (jqssun/android-airplay-server) pins. Re-run after changing a pin; it is idempotent.
# Usage: shieldos/airplay/fetch-deps.sh
set -euo pipefail
cd "$(dirname "$0")/app/src/main/cpp/third_party"

fetch() { # name url commit
    local name=$1 url=$2 commit=$3
    if [ ! -d "$name/.git" ]; then
        git init -q "$name"
        git -C "$name" remote add origin "$url"
    fi
    if [ "$(git -C "$name" rev-parse -q --verify HEAD 2>/dev/null)" != "$commit" ]; then
        echo "fetching $name @ ${commit:0:12}"
        git -C "$name" fetch -q --depth 1 origin "$commit"
        git -C "$name" checkout -q --force FETCH_HEAD
    fi
}

fetch UxPlay        https://github.com/FDH2/UxPlay.git                 df67c212a433cf6dda3676dd40c097900d24e645
fetch libplist      https://github.com/libimobiledevice/libplist.git   f41b1ea67045e0c09339974d83e389972d84f166
fetch openssl-cmake https://github.com/viaduck/openssl-cmake.git       4edd36a8dab5f85a8f92650b5bdf6e0cab13aab8
fetch ffmpeg        https://github.com/FFmpeg/FFmpeg.git               38b88335f99e76ed89ff3c93f877fdefce736c13
echo "third_party ready"
