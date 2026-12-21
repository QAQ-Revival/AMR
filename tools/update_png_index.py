"""Generate exact loose-PNG signatures using decoded stock texture records from QAQR.

Rows: [logicalBundle, sourceLabel, [[target, "WxH:sha256(RGBA)", format, pathId,
optionalCombinedSignature], ...]]. Input is a numeric JSONL scan of unmodified game
bundles. A split texture contributes only its combined signature.
"""
import hashlib
import json
from pathlib import Path
import re
import sys


def records(path):
    for line in path.read_text(encoding="utf-8").splitlines():
        bundle, source, entries = json.loads(line)
        bundle = bundle.lower()
        if source == "ERR" or not bundle.startswith(("chararts/", "skinpack/")):
            continue
        for row in entries:
            if len(row) < 4 or not row[0].lower().endswith(".png"):
                continue
            name = row[0][:-4].lower().replace("@", "_").replace("#", "_").removeprefix("illust_")
            if not re.fullmatch(r"(?:build_|front_|back_)?char_\d+_[a-z0-9]+(?:_[a-z0-9_+-]+)?", name):
                continue
            signature = row[4] if len(row) >= 5 else row[1]
            if not re.fullmatch(r"\d+x\d+:[a-f0-9]{64}", signature):
                raise ValueError("Invalid RGBA signature")
            yield hashlib.sha256(f"{bundle}\0{name}\0{signature}".encode()).digest()[:16]


if __name__ == "__main__":
    keys = sorted({key for source in sys.argv[1:] for key in records(Path(source))})
    if not keys:
        raise SystemExit("Pass an original game JSONL scan")
    target = Path(__file__).resolve().parents[1] / "app/src/main/assets/stock_png.bin"
    target.write_bytes(b"".join(keys))
    print(f"{len(keys)} signatures, {target.stat().st_size} bytes")
