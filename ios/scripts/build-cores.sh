#!/usr/bin/env bash
set -euo pipefail

# BitCaster Apple core build script
# Builds exact upstream libretro commits specified in docs/cores.md.
# Never commit built binaries (ios/.cores-build, ios/Cores, ios/Frameworks/*.xcframework are gitignored).

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
BUILD_ROOT="${IOS_DIR}/.cores-build"
MACOS_OUT="${IOS_DIR}/Cores/macos"
IOS_OUT="${IOS_DIR}/Frameworks"
PATCH_DIR="${SCRIPT_DIR}/patches"

# Exact commits from docs/cores.md
FCEUMM_REPO="https://github.com/libretro/libretro-fceumm.git"
FCEUMM_COMMIT="fb919fb6fa881aaa6279b765d480220579e5c606"

GAMBATTE_REPO="https://github.com/libretro/gambatte-libretro.git"
GAMBATTE_COMMIT="b14881d382d251c75dcf465ccc9e0f1e1bb39ca9"

NPROC="$(sysctl -n hw.ncpu 2>/dev/null || echo 4)"

BUILD_MACOS=0
BUILD_IOS=0
CLEAN=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [--macos] [--ios] [--clean]

Options:
  --macos    Build host macOS dylibs into ios/Cores/macos/
  --ios      Build iOS device (arm64) + simulator (arm64, x86_64) XCFrameworks into ios/Frameworks/
             (Requires full Xcode with iOS SDK installed)
  --clean    Remove intermediate build artifacts before building
  -h, --help Show this help message
EOF
}

if [[ $# -eq 0 ]]; then
    BUILD_MACOS=1
fi

while [[ $# -gt 0 ]]; do
    case "$1" in
        --macos) BUILD_MACOS=1; shift ;;
        --ios) BUILD_IOS=1; shift ;;
        --clean) CLEAN=1; shift ;;
        -h|--help) usage; exit 0 ;;
        *) echo "Unknown option: $1" >&2; usage; exit 1 ;;
    esac
done

fetch_repo() {
    local name="$1"
    local repo="$2"
    local commit="$3"
    local dir="${BUILD_ROOT}/${name}"

    mkdir -p "${BUILD_ROOT}"

    if [[ -d "${dir}/.git" ]]; then
        local current
        current="$(git -C "${dir}" rev-parse HEAD 2>/dev/null || true)"
        if [[ "${current}" == "${commit}" ]]; then
            echo "==> ${name}: already at pinned commit ${commit}"
            git -C "${dir}" reset --hard "${commit}" >/dev/null
            git -C "${dir}" clean -fdx >/dev/null
            apply_patches "${name}" "${dir}"
            return 0
        fi
    fi

    echo "==> Fetching ${name} at ${commit}..."
    rm -rf "${dir}"
    mkdir -p "${dir}"
    git -C "${dir}" init -q
    git -C "${dir}" remote add origin "${repo}"
    git -C "${dir}" fetch --depth 1 origin "${commit}"
    git -C "${dir}" checkout -q --force FETCH_HEAD

    local actual
    actual="$(git -C "${dir}" rev-parse HEAD)"
    if [[ "${actual}" != "${commit}" ]]; then
        echo "ERROR: ${name} checked out ${actual}, expected ${commit}" >&2
        exit 1
    fi

    apply_patches "${name}" "${dir}"
}

apply_patches() {
    local name="$1"
    local dir="$2"
    if [[ -d "${PATCH_DIR}/${name}" ]]; then
        shopt -s nullglob
        for patch in "${PATCH_DIR}/${name}"/*.patch; do
            echo "==> Applying patch $(basename "${patch}") to ${name}"
            git -C "${dir}" apply "${patch}"
        done
        shopt -u nullglob
    fi
}

build_macos_core() {
    local name="$1"
    local src_dir="${BUILD_ROOT}/${name}"
    local makefile="$2"
    local built_dylib="$3"
    local out_dylib="$4"

    echo "==> Building ${name} for macOS ($(uname -m))..."
    mkdir -p "${MACOS_OUT}"

    local extra_args=()
    if [[ "$(uname -m)" == "arm64" ]]; then
        extra_args+=("ARCH=arm64")
    fi

    make -C "${src_dir}" -f "${makefile}" platform=osx "${extra_args[@]}" clean >/dev/null 2>&1 || true
    make -C "${src_dir}" -f "${makefile}" platform=osx "${extra_args[@]}" -j"${NPROC}"

    if [[ ! -f "${src_dir}/${built_dylib}" ]]; then
        echo "ERROR: Expected built library ${src_dir}/${built_dylib} not found" >&2
        exit 1
    fi

    cp "${src_dir}/${built_dylib}" "${MACOS_OUT}/${out_dylib}"
    install_name_tool -id "@rpath/${out_dylib}" "${MACOS_OUT}/${out_dylib}"
    codesign --force --sign - "${MACOS_OUT}/${out_dylib}" 2>/dev/null || true
    echo "    Built: ${MACOS_OUT}/${out_dylib} ($(file -b "${MACOS_OUT}/${out_dylib}"))"
}

make_ios_framework() {
    local fw_name="$1"
    local bundle_id="$2"
    local dylib_path="$3"
    local out_fw="$4"
    local min_ios="$5"

    rm -rf "${out_fw}"
    mkdir -p "${out_fw}"
    cp "${dylib_path}" "${out_fw}/${fw_name}"
    install_name_tool -id "@rpath/${fw_name}.framework/${fw_name}" "${out_fw}/${fw_name}"

    cat > "${out_fw}/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleExecutable</key>
    <string>${fw_name}</string>
    <key>CFBundleIdentifier</key>
    <string>${bundle_id}</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>${fw_name}</string>
    <key>CFBundlePackageType</key>
    <string>FMWK</string>
    <key>CFBundleShortVersionString</key>
    <string>1.0</string>
    <key>CFBundleVersion</key>
    <string>1</string>
    <key>MinimumOSVersion</key>
    <string>${min_ios}</string>
</dict>
</plist>
PLIST
}

build_ios_core() {
    local name="$1"
    local src_dir="${BUILD_ROOT}/${name}"
    local makefile="$2"
    local target_base="$3"
    local fw_name="$4"
    local bundle_id="$5"
    local min_ios="16.0"

    local ios_sdk sim_sdk
    ios_sdk="$(xcrun --sdk iphoneos --show-sdk-path 2>/dev/null || true)"
    sim_sdk="$(xcrun --sdk iphonesimulator --show-sdk-path 2>/dev/null || true)"
    if [[ -z "${ios_sdk}" || -z "${sim_sdk}" ]]; then
        echo "ERROR: Full Xcode with iOS SDK is required for --ios builds." >&2
        exit 1
    fi

    local stage="${BUILD_ROOT}/ios-stage-${name}"
    rm -rf "${stage}"
    mkdir -p "${stage}" "${IOS_OUT}"

    # 1. iphoneos arm64 dynamic library
    echo "==> Building ${name} for iphoneos (arm64)..."
    make -C "${src_dir}" -f "${makefile}" clean >/dev/null 2>&1 || true
    make -C "${src_dir}" -f "${makefile}" \
        platform=ios-arm64 \
        IOSSDK="${ios_sdk}" \
        -j"${NPROC}"
    local ios_dylib
    ios_dylib="$(ls "${src_dir}/${target_base}"*.dylib 2>/dev/null | head -n 1)"
    if [[ -z "${ios_dylib}" ]]; then
        echo "ERROR: iphoneos dylib not produced for ${name}" >&2
        exit 1
    fi
    cp "${ios_dylib}" "${stage}/${target_base}_ios_arm64.dylib"

    # 2. iphonesimulator arm64 + x86_64 dynamic libraries
    for sim_arch in arm64 x86_64; do
        echo "==> Building ${name} for iphonesimulator (${sim_arch})..."
        make -C "${src_dir}" -f "${makefile}" clean >/dev/null 2>&1 || true
        make -C "${src_dir}" -f "${makefile}" \
            platform=osx \
            CROSS_COMPILE=1 \
            LIBRETRO_APPLE_PLATFORM="${sim_arch}-apple-ios${min_ios}-simulator" \
            LIBRETRO_APPLE_ISYSROOT="${sim_sdk}" \
            -j"${NPROC}"
        local sim_dylib
        sim_dylib="$(ls "${src_dir}/${target_base}"*.dylib 2>/dev/null | head -n 1)"
        if [[ -z "${sim_dylib}" ]]; then
            echo "ERROR: iphonesimulator (${sim_arch}) dylib not produced for ${name}" >&2
            exit 1
        fi
        cp "${sim_dylib}" "${stage}/${target_base}_sim_${sim_arch}.dylib"
    done

    lipo -create \
        "${stage}/${target_base}_sim_arm64.dylib" \
        "${stage}/${target_base}_sim_x86_64.dylib" \
        -output "${stage}/${target_base}_sim_universal.dylib"

    # 3. Wrap into frameworks and assemble XCFramework
    make_ios_framework "${fw_name}" "${bundle_id}" \
        "${stage}/${target_base}_ios_arm64.dylib" \
        "${stage}/iphoneos/${fw_name}.framework" "${min_ios}"
    make_ios_framework "${fw_name}" "${bundle_id}" \
        "${stage}/${target_base}_sim_universal.dylib" \
        "${stage}/iphonesimulator/${fw_name}.framework" "${min_ios}"

    local xcfw="${IOS_OUT}/${fw_name}.xcframework"
    rm -rf "${xcfw}"
    xcodebuild -create-xcframework \
        -framework "${stage}/iphoneos/${fw_name}.framework" \
        -framework "${stage}/iphonesimulator/${fw_name}.framework" \
        -output "${xcfw}"

    echo "    Built: ${xcfw}"
}

if [[ "${CLEAN}" -eq 1 ]]; then
    echo "==> Cleaning build directories..."
    rm -rf "${BUILD_ROOT}" "${MACOS_OUT}" "${IOS_OUT}"/*.xcframework
fi

fetch_repo "libretro-fceumm" "${FCEUMM_REPO}" "${FCEUMM_COMMIT}"
fetch_repo "gambatte-libretro" "${GAMBATTE_REPO}" "${GAMBATTE_COMMIT}"

if [[ "${BUILD_MACOS}" -eq 1 ]]; then
    build_macos_core "libretro-fceumm" "Makefile.libretro" "fceumm_libretro.dylib" "libfceumm_libretro.dylib"
    build_macos_core "gambatte-libretro" "Makefile.libretro" "gambatte_libretro.dylib" "libgambatte_libretro.dylib"
    echo "==> macOS cores ready in ${MACOS_OUT}"
fi

if [[ "${BUILD_IOS}" -eq 1 ]]; then
    build_ios_core "libretro-fceumm" "Makefile.libretro" "fceumm_libretro" "FCEUmmCore" "dev.bitcaster.core.fceumm"
    build_ios_core "gambatte-libretro" "Makefile.libretro" "gambatte_libretro" "GambatteCore" "dev.bitcaster.core.gambatte"
    echo "==> iOS XCFrameworks ready in ${IOS_OUT}"
fi
