"""Collect the license notices of the libraries compiled into the Play! and PPSSPP cores.

Usage: notices.py play|ppsspp SOURCE OUTPUT
A path that names source code contributes its comments about copyright. A missing notice stops the build.
"""
from pathlib import Path
import re
import sys

PLAY = {
    "Play!": ["License.txt"],
    "Play! CodeGen": ["deps/CodeGen/License.txt"],
    "Play! Framework": ["deps/Framework/License.txt"],
    "Nuanceur": ["deps/Nuanceur/License.txt"],
    "libchdr": ["deps/libchdr/LICENSE.txt"],
    "dr_flac": ["deps/libchdr/include/dr_libs/dr_flac.h"],
    "LZMA SDK": ["deps/libchdr/deps/lzma-24.05/LICENSE"],
    "zlib": ["deps/libchdr/deps/zlib-1.3.1/LICENSE"],
    "Zstandard": ["deps/Dependencies/zstd/LICENSE"],
    "bzip2": ["deps/Dependencies/bzip2-1.0.6/LICENSE"],
    "xxHash": ["deps/Dependencies/xxHash/LICENSE"],
    "ghc::filesystem": ["deps/Dependencies/ghc_filesystem/LICENSE"],
    "JSON for Modern C++": ["deps/Dependencies/nlohmann_json/LICENSE.MIT"],
    "SQLite": ["deps/Dependencies/sqlite-3.20.1/sqlite3.h"],
}
PPSSPP = {
    "PPSSPP": ["LICENSE.TXT"],
    "FFmpeg": ["ext/ffmpeg/COPYING.LGPLv2.1", "ext/ffmpeg/README.md"],
    "ATRAC3+ decoder, from FFmpeg (LGPL 2.1 or later)": ["ext/at3_standalone/mem.h"],
    "libkirk (GPL 3 or later. The text is under BitCaster in Licenses)": ["ext/libkirk/kirk_engine.h"],
    "xBRZ (GPL 3. The text is under BitCaster in Licenses)": ["ext/xbrz/xbrz.h"],
    "aemu_postoffice": ["ext/aemu_postoffice/LICENSE"],
    "armips": ["ext/armips/LICENSE.txt"],
    "Basis Universal (The Apache-2.0 text is under AndroidX in Licenses)":
        ["ext/basis_universal/basisu_transcoder_internal.h"],
    "CityHash": ["ext/cityhash/COPYING"],
    "cpu_features": ["ext/cpu_features/LICENSE"],
    "gason": ["ext/gason/LICENSE"],
    "glslang": ["ext/glslang/LICENSE.txt"],
    "Dear ImGui's stb libraries": ["ext/imgui/imstb_truetype.h"],
    "jpge and jpgd": ["ext/jpge/jpge.h"],
    "libadrenotools": ["ext/libadrenotools/LICENSE"],
    "libchdr": ["ext/libchdr/LICENSE.txt"],
    "LZMA SDK": ["ext/libchdr/deps/lzma-26.02/LICENSE"],
    "libdeflate": ["ext/libdeflate/COPYING"],
    "libpng": ["ext/libpng17/png.h"],
    "libzip": ["ext/libzip/zipint.h"],
    "Lua": ["ext/lua/lua.h"],
    "MiniUPnP": ["ext/miniupnp/LICENSE"],
    "OpenXR SDK": ["ext/OpenXR-SDK/LICENSE"],
    "rcheevos": ["ext/rcheevos/LICENSE"],
    "SFMT": ["ext/sfmt19937/SFMT.h"],
    "Snappy": ["ext/snappy/COPYING"],
    "SPIRV-Cross": ["ext/SPIRV-Cross/LICENSE"],
    "udis86": ["ext/udis86/LICENSE"],
    "Vulkan Memory Allocator": ["ext/vma/vk_mem_alloc.h"],
    "xxHash": ["ext/xxhash.c"],
    "zlib": ["ext/zlib/LICENSE"],
    "Zstandard": ["ext/zstd/LICENSE"],
}
CODE = {".h", ".hpp", ".c", ".cpp"}
ABOUT = re.compile(r"copyright|public domain|licen[sc]e", re.I)


def comments(text):
    """The comment blocks that state a copyright or license."""
    blocks = re.findall(r"/\*.*?\*/|(?:^[ \t]*//[^\n]*\n)+", text, re.S | re.M)
    kept = []
    for block in blocks:
        # A long manual or changelog keeps only the part around its notice.
        for part in ([block] if len(block) < 9000 else re.findall(
                r"(?:This software is available (?:as|under).*|.{0,400}(?:COPYRIGHT NOTICE|Copyright \(c\)).{0,3500})", block, re.S)[:1]):
            if ABOUT.search(part):
                kept.append("\n".join(re.sub(r"^\s*(?:/?\*+/?|//+)\s?", "", line).rstrip()
                                      for line in part.splitlines()).strip())
    return "\n\n".join(kept)


def notice(path):
    raw = path.read_text(encoding="utf-8", errors="replace").replace("\r", "")
    text = comments(raw) if path.suffix in CODE else raw.strip()
    # Two long texts are already in the app, so point to them.
    if text.startswith("Apache License"):
        return "Apache License 2.0. The text is under AndroidX, Kotlin and Oboe in Licenses."
    if text.startswith("GNU GENERAL PUBLIC LICENSE") and "Version 3" in text[:120]:
        return "GPL 3. The text is under BitCaster in Licenses."
    if not text:
        raise ValueError(f"No notice in {path}")
    return text


if __name__ == "__main__":
    core, source, output = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
    sections = {"play": PLAY, "ppsspp": PPSSPP}[core]
    body = [f"{title}\n\n" + "\n\n".join(notice(source / each) for each in paths) for title, paths in sections.items()]
    if core == "ppsspp":
        body.insert(0, Path(__file__).parent.parent.joinpath("app/src/main/assets/licenses/gpl-2.0.txt").read_text().strip())
    output.write_text(("\n\n" + "=" * 40 + "\n\n").join(body) + "\n")
