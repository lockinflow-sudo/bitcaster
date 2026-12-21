#!/usr/bin/env bash
# Builds both versions of Robot Hop into demo/. Needs Python 3, cc65 (ca65, ld65) and RGBDS (rgbasm, rgblink, rgbfix).
set -euo pipefail
cd "$(dirname "$0")"
python3 -B art.py
ca65 nes.s -o build/nes.o
ld65 -C nes.cfg build/nes.o -o "../Robot Hop.nes"
rgbasm -o build/gbc.o gbc.asm
rgblink -p 0 -o "../Robot Hop.gbc" build/gbc.o
rgbfix -p 0 -f hg "../Robot Hop.gbc"
ls -l ../*.nes ../*.gbc
