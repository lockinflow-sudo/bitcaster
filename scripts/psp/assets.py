"""Package only PPSSPP's game-facing assets, without timestamps or directory entries."""
from hashlib import sha256
from pathlib import Path
import sys
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

source, dest = map(Path, sys.argv[1:])
assets = source / "assets"
pack = dest / "psp.zip"
patterns = ("compat.ini", "langregion.ini", "lang/en_US.ini", "flash0/font/*.pgf",
            "ppge_atlas.meta", "ppge_atlas.zim", "shaders/*")
with ZipFile(pack, "w") as archive:
    for pattern in patterns:
        files = sorted(path for path in assets.glob(pattern) if path.is_file())
        if not files:
            raise FileNotFoundError(pattern)
        for path in files:
            name = path.relative_to(assets).as_posix()
            archive.writestr(ZipInfo(name), path.read_bytes(), ZIP_DEFLATED)
(dest / "psp.version").write_text(sha256(pack.read_bytes()).hexdigest())
notices = ("LICENSE.TXT", "ext/ffmpeg/COPYING.LGPLv2.1", "ext/ffmpeg/README.md")
(dest / "licenses").mkdir(exist_ok=True)
gpl = Path("app/src/main/assets/licenses/gpl-2.0.txt").read_text()
(dest / "licenses/ppsspp.txt").write_text(gpl + "\n\n" + "\n\n".join(
    (source / item).read_text() for item in notices))
