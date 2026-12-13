"""Validate community skill submissions before upload and in CI. No execution of handlers."""
import json
import re
import sys
import urllib.parse
from pathlib import Path


def validate(manifest):
    errors = []
    warnings = []
    if not isinstance(manifest, dict):
        return {"valid": False, "errors": ["Manifest muss ein JSON-Objekt sein."], "warnings": []}
    if not re.fullmatch(r"custom\.[a-z0-9_]+", str(manifest.get("id", ""))):
        errors.append("ID muss custom.mein_skill entsprechen.")
    if not isinstance(manifest.get("name"), str) or not manifest["name"].strip():
        errors.append("Name fehlt.")
    if not re.fullmatch(r"\d+\.\d+\.\d+", str(manifest.get("version", ""))):
        errors.append("Version muss drei Zahlen enthalten.")
    if not isinstance(manifest.get("versionCode"), int) or manifest["versionCode"] < 1:
        errors.append("Versionscode muss positiv sein.")
    settings = manifest.get("settings", [])
    for setting in settings:
        if setting.get("type") == "secret" and setting.get("default"):
            errors.append("Geheime Einstellungen dürfen keinen vorbelegten Wert enthalten.")
    serialized = json.dumps(manifest)
    if re.search(r"(?:Bearer\s+[A-Za-z0-9_-]{16,}|sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|-----BEGIN .*PRIVATE KEY)", serialized):
        errors.append("Mögliche Zugangsdaten gefunden. Vor der Einreichung entfernen.")
    actions = manifest.get("actions", [])
    if not isinstance(actions, list) or not 1 <= len(actions) <= 20:
        errors.append("Skill braucht 1 bis 20 Aktionen.")
        actions = []
    ids = set()
    for action in actions:
        identity = action.get("id", "")
        if identity in ids or not re.fullmatch(r"[a-z][a-z0-9_]*", identity):
            errors.append("Aktions-IDs müssen eindeutig und gültig sein.")
        ids.add(identity)
        phrases = action.get("phrases", [])
        if not isinstance(phrases, list) or not phrases or not all(isinstance(p, str) and 1 <= len(p) <= 240 for p in phrases):
            errors.append("Sprachbefehle fehlen oder sind ungültig.")
        handler = action.get("handler", {})
        if handler.get("type") == "builtin":
            if not isinstance(handler.get("builtin"), str) or not handler["builtin"]:
                errors.append("Name der Home-Aktion fehlt.")
            catalog = json.loads((Path(__file__).parent / "builtin-catalog.json").read_text(encoding="utf-8"))
            if handler.get("builtin") not in catalog:
                errors.append("Unbekannte Home-Aktion: " + str(handler.get("builtin", "")))
            warnings.append("Home-Aktion prüfen: " + str(handler.get("builtin", "")))
        elif handler.get("type") == "http":
            http = handler.get("http", {})
            url = str(http.get("url", ""))
            parsed = urllib.parse.urlsplit(url)
            if not url.startswith("https://") and not url.startswith("{"):
                errors.append("HTTP-Ziele brauchen HTTPS oder eine auf Home einzurichtende URL-Einstellung.")
            if parsed.username or parsed.password:
                errors.append("URL enthält Zugangsdaten.")
            if http.get("method", "GET") not in ("GET", "POST", "PUT", "PATCH", "DELETE"):
                errors.append("Unbekannte HTTP-Methode.")
            for key, value in http.get("headers", {}).items():
                if key.lower() in ("authorization", "cookie", "x-api-key") and not str(value).startswith("{"):
                    errors.append("Authentifizierung gehört in eine geheime Home-Einstellung.")
            hosts = manifest.get("network", {}).get("allowedHosts", [])
            if parsed.hostname and parsed.hostname not in hosts:
                errors.append("Zielhost fehlt in allowedHosts.")
            warnings.append("Netzwerkzugriff: " + url)
        else:
            errors.append("Community-Skills unterstützen builtin oder http.")
        if action.get("risk") not in ("low", "medium", "high"):
            errors.append("Risiko muss low, medium oder high sein.")
    return {"valid": not errors, "errors": sorted(set(errors)), "warnings": sorted(set(warnings))}


if __name__ == "__main__":
    failed = False
    for filename in sys.argv[1:]:
        result = validate(json.loads(Path(filename).read_text(encoding="utf-8")))
        print(filename, json.dumps(result, ensure_ascii=False))
        failed |= not result["valid"]
    sys.exit(1 if failed else 0)
