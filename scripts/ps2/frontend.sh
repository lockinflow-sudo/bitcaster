#!/usr/bin/env bash
# Reuse the PSP frontend fix for LibretroDroid's large save-state buffers.
set -euo pipefail
cd "$(dirname "$0")/../.."
abi=${1:?Set ABI}
case "$abi" in arm64-v8a|x86_64) ;; *) exit 2 ;; esac
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME}/ndk/29.0.14206865}
dir=$PWD/.tmp/ps2-front
revision=8835c3098514390a271e36983957f7bb5f40abf1
patch=$PWD/scripts/psp/frontend.patch
if [[ ! -d $dir/.git ]]; then
    git init -q "$dir"
    git -C "$dir" fetch --depth 1 https://github.com/Swordfish90/LibretroDroid.git "$revision"
    git -C "$dir" checkout --detach FETCH_HEAD
fi
[[ $(git -C "$dir" rev-parse HEAD) == "$revision" ]]
if ! git -C "$dir" apply --reverse --check "$patch" 2>/dev/null; then
    git -C "$dir" apply "$patch"
fi
audio=$PWD/scripts/cores/car-audio.patch
if ! git -C "$dir" apply --reverse --check "$audio" 2>/dev/null; then
    git -C "$dir" apply "$audio"
fi
git -C "$dir" submodule update --init --depth 1
cmake -S "$dir/libretrodroid/src/main/cpp" -B "$dir/build-$abi" -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" \
    -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release
cmake --build "$dir/build-$abi" -j "${JOBS:-4}"
mkdir -p ".tmp/ps2/$abi"
"$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded \
    -o ".tmp/ps2/$abi/liblibretrodroid.so" "$dir/build-$abi/liblibretrodroid.so"
