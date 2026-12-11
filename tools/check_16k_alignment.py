#!/usr/bin/env python3
"""Prüft, ob alle 64-Bit-Bibliotheken (arm64-v8a, x86_64) in der APK auf 16-KB-Seiten ausgerichtet sind.

Android 15+ auf Geräten mit 16-KB-Seiten (z. B. neuere Galaxy-Modelle) warnt sonst beim Start.
Aufruf: python3 tools/check_16k_alignment.py app.apk
"""
import struct
import sys
import zipfile


def min_load_align(data: bytes):
    if data[:4] != b"\x7fELF" or data[4] != 2:
        return None
    phoff = struct.unpack_from("<Q", data, 0x20)[0]
    phentsize, phnum = struct.unpack_from("<HH", data, 0x36)
    aligns = []
    for i in range(phnum):
        off = phoff + i * phentsize
        if struct.unpack_from("<I", data, off)[0] == 1:  # PT_LOAD
            aligns.append(struct.unpack_from("<Q", data, off + 48)[0])
    return min(aligns) if aligns else None


def main() -> int:
    bad = []
    with zipfile.ZipFile(sys.argv[1]) as z:
        for name in z.namelist():
            if not name.endswith(".so") or not (name.startswith("lib/arm64-v8a/") or name.startswith("lib/x86_64/")):
                continue
            align = min_load_align(z.read(name))
            status = "ok" if align and align >= 16384 else "ZU KLEIN"
            print(f"{name}: {align} {status}")
            if status != "ok":
                bad.append(name)
    if bad:
        print("::error::Nicht 16-KB-ausgerichtet: " + ", ".join(bad))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
