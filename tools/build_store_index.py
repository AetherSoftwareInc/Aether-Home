#!/usr/bin/env python3
"""
Erzeugt store/index.json aus allen store/connectors/*/manifest.json.

Nach JEDER Änderung an einem Manifest ausführen:
    python3 tools/build_store_index.py

Der Index enthält Kurzinfos für die Store-Ansicht und die SHA-256-Prüfsumme jedes Manifests.
Die App lädt ein Manifest nur, wenn die Prüfsumme passt. Damit die App ein Update erkennt,
im Manifest "versionCode" erhöhen (und "version" anpassen).
"""
import datetime
import hashlib
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "store"


def main() -> int:
    entries = []
    for manifest_path in sorted((ROOT / "connectors").glob("*/manifest.json")):
        raw = manifest_path.read_bytes()
        m = json.loads(raw.decode("utf-8"))
        entries.append({
            "id": m["id"],
            "name": m["name"],
            "version": m["version"],
            "versionCode": m["versionCode"],
            "category": m["category"],
            "description": m.get("description", ""),
            "icon": m.get("icon", "extension"),
            "tags": m.get("tags", []),
            "manifest": manifest_path.relative_to(ROOT).as_posix(),
            "sha256": hashlib.sha256(raw).hexdigest(),
            "minAppVersionCode": m.get("minAppVersionCode", 0),
            "actions": [a["title"] for a in m["actions"]],
        })
    index = {
        "schemaVersion": 1,
        "generated": datetime.date.today().isoformat(),
        "connectors": entries,
    }
    out = ROOT / "index.json"
    out.write_text(json.dumps(index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"{len(entries)} Konnektoren -> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
