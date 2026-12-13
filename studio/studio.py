"""Aether Studio desktop host. Run with Python 3.11+ on Windows."""
from __future__ import annotations

import argparse
import base64
import ctypes
import hashlib
import hmac
import ipaddress
import json
import mimetypes
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

WEB = Path(getattr(sys, "_MEIPASS", Path(__file__).parent)) / "web"
DATA = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "AetherStudio"
LIMIT = 18 * 1024 * 1024


def atomic_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(".tmp")
    temporary.write_text(json.dumps(value, ensure_ascii=False), encoding="utf-8")
    os.replace(temporary, path)


def protect(raw: bytes, decrypt=False) -> bytes:
    if sys.platform != "win32":
        raise ValueError("Gespeicherte Kopplungen benötigen den Windows-Schlüsselspeicher.")
    class Blob(ctypes.Structure):
        _fields_ = [("length", ctypes.c_ulong), ("data", ctypes.POINTER(ctypes.c_ubyte))]
    buffer = ctypes.create_string_buffer(raw)
    source = Blob(len(raw), ctypes.cast(buffer, ctypes.POINTER(ctypes.c_ubyte)))
    target = Blob()
    function = ctypes.windll.crypt32.CryptUnprotectData if decrypt else ctypes.windll.crypt32.CryptProtectData
    if not function(ctypes.byref(source), None, None, None, None, 1, ctypes.byref(target)):
        raise ValueError("Windows konnte die Kopplung nicht entschlüsseln.")
    try:
        return ctypes.string_at(target.data, target.length)
    finally:
        ctypes.windll.kernel32.LocalFree(target.data)


def target_url(host, port):
    ip = ipaddress.ip_address(host)
    allowed = any(ip in block for block in ([
        ipaddress.ip_network("10.0.0.0/8"), ipaddress.ip_network("172.16.0.0/12"),
        ipaddress.ip_network("192.168.0.0/16"), ipaddress.ip_network("127.0.0.0/8"),
        ipaddress.ip_network("169.254.0.0/16")] if ip.version == 4 else [
        ipaddress.ip_network("fc00::/7"), ipaddress.ip_network("fe80::/10"), ipaddress.ip_network("::1/128")]))
    if not allowed or not 1 <= int(port) <= 65535:
        raise ValueError("Bitte eine lokale IP-Adresse und einen gültigen Port eingeben.")
    return f"http://{'[' + host + ']' if ip.version == 6 else host}:{int(port)}"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def home_request(device, path, body=b"", unsigned=False):
    if not path.startswith("/v1/"):
        raise ValueError("Ungültiger Home-Endpunkt.")
    headers = {"Content-Type": "application/json", "X-Aether-From": "Aether%20Studio"}
    if not unsigned:
        code = "".join(c for c in device["code"] if c.isalnum()).upper()
        if not 6 <= len(code) <= 32:
            raise ValueError("Der Kopplungscode muss 6 bis 32 Zeichen haben.")
        stamp = str(int(time.time() * 1000))
        digest = hashlib.sha256(body).hexdigest()
        parts = urllib.parse.urlsplit(path)
        query = urllib.parse.parse_qsl(parts.query, keep_blank_values=True)
        signature_path = parts.path
        if query:
            signature_path += "?" + "&".join(f"{key}={value}" for key, value in sorted(query))
        signature = hmac.new(code.encode(), f"1|{stamp}|{signature_path}|{digest}".encode(), hashlib.sha256).hexdigest()
        headers.update({"X-Aether-Time": stamp, "X-Aether-Sig": signature})
    request = urllib.request.Request(target_url(device["host"], device["port"]) + path, data=body, headers=headers, method="POST")
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=50) as response:
            result = json.loads(response.read(LIMIT).decode())
    except urllib.error.HTTPError as error:
        detail = error.read(2048).decode(errors="replace")
        raise ValueError(f"Home antwortet mit {error.code}. Kopplung und Geräteverwaltung prüfen. {detail}") from None
    except (OSError, ValueError) as error:
        raise ValueError(f"Gerät nicht erreichbar. IP, Port und WLAN prüfen. {error}") from None
    if isinstance(result, dict) and result.get("error"):
        raise ValueError(result["error"])
    return result


class Studio:
    def __init__(self):
        DATA.mkdir(parents=True, exist_ok=True)
        self.lock = threading.RLock()
        self.serial_session = None
        self.token = secrets.token_urlsafe(32)
        try:
            self.devices = json.loads((DATA / "devices.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.devices = []

    def selected(self, identity):
        with self.lock:
            saved = next((d.copy() for d in self.devices if d["id"] == identity), None)
        if saved is None:
            raise ValueError("Zuerst ein Gerät koppeln.")
        saved["code"] = protect(base64.b64decode(saved.pop("secret")), decrypt=True).decode()
        return saved

    def call(self, operation, value):
        if operation == "devices":
            with self.lock:
                return [{k: v for k, v in d.items() if k != "secret"} for d in self.devices]
        if operation == "discover":
            try:
                from zeroconf import Zeroconf, ServiceBrowser
            except ImportError:
                raise ValueError("Die Gerätesuche benötigt das Python-Paket zeroconf. Alternativ IP und Port eingeben.") from None
            found = {}
            class Listener:
                def add_service(self, zc, kind, name):
                    info = zc.get_service_info(kind, name, timeout=1500)
                    if info:
                        for host in info.parsed_addresses():
                            if ":" not in host:
                                found[host] = {"host": host, "port": info.port, "name": name.split("._aetherhome")[0]}
                update_service = add_service
                def remove_service(self, *args):
                    pass
            with Zeroconf() as zc:
                browser = ServiceBrowser(zc, "_aetherhome._tcp.local.", Listener())
                time.sleep(4)
                browser.cancel()
            return list(found.values())
        if operation == "pair":
            device = {"host": value["host"].strip(), "port": int(value["port"]), "code": value.get("code", "")}
            if value.get("pin"):
                result = home_request(device, "/v1/pair", json.dumps({"from": "Aether Studio", "pin": value["pin"]}).encode(), unsigned=True)
                device["code"] = result["code"]
            ping = home_request(device, "/v1/ping")
            if not ping.get("settingsAllowed"):
                raise ValueError("Am Home-Gerät unter Fast Drop die Geräteverwaltung freigeben.")
            entry = {"id": device["host"] + ":" + str(device["port"]), "host": device["host"], "port": device["port"],
                     "name": ping["name"], "secret": base64.b64encode(protect(device["code"].encode())).decode()}
            with self.lock:
                self.devices = [d for d in self.devices if d["id"] != entry["id"]] + [entry]
                atomic_json(DATA / "devices.json", self.devices)
            return self.call("devices", {})
        if operation == "forget":
            with self.lock:
                self.devices = [d for d in self.devices if d["id"] != value["device"]]
                atomic_json(DATA / "devices.json", self.devices)
            return self.call("devices", {})
        if operation == "project-save":
            atomic_json(DATA / "project.json", value["project"])
            return {"ok": True}
        if operation == "project-load":
            try:
                return json.loads((DATA / "project.json").read_text(encoding="utf-8"))
            except FileNotFoundError:
                return None
        if operation in ("validate-skill", "submit-skill"):
            from skill_validation import validate
            manifest = value["manifest"]
            result = validate(manifest)
            if operation == "validate-skill" or not result["valid"]:
                return result
            # Open a review request. The author sees the entire content before submitting to GitHub.
            body = "## Community-Skill zur Prüfung\n\n" + json.dumps(manifest, ensure_ascii=False, indent=2)
            body += "\n\n## Automatische Vorprüfung\n" + "\n".join(result["warnings"])
            if len(body) > 6500:
                raise ValueError("Skill für das Einreichungsformular zu groß. Manifest exportieren und als Pull Request einreichen.")
            import webbrowser
            url = "https://github.com/AetherSoftwareInc/Aether-Home/issues/new?" + urllib.parse.urlencode({
                "title": "[Community-Skill] " + manifest["name"], "body": body})
            webbrowser.open(url)
            return {"ok": True}
        if operation == "package-import":
            import io
            import zipfile
            data = base64.b64decode(value["data"], validate=True)
            try:
                with zipfile.ZipFile(io.BytesIO(data)) as archive:
                    entries = archive.infolist()
                    if len(entries) != 1 or entries[0].filename != "studio-project.json" or entries[0].file_size > LIMIT:
                        raise ValueError("Ungültiges oder zu großes Community-Paket.")
                    return json.loads(archive.read(entries[0]).decode("utf-8"))
            except (zipfile.BadZipFile, RuntimeError) as error:
                raise ValueError("Das Community-Paket lässt sich nicht öffnen.") from error
        if operation == "package-zip":
            import io
            import zipfile
            package = value["project"]
            if package.get("version") != 1 or not package.get("packageName"):
                raise ValueError("Paketname oder Projektversion fehlt.")
            buffer = io.BytesIO()
            with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_DEFLATED) as archive:
                archive.writestr("studio-project.json", json.dumps(package, ensure_ascii=False))
            return {"data": base64.b64encode(buffer.getvalue()).decode()}
        if operation == "review-package":
            from skill_validation import validate
            title = str(value["title"]).strip()[:80]
            manifests = value.get("skills", [])
            for manifest in manifests:
                report = validate(manifest)
                if not report["valid"]:
                    raise ValueError(" ".join(report["errors"]))
            import webbrowser
            body = ("## Aether-Paket zur Prüfung\n\n"
                    "Bitte das aus Studio exportierte ZIP-Paket hier anhängen.\n\n"
                    "## Inhalt und Gerätefreigaben\n"
                    + ", ".join(str(manifest.get("id", "")) for manifest in manifests))
            url = "https://github.com/AetherSoftwareInc/Aether-Home/issues/new?" + urllib.parse.urlencode({
                "title": "[Community-Paket] " + title, "body": body})
            webbrowser.open(url)
            return {"ok": True}
        if operation == "serial-ports":
            from serial.tools import list_ports
            return [{"port": port.device, "name": port.description} for port in list_ports.comports()]
        if operation == "serial-stop":
            with self.lock:
                if self.serial_session:
                    self.serial_session["stop"].set()
            return {"ok": True}
        if operation == "serial-status":
            with self.lock:
                return {key: val for key, val in (self.serial_session or {}).items() if key != "stop"}
        if operation == "serial-start":
            import serial
            from serial.tools import list_ports
            port = value.get("port")
            if port not in {entry.device for entry in list_ports.comports()}:
                raise ValueError("USB-Port ist nicht verfügbar.")
            device = self.selected(value.get("device"))
            button = str(value.get("button", "")).strip()[:160]
            with self.lock:
                if self.serial_session and self.serial_session["running"]:
                    raise ValueError("Beende zuerst die bestehende USB-Verbindung.")
                connection = serial.Serial(port, 115200, timeout=1)
                session = {"port": port, "running": True, "message": "Verbunden", "stop": threading.Event()}
                self.serial_session = session
            def listen():
                last = 0.0
                next_status = 0.0
                focus_peak = 0
                try:
                    with connection:
                        while not session["stop"].is_set():
                            event = connection.read_until(b"\n", size=32).strip()
                            now = time.monotonic()
                            if now >= next_status:
                                next_status = now + 5.0
                                try:
                                    remaining = home_request(device, "/v1/studio-focus")["remainingMs"]
                                    focus_peak = max(focus_peak, remaining) if remaining else 0
                                    level = round(100 * remaining / focus_peak) if focus_peak else 0
                                    connection.write(f"FOCUS {level}\n".encode())
                                except (ValueError, KeyError):
                                    pass
                            if event not in (b"VOL+", b"VOL-", b"PRESS") or now - last < 0.35:
                                continue
                            command = {b"VOL+": "Lauter", b"VOL-": "Leiser", b"PRESS": button}[event]
                            if not command:
                                continue
                            last = now
                            try:
                                home_request(device, "/v1/remote", json.dumps({
                                    "action": "command", "args": {"text": command}}).encode())
                                session["message"] = f"{command} an Home gesendet"
                            except ValueError as error:
                                session["message"] = str(error)
                except (OSError, serial.SerialException) as error:
                    session["message"] = str(error)
                finally:
                    session["running"] = False
            threading.Thread(target=listen, daemon=True).start()
            return {"ok": True}
        device = self.selected(value.get("device"))
        if operation == "snapshot":
            ping = home_request(device, "/v1/ping")
            if "studio1" not in ping.get("features", []):
                raise ValueError("Home braucht zuerst das Aether-Studio-Kompatibilitätsupdate.")
            return {"studio": home_request(device, "/v1/studio"),
                    "settings": home_request(device, "/v1/device-settings"),
                    "remote": home_request(device, "/v1/remote", b'{"action":"state","args":{}}')}
        if operation == "remote":
            return home_request(device, "/v1/remote", json.dumps(value["request"]).encode())
        if operation == "settings":
            return home_request(device, "/v1/device-settings", json.dumps(value["settings"]).encode())
        if operation == "asset":
            data = base64.b64decode(value["data"], validate=True)
            extension = value["extension"]
            if extension not in ("jpg", "png", "mp4") or len(data) > 12 * 1024 * 1024:
                raise ValueError("Bitte JPG, PNG oder MP4 bis 12 MB verwenden.")
            name = hashlib.sha256(data).hexdigest() + "." + extension
            home_request(device, "/v1/studio-asset?name=" + name, data)
            return {"name": name}
        if operation == "file":
            data = base64.b64decode(value["data"], validate=True)
            if not data or len(data) > 12 * 1024 * 1024:
                raise ValueError("Datei muss zwischen 1 Byte und 12 MB gross sein.")
            query = urllib.parse.urlencode({"name": Path(value["name"]).name, "mime": value["mime"]}, quote_via=urllib.parse.quote)
            return home_request(device, "/v1/file?" + query, data)
        paths = {"room-announce": "/v1/announce", "workspace": "/v1/studio-workspace", "room": "/v1/studio-room", "board": "/v1/studio-board", "job": "/v1/studio-job", "draft": "/v1/studio-draft", "files": "/v1/studio-files", "download-file": "/v1/studio-file", "configuration": "/v1/studio-settings", "skill-settings": "/v1/studio-skill-settings", "theme": "/v1/studio-theme", "routine": "/v1/studio-routine", "skill": "/v1/studio-skill"}
        if operation in paths:
            return home_request(device, paths[operation], json.dumps(value["payload"], ensure_ascii=False).encode())
        raise ValueError("Unbekannte Studio-Aktion.")


def serve(studio, port=0):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def respond(self, status, data, kind="application/json"):
            self.send_response(status)
            self.send_header("Content-Type", kind + "; charset=utf-8")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if self.headers.get("Host") != f"127.0.0.1:{self.server.server_port}":
                self.respond(403, b"Forbidden", "text/plain")
                return
            path = urllib.parse.urlsplit(self.path).path
            files = {"/": "index.html", "/app.js": "app.js", "/workspace.js": "workspace.js", "/style.css": "style.css"}
            if path not in files:
                self.respond(404, b"Not found", "text/plain")
                return
            data = (WEB / files[path]).read_bytes()
            if path == "/":
                data = data.replace(b"__STUDIO_TOKEN__", studio.token.encode())
            self.respond(200, data, mimetypes.guess_type(files[path])[0] or "text/html")

        def do_POST(self):
            try:
                expected_host = f"127.0.0.1:{self.server.server_port}"
                if self.headers.get("Host") != expected_host or not hmac.compare_digest(self.headers.get("X-Studio-Token", ""), studio.token):
                    self.respond(403, b'{"error":"Zugriff verweigert"}')
                    return
                size = int(self.headers.get("Content-Length", 0))
                if not 0 < size <= LIMIT:
                    raise ValueError("Anfrage zu groß oder leer.")
                value = json.loads(self.rfile.read(size))
                operation = self.path.removeprefix("/api/")
                result = studio.call(operation, value)
                self.respond(200, json.dumps(result, ensure_ascii=False).encode())
            except Exception as error:
                self.respond(400, json.dumps({"error": str(error)}, ensure_ascii=False).encode())
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def desktop_browser():
    roots = [Path(os.environ[key]) for key in ("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA") if os.environ.get(key)]
    for relative in ("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe"):
        for root in roots:
            executable = root / relative
            if executable.is_file():
                return executable
    raise FileNotFoundError("Zum Öffnen von Aether Studio wird Microsoft Edge oder Google Chrome benötigt.")


def open_desktop(url):
    browser = desktop_browser()
    with tempfile.TemporaryDirectory(prefix="AetherStudio-", ignore_cleanup_errors=True) as profile:
        command = [
            str(browser), f"--app={url}", f"--user-data-dir={profile}",
            "--no-first-run", "--no-default-browser-check", "--disable-background-mode",
            "--window-size=1440,920",
        ]
        if hasattr(sys, "_MEIPASS"):
            set_dll_directory = ctypes.windll.kernel32.SetDllDirectoryW
            set_dll_directory(None)
            try:
                process = subprocess.Popen(command)
            finally:
                set_dll_directory(sys._MEIPASS)
        else:
            process = subprocess.Popen(command)
        if process.wait():
            raise OSError("Das Fenster von Aether Studio konnte nicht geöffnet werden.")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--selftest", action="store_true", help="Lokale Studio-Oberfläche prüfen")
    parser.add_argument("--serve", action="store_true", help="Nur lokalen Testserver starten")
    parser.add_argument("--port", type=int, default=0)
    args = parser.parse_args()
    studio = Studio()
    server = serve(studio, args.port)
    url = f"http://127.0.0.1:{server.server_port}"
    try:
        if args.selftest:
            desktop_browser()
            with urllib.request.urlopen(url, timeout=5) as response:
                page = response.read()
            ok = b"<title>Aether Studio</title>" in page and studio.token.encode() in page
            atomic_json(DATA / "desktop-selftest.json", {"ok": ok})
            return 0 if ok else 1
        if args.serve:
            print(url, flush=True)
            try:
                threading.Event().wait()
            except KeyboardInterrupt:
                pass
        else:
            try:
                open_desktop(url)
            except OSError as error:
                if sys.platform == "win32" and getattr(sys, "frozen", False):
                    ctypes.windll.user32.MessageBoxW(None, str(error), "Aether Studio", 0x10)
                else:
                    print(str(error), file=sys.stderr)
                return 1
        return 0
    finally:
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    sys.exit(main())
