#!/usr/bin/env bash
# Experimental Play! libretro core. Output stays outside BitCaster's APK.
set -euo pipefail
cd "$(dirname "$0")/.."
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME}/ndk/29.0.14206865}
abi=${1:-arm64-v8a}
jobs=${JOBS:-4}
case "$abi" in
    arm64-v8a) tune="-flto=thin -mtune=cortex-a76"; link="-flto=thin -Wl,--thinlto-jobs=$jobs" ;;
    # Keep the emulator build quick to relink while testing frontend changes.
    x86_64) tune="-mtune=generic"; link="" ;;
    *) echo 'Expected arm64-v8a or x86_64' >&2; exit 2 ;;
esac
revision=fcca0c4ad8dc6cbc4f182194a067247a9c564f7c
src=$PWD/.tmp/play
build=$PWD/.tmp/ps2-build-$abi
out=$PWD/.tmp/ps2/$abi
mkdir -p "$out"
if [[ ! -d $src/.git ]]; then
    git init -q "$src"
    git -C "$src" fetch --depth 1 https://github.com/jpd002/Play-.git "$revision"
    git -C "$src" checkout --detach FETCH_HEAD
fi
[[ $(git -C "$src" rev-parse HEAD) == "$revision" ]] || { echo 'Unexpected Play! revision' >&2; exit 1; }
git -C "$src" submodule update --init --depth 1 --jobs "$jobs" -- deps/{CodeGen,Dependencies,Framework,Nuanceur,libchdr}
git -C "$src/deps/Dependencies" submodule update --init --depth 1 --jobs "$jobs" -- ghc_filesystem xxHash zlib zstd
# The upstream VM source uses CRLF. Keep our patch in LF like the rest of this repo.
sed -i 's/\r$//' "$src/Source/PS2VM.cpp"
for patch in "$PWD"/scripts/ps2/{core,audio,display}.patch; do
    if ! git -C "$src" apply --reverse --check "$patch" 2>/dev/null; then
        git -C "$src" apply "$patch"
    fi
done
if ! cmp -s scripts/ps2/FieldOffset.h "$src/Source/gs/FieldOffset.h"; then
    cp scripts/ps2/FieldOffset.h "$src/Source/gs/"
fi
cmake -S "$src" -B "$build" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DBUILD_PLAY=OFF -DBUILD_TESTS=OFF -DBUILD_LIBRETRO_CORE=ON -DENABLE_AMAZON_S3=OFF \
    -DCMAKE_CXX_FLAGS_RELEASE="-O3 -DNDEBUG -fvisibility-inlines-hidden $tune" \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--gc-sections,--icf=safe,--exclude-libs,ALL $link"
cmake --build "$build" --target play_libretro -j "$jobs"
"$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded \
    -o "$out/libplay_libretro_android.so" "$build/Source/ui_libretro/play_libretro_android.so"
python3 scripts/notices.py play "$src" .tmp/ps2/License.txt
scripts/ps2/frontend.sh "$abi"
