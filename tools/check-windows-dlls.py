#!/usr/bin/env python3
"""Fails when one of the app's own Windows libraries loads a DLL that only the MinGW compiler brings, which no user's PC has.

Usage: check-windows-dlls.py <jar>. It reads each library's import table, so a name that is only mentioned in it does not count.
"""
import re
import struct
import sys
import zipfile

NAMES = ("analysis", "smtc", "window")
MINGW = re.compile(r"^(libstdc\+\+|libgcc_s|libwinpthread|libgomp|libssp|libatomic)", re.I)


def imports(data: bytes) -> list:
    """The DLLs named in the import table of the PE file [data]."""
    pe = struct.unpack_from("<I", data, 0x3C)[0]
    if data[pe:pe + 4] != b"PE\0\0":
        raise ValueError("not a Windows library")
    count, optional = struct.unpack_from("<H", data, pe + 6)[0], struct.unpack_from("<H", data, pe + 20)[0]
    head = pe + 24
    wide = struct.unpack_from("<H", data, head)[0] == 0x20B
    table = struct.unpack_from("<I", data, head + (112 if wide else 96) + 8)[0]
    sections = [struct.unpack_from("<IIII", data, head + optional + 40 * i + 8) for i in range(count)]

    def at(rva):
        for size, start, raw_size, raw in sections:
            if start <= rva < start + max(size, raw_size):
                return rva - start + raw
        raise ValueError("an address outside every section")

    found = []
    if table:
        entry = at(table)
        while True:
            name = struct.unpack_from("<I", data, entry + 12)[0]
            if not name:
                break
            start = at(name)
            found.append(data[start:data.index(b"\0", start)].decode("ascii"))
            entry += 20
    return found


def main() -> int:
    bad = False
    with zipfile.ZipFile(sys.argv[1]) as jar:
        for name in NAMES:
            needs = imports(jar.read(f"native/cosmotune_{name}.dll"))
            if not needs:
                print(f"cosmotune_{name}.dll: no imports could be read")
                bad = True
            missing = [dll for dll in needs if MINGW.match(dll)]
            print(f"cosmotune_{name}.dll: " + (f"needs {', '.join(missing)}" if missing else f"ok, {len(needs)} system libraries"))
            bad = bad or bool(missing)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
