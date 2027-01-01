#!/usr/bin/env python3
"""Check the optional Automix data in APKs and the desktop application JAR."""
import argparse
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

MODELS = {
    "beat_this_int8.onnx": (4533348, "bdcaf35b25582c6d6430e5b9d05e0a87cd3b0785ca9a3a53b40d329dff35d009"),
    "vocals_umxhq_int8.onnx": (9054206, "a2be987b55a29bc149d3a6ae99b08175d81f85ee292a8ea21f96c3a473bc94cb"),
}


def verify(path, bundled):
    desktop = path.suffix == ".jar"
    with ZipFile(path) as package:
        size = 0
        for name, (length, digest) in MODELS.items():
            entry = ("models/" if desktop else "assets/") + name
            expected = bundled and (not desktop or name == "beat_this_int8.onnx")
            if (entry in package.namelist()) != expected:
                raise SystemExit(f"{path.name}: expected {entry} to be {'present' if expected else 'absent'}")
            if expected:
                meta = package.getinfo(entry)
                if meta.file_size != length or sha256(package.read(entry)).hexdigest() != digest:
                    raise SystemExit(f"{path.name}: invalid {name}")
                size += meta.compress_size
        print(f"{path.name}: {path.stat().st_size:,} package bytes, {size:,} compressed Automix bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundled", action="store_true", help="Check a build made with -Pcosmotune.bundleAudioModels=true")
    parser.add_argument("paths", type=Path, nargs="+", help="Desktop JARs, APKs or directories of APKs")
    args = parser.parse_args()
    for item in args.paths:
        archives = sorted(item.glob("*.apk")) if item.is_dir() else [item]
        if not archives:
            raise SystemExit(f"No packages found in {item}")
        for archive in archives:
            verify(archive, args.bundled)
