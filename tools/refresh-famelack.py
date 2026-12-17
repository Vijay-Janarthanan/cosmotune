"""Refresh the small offline genre index. No stream addresses or media are bundled."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import gzip
import json
from pathlib import Path
import re
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1] / "shared/src/jvmSharedMain/resources/famelack"
DEFAULT_REV = "2caf2a9bf35839799f78a648cfd402b56bfe7016"


def fetch(url):
    with urlopen(url, timeout=35) as response:
        return response.read()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--revision", default=DEFAULT_REV)
    args = parser.parse_args()
    if not re.fullmatch("[a-f0-9]{40}", args.revision):
        parser.error("Pass a full commit SHA")
    base = f"https://raw.githubusercontent.com/famelack/famelack-data/{args.revision}"
    licence = fetch(f"{base}/LICENSE")
    if b"MIT License" not in licence or b"Famelack" not in licence:
        raise ValueError("Review the upstream licence before updating")
    files = []
    for medium in ("tv", "webcams"):
        url = f"https://api.github.com/repos/famelack/famelack-data/contents/{medium}/categories?ref={args.revision}"
        names = [x["name"] for x in json.loads(fetch(url)) if x["name"] != "all.json"]
        if not names or any(not re.fullmatch("[a-z0-9-]+[.]json", n) for n in names):
            raise ValueError(f"Check {medium} categories")
        files.extend((medium, name) for name in sorted(names))

    def read(pair):
        medium, name = pair
        rows = json.loads(fetch(f"{base}/{medium}/categories/{name}"))
        return name[:-5], [row["nanoid"] for row in rows]

    index = {}
    with ThreadPoolExecutor(4) as pool:
        for genre, keys in pool.map(read, files):
            for key in keys:
                if not re.fullmatch("[a-zA-Z0-9_-]{8,40}", key):
                    raise ValueError("Invalid channel id")
                index.setdefault(key, set()).add(genre)
    body = "".join(f"{key}\t{','.join(sorted(values))}\n" for key, values in sorted(index.items()))
    ROOT.mkdir(parents=True, exist_ok=True)
    with (ROOT / "categories.tsv.gz").open("wb") as out:
        with gzip.GzipFile(fileobj=out, filename="", mode="wb", mtime=0) as packed:
            packed.write(body.encode("ascii"))
    (ROOT / "LICENSE.txt").write_bytes(licence)
    (ROOT / "revision.txt").write_text(args.revision + "\n", encoding="ascii", newline="\n")
    print(f"{len(files)} category lists, {len(index)} distinct ids")


if __name__ == "__main__":
    main()
