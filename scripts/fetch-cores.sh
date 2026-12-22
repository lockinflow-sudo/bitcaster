#!/usr/bin/env bash
# Downloads the emulator cores (NES: FCEUmm, Game Boy/Color: Gambatte, GBA: mGBA, SNES: Snes9x, PlayStation: PCSX ReARMed) into app/src/main/jniLibs/<abi>/ and
# checks them against cores.sha256. arm64-v8a is for phones; x86_64 is for an emulator on a computer.
# See docs/cores.md for where they come from and how to update them.
set -euo pipefail
url=${CORES_URL:-https://github.com/lockinflow-sudo/bitcaster/releases/download/cores-3}
cd "$(dirname "$0")/.."
sums=$PWD/scripts/cores.sha256
libs=app/src/main/jniLibs
verify() { if command -v sha256sum >/dev/null; then sha256sum -c "$sums"; else shasum -a 256 -c "$sums"; fi; }

if [ -d "$libs" ] && (cd "$libs" && verify) >/dev/null 2>&1; then
  echo "Cores are already in place."
  exit
fi
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
while read -r _ file; do
  mkdir -p "$tmp/$(dirname "$file")"
  # Release files can't have folders, so arm64-v8a/lib.so is published as arm64-v8a-lib.so.
  curl -fsSL --retry 3 -o "$tmp/$file" "$url/${file/\//-}"
done < "$sums"
(cd "$tmp" && verify) || { echo "A core doesn't match its checksum. Nothing was installed." >&2; exit 1; }
mkdir -p "$libs"
cp -R "$tmp"/. "$libs"/
