#!/usr/bin/env bash
# Build the two arm64 libraries and their offline assets outside the standard APK.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME}/ndk/29.0.14206865}
jobs=${JOBS:-3}
core=161d8cfd7f0f7b5327a786b1db1f9cd28ab36866
frontend=8835c3098514390a271e36983957f7bb5f40abf1
work=$root/.tmp/psp-build
out=$root/.tmp/psp
mkdir -p "$work" "$out/jniLibs/arm64-v8a" "$out/assets/licenses"

# Cache only in this ignored build directory. A patch change gets a clean object tree.
checkout() {
    local repo=$1 revision=$2 dir=$3 patch=$4
    if [[ ! -d $dir/.git ]]; then
        git init -q "$dir"
        git -C "$dir" fetch --depth 1 "https://github.com/$repo.git" "$revision"
        git -C "$dir" checkout --detach FETCH_HEAD
    fi
    [[ $(git -C "$dir" rev-parse HEAD) == "$revision" ]]
    if ! git -C "$dir" apply --reverse --check "$patch" 2>/dev/null; then
        git -C "$dir" apply "$patch"
    fi
}

key() { git hash-object "$root/scripts/psp/$1.patch"; }
src=$work/ppsspp-$core-$(key core)
lrd=$work/LibretroDroid-$frontend-$(key frontend)
checkout hrydgard/ppsspp "$core" "$src" "$root/scripts/psp/core.patch"
git -C "$src" submodule update --init --jobs "$jobs" --depth 1 libretro/libretro-common \
    ext/{armips,glslang,SPIRV-Cross,rapidjson,miniupnp,zstd,cpu_features,rcheevos,libchdr,lua,freetype,nanosvg,aemu_postoffice,OpenXR-SDK,libadrenotools}
for module in armips libadrenotools; do
    git -C "$src/ext/$module" submodule update --init --depth 1
done
checkout Swordfish90/LibretroDroid "$frontend" "$lrd" "$root/scripts/psp/frontend.patch"
checkout Swordfish90/LibretroDroid "$frontend" "$lrd" "$root/scripts/cores/car-audio.patch"
git -C "$lrd" submodule update --init --jobs "$jobs" --depth 1
cmake -S "$lrd/libretrodroid/src/main/cpp" -B "$lrd/build" -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release
cmake --build "$lrd/build" -j "$jobs"
(
    cd "$src/libretro/jni"
    "$ndk/ndk-build" APP_ABI=arm64-v8a APP_PLATFORM=android-29 -j"$jobs"
)
"$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded \
    -o "$out/liblibretrodroid.so" "$lrd/build/liblibretrodroid.so"
cp "$src/libretro/libs/arm64-v8a/libretro.so" "$out/jniLibs/arm64-v8a/libppsspp_libretro_android.so"
python3 scripts/psp/assets.py "$src" "$out/assets"
python3 scripts/notices.py ppsspp "$src" "$out/assets/licenses/ppsspp.txt"
echo "Ready for ./gradlew -Ppsp :app:assembleDebug"
