#!/usr/bin/env python3
"""Download Valve's ARM64 Steam client components from its public CDN.
The native client is experimental on Android PRoot; games are not emulated here.
"""
import concurrent.futures
import hashlib
import os
import re
import subprocess
from pathlib import Path

ROOT = Path("/root/.local/share/Steam")
PACKAGE = ROOT / "package"
CACHE = PACKAGE / "ddd-parts"
CDNS = (
    "https://client-update.steamstatic.com",
    "https://client-update.akamai.steamstatic.com",
    "https://client-update.fastly.steamstatic.com",
)

def curl(url, path, resume=False):
    args = ["curl", "-fsSL", "--retry", "3", "--connect-timeout", "20",
            "--speed-limit", "4096", "--speed-time", "60"]
    if resume:
        args += ["-C", "-"]
    subprocess.run(args + ["-o", str(path), url], check=True)

def digest(path):
    with path.open("rb") as fp:
        h = hashlib.sha256()
        for block in iter(lambda: fp.read(1024*1024), b""):
            h.update(block)
        return h.hexdigest()

def manifest():
    for channel in ("steamdeck_stable", "steamdeck_publicbeta"):
        name = f"steam_client_{channel}_linuxarm64"
        for host in CDNS:
            path = CACHE / "manifest"
            try:
                curl(f"{host}/{name}", path)
                raw = path.read_text(errors="replace")
                blocks = []
                block = None
                fields = {}
                for line in raw.splitlines():
                    tokens = re.findall(r'"([^"]*)"', line)
                    if len(tokens) == 1:
                        if block:
                            blocks.append((block, fields))
                        block, fields = tokens[0], {}
                    elif len(tokens) >= 2 and block:
                        fields[tokens[0]] = tokens[1]
                if block:
                    blocks.append((block, fields))
                parts = []
                for key, fields in blocks:
                    if not (key.endswith("_all") or key.endswith("_linuxarm64_linuxarm64")):
                        continue
                    namepart, sha = fields.get("file",""), fields.get("sha2","").lower()
                    if not re.fullmatch(r"[A-Za-z0-9_.-]+", namepart) or not re.fullmatch(r"[a-f0-9]{64}", sha):
                        raise ValueError("Invalid Steam manifest part")
                    parts.append((key, namepart, sha, int(fields.get("size","0"))))
                if not any(k.endswith("_linuxarm64_linuxarm64") for k, *_ in parts):
                    continue
                return channel, name, raw, host, parts
            except (OSError, ValueError, subprocess.CalledProcessError):
                continue
    raise RuntimeError("No native ARM64 client manifest from Valve")

def fetch(part, host):
    key, name, sha, size = part
    target = CACHE / name
    for cdn in dict.fromkeys((host,) + CDNS):
        for attempt in range(2):
            try:
                if not (target.is_file() and (not size or target.stat().st_size == size) and digest(target) == sha):
                    if target.exists() and (not size or target.stat().st_size >= size):
                        target.unlink()
                    curl(f"{cdn}/{name}", target, target.exists())
                if (size and target.stat().st_size != size) or digest(target) != sha:
                    target.unlink(missing_ok=True)
                    continue
                print(f"[Steam] {key}: vérifié", flush=True)
                return target
            except (OSError, subprocess.CalledProcessError):
                continue
    raise RuntimeError(f"Steam download failed: {name}")

def main():
    CACHE.mkdir(parents=True, exist_ok=True)
    channel, name, raw, host, parts = manifest()
    print(f"[Steam] {channel}: {len(parts)} composants ARM64", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        archives = list(pool.map(lambda part: fetch(part, host), parts))
    # Install client components without deleting existing user data.
    for archive in archives:
        subprocess.run(["unzip", "-qo", str(archive), "-d", str(ROOT)], check=True)
    for directory in ("steamrtarm64", "linuxarm64"):
        base = ROOT / directory
        if base.is_dir():
            for file in base.rglob("*"):
                if file.is_file() and not file.is_symlink():
                    file.chmod(file.stat().st_mode | 0o111)
    binary = ROOT / "steamrtarm64/steam"
    if not binary.is_file():
        raise RuntimeError("ARM64 Steam executable missing")
    with binary.open("rb") as fp:
        header = fp.read(20)
    if header[:4] != b"\x7fELF" or header[4] != 2 or int.from_bytes(header[18:20], "little") != 183:
        raise RuntimeError("Steam binary is not AArch64")
    (PACKAGE / "beta").write_text(channel + "\n")
    (PACKAGE / "ddd-channel").write_text(channel + "\n")
    (PACKAGE / (name + ".manifest")).write_text(raw)
    for archive in archives:
        archive.unlink(missing_ok=True)
    print("[Steam] Client ARM64 extrait.", flush=True)

if __name__ == "__main__":
    main()
