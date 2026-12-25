#!/usr/bin/env bash
# Builds the five standard BitCaster arm64-v8a libretro cores and the patched LibretroDroid
# native library into .tmp/cores/ using the pinned revisions from docs/cores.md.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME}/ndk/29.0.14206865}
strip_bin=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
jobs=${JOBS:-$(nproc 2>/dev/null || echo 4)}

work=$root/.tmp/cores-build
out=$root/.tmp/cores
mkdir -p "$work" "$out/jniLibs/arm64-v8a"

checkout() {
    local repo=$1 revision=$2 dir=$3 patch=${4:-}
    if [[ ! -d $dir/.git ]]; then
        git init -q "$dir"
        git -C "$dir" fetch --depth 1 "https://github.com/$repo.git" "$revision"
        git -C "$dir" checkout --detach FETCH_HEAD
    fi
    [[ $(git -C "$dir" rev-parse HEAD) == "$revision" ]]
    if [[ -n $patch ]] && ! git -C "$dir" apply --reverse --check "$patch" 2>/dev/null; then
        git -C "$dir" apply "$patch"
    fi
}

# Common size + speed flags for Android 10+ (API 29) arm64-v8a:
# - HAVE_NO_LANGEXTRA drops multi-language RetroArch option UI tables never shown in BitCaster.
# - android-29 + android+relr packs dynamic relocations (~99% smaller relocation tables).
# - gc-sections + icf=safe + ThinLTO trims dead code while keeping 16 KiB page alignment.
# - 8/16-bit & GBA cores use -Os (already <5% CPU on arm64, avoids -O3 opcode-table bloat);
#   PS1 (pcsx_rearmed) keeps -O3 for CPU headroom.
base_cflags="-flto=thin -DHAVE_NO_LANGEXTRA -ffunction-sections -fdata-sections -fno-unwind-tables -fno-asynchronous-unwind-tables -g0"
size_cflags="-Os $base_cflags"
speed_cflags="-O3 $base_cflags"
common_ldflags="-flto=thin -Wl,--gc-sections,--icf=safe,-O2,-z,max-page-size=16384,--pack-dyn-relocs=android+relr"

echo "==> Building patched LibretroDroid (0.14.0 + serializeState/serializeSRAM leak fix)"
lrd=$work/LibretroDroid
checkout Swordfish90/LibretroDroid 8835c3098514390a271e36983957f7bb5f40abf1 "$lrd" "$root/scripts/cores/frontend.patch"
checkout Swordfish90/LibretroDroid 8835c3098514390a271e36983957f7bb5f40abf1 "$lrd" "$root/scripts/cores/car-audio.patch"
git -C "$lrd" submodule update --init --jobs "$jobs" --depth 1
cmake -S "$lrd/libretrodroid/src/main/cpp" -B "$lrd/build" -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release
cmake --build "$lrd/build" -j "$jobs"
"$strip_bin" --strip-unneeded -o "$out/liblibretrodroid.so" "$lrd/build/liblibretrodroid.so"

build_ndk_core() {
    local name=$1 repo=$2 rev=$3 jni_dir=$4 so_name=$5 cflags=$6
    local dir=$work/$name
    echo "==> Building $name ($so_name)"
    checkout "$repo" "$rev" "$dir"
    (
        cd "$dir/$jni_dir"
        "$ndk/ndk-build" -B APP_ABI=arm64-v8a APP_PLATFORM=android-29 \
            APP_CFLAGS="$cflags" \
            APP_CPPFLAGS="$cflags" \
            APP_LDFLAGS="$common_ldflags" \
            -j"$jobs"
    )
    local built
    built="$(dirname "$dir/$jni_dir")/libs/arm64-v8a/libretro.so"
    "$strip_bin" --strip-unneeded -o "$out/jniLibs/arm64-v8a/$so_name" "$built"
}

build_ndk_core fceumm libretro/libretro-fceumm fb919fb6fa881aaa6279b765d480220579e5c606 \
    jni libfceumm_libretro_android.so "$size_cflags"

build_ndk_core gambatte libretro/gambatte-libretro b14881d382d251c75dcf465ccc9e0f1e1bb39ca9 \
    libgambatte/libretro/jni libgambatte_libretro_android.so "$size_cflags"

build_ndk_core snes9x libretro/snes9x af870e0e46e02c64818d02db221040cc06d4aafc \
    libretro/jni libsnes9x_libretro_android.so "$size_cflags"

build_ndk_core pcsx_rearmed libretro/pcsx_rearmed e18c57469424764a191275868fa292da5899cb42 \
    jni libpcsx_rearmed_libretro_android.so "$speed_cflags"

echo "==> Building mgba (libmgba_libretro_android.so)"
mgba=$work/mgba
checkout libretro/mgba 0756cfb071bf1031b60777cfa02efa360a015c32 "$mgba"
cmake -S "$mgba" -B "$mgba/build-arm64" -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_LIBRETRO=ON -DBUILD_SDL=OFF -DBUILD_QT=OFF -DM_CORE_GBA=ON -DM_CORE_GB=ON \
    -DENABLE_DEBUGGERS=OFF -DENABLE_SCRIPTING=OFF \
    -DUSE_SQLITE3=OFF -DUSE_PNG=OFF -DUSE_LIBZIP=OFF -DUSE_MINIZIP=OFF -DUSE_ZLIB=OFF -DUSE_LZMA=OFF \
    -DBUILD_GL=OFF -DBUILD_GLES2=OFF -DBUILD_GLES3=OFF \
    -DCMAKE_C_FLAGS="$size_cflags" \
    -DCMAKE_SHARED_LINKER_FLAGS="$common_ldflags"
cmake --build "$mgba/build-arm64" --target mgba_libretro -j "$jobs"
"$strip_bin" --strip-unneeded -o "$out/jniLibs/arm64-v8a/libmgba_libretro_android.so" \
    "$mgba/build-arm64/mgba_libretro.so"

echo "==> Done. Built libraries in $out:"
ls -lh "$out/liblibretrodroid.so" "$out/jniLibs/arm64-v8a/"
