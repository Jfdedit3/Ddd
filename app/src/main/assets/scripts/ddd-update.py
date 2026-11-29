#!/usr/bin/env python3
"""Check and download signed Ddd APK updates; Android validates and installs."""
import hashlib
import json
import os
import re
import sys
import time
import urllib.request
from pathlib import Path
import fcntl

API = "https://api.github.com/repos/Jfdedit3/Ddd/releases?per_page=100"
PREFIX = "https://github.com/Jfdedit3/Ddd/releases/download/"
def request(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={
        "User-Agent": "Ddd-Android-Updater/1.7",
        "Accept": "application/json" if url == API else "*/*",
        "Accept-Encoding": "identity",
    }), timeout=45)

def main():
    session = Path(os.environ.get("DDD_SESSION_DIR", ""))
    if not re.fullmatch(r"/tmp/ddd-sdl-[a-f0-9]{12}", str(session)):
        raise RuntimeError("Lance cette commande dans le bureau Ubuntu Plasma.")
    lock = (session / "update.lock").open("w")
    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    current = int(Path("/root/.ddd-apk-version").read_text())
    print("Recherche de mises à jour...", flush=True)
    with request(API) as response:
        releases = json.load(response)
    choices = []
    for release in releases:
        match = re.fullmatch(r"ddd-apk-([0-9]+)", release.get("tag_name", ""))
        if match and not release.get("draft") and not release.get("prerelease"):
            code = int(match.group(1))
            assets = {a["name"]: a for a in release.get("assets", [])}
            name = f"ddd-{code}.apk"
            if name in assets and name + ".sha256" in assets:
                choices.append((code, name, release.get("name", ""), assets[name]["size"]))
    if not choices:
        raise RuntimeError("Aucune version APK publiée.")
    code, name, label, size = max(choices)
    if code <= current:
        print("Tu disposes déjà de la dernière version.")
        return
    print(f"Nouvelle version : {label} (code {code}).")
    if "--check" in sys.argv:
        return
    if not 0 < size <= 200 * 1024 * 1024:
        raise RuntimeError("Taille APK invalide.")
    url = PREFIX + f"ddd-apk-{code}/" + name
    with request(url + ".sha256") as response:
        expected = response.read(1024).decode().split()[0].lower()
    if not re.fullmatch(r"[a-f0-9]{64}", expected):
        raise RuntimeError("Empreinte SHA-256 invalide.")
    part = session / "update.part"
    digest = hashlib.sha256()
    count = 0
    last = 0
    with request(url) as response, part.open("wb") as output:
        while True:
            chunk = response.read(256 * 1024)
            if not chunk:
                break
            count += len(chunk)
            if count > size:
                raise RuntimeError("Taille APK inattendue.")
            output.write(chunk)
            digest.update(chunk)
            now = time.monotonic()
            if now - last >= 0.5:
                print(f"\rTéléchargement : {count * 100 / size:.1f}% ({count / 1048576:.1f} Mio)", end="", flush=True)
                last = now
    print()
    if count != size or digest.hexdigest() != expected:
        part.unlink(missing_ok=True)
        raise RuntimeError("APK incomplet ou empreinte incorrecte.")
    part.replace(session / "update.apk")
    status = session / "update.status"
    status.unlink(missing_ok=True)
    (session / "update.request").touch()
    print("Téléchargement terminé. Demande d'installation Android...", flush=True)
    old = ""
    for _ in range(180):
        if status.is_file():
            value = status.read_text()
            if value != old:
                print(value, flush=True)
                old = value
                if value.startswith(("DONE:", "ERROR:")):
                    return
        time.sleep(1)
    print("Ouvre les paramètres Android si une autorisation est nécessaire.")

if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Erreur : {error}", file=sys.stderr)
        sys.exit(1)
