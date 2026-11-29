#!/usr/bin/env python3
"""DXVK identity profiles; never change physical GPU capabilities."""
import os, sys, pathlib, tempfile, datetime, subprocess, re
PROFILES = {
    "native": None,
    "1050ti": ("NVIDIA GeForce GTX 1050 Ti", "1C82"),
    "1060": ("NVIDIA GeForce GTX 1060", "1C03"),
    "1070": ("NVIDIA GeForce GTX 1070", "1B81"),
    "1080": ("NVIDIA GeForce GTX 1080", "1B80"),
    "1660ti": ("NVIDIA GeForce GTX 1660 Ti", "2182"),
    "2060": ("NVIDIA GeForce RTX 2060", "1F08"),
    "2060super": ("NVIDIA GeForce RTX 2060 SUPER", "1F06"),
}
STATE = pathlib.Path.home()/".local/state/ddd"
def config(key):
    if PROFILES[key] is None: return "# Native GPU identity\n"
    name, device = PROFILES[key]
    return f'dxgi.customVendorId = 10DE\ndxgi.customDeviceId = {device}\ndxgi.customDeviceDesc = "{name}"\nd3d9.customVendorId = 10DE\nd3d9.customDeviceId = {device}\nd3d9.customDeviceDesc = "{name}"\n'
def log(msg):
    STATE.mkdir(parents=True, exist_ok=True)
    p=STATE/"gpu-profiles.log"
    if p.exists() and p.stat().st_size>1048576: p.replace(STATE/"gpu-profiles.log.1")
    with p.open("a") as f: f.write(f"{datetime.datetime.now().isoformat()} {msg}\n")
    print(msg, flush=True)
def selected():
    p=STATE/"gpu-profile.conf"
    k=p.read_text().strip() if p.exists() else "native"
    if k not in PROFILES: raise ValueError("Invalid saved profile")
    return k
def atomic(p, data):
    STATE.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w",dir=STATE,delete=False) as f:
        f.write(data); name=f.name
    os.replace(name,p)
def select(k):
    atomic(STATE/"dxvk.conf",config(k))
    atomic(STATE/"gpu-profile.conf",k+"\n")
    log("Selected "+k+"; configuration saved; DXVK execution not yet verified")
def selftest():
    for k,p in PROFILES.items():
        c=config(k)
        if p:
            assert re.fullmatch("[0-9A-F]{4}",p[1])
            assert f"dxgi.customDeviceId = {p[1]}" in c
            assert f"d3d9.customDeviceId = {p[1]}" in c
        assert "maxDeviceMemory" not in c
        print(k+": config PASS")
def main():
    args=sys.argv[1:]
    cmd=args[0] if args else "list"
    if cmd=="self-test": selftest(); return 0
    if cmd=="list":
        for k,p in PROFILES.items(): print(k, p[0] if p else "Native")
        print("Selected:",selected())
    elif cmd=="select" and len(args)==2 and args[1] in PROFILES: select(args[1])
    elif cmd=="test":
        selftest()
        log("Selected profile: "+selected())
        log("All 8 profile configurations PASS; no GPU identity verified by configuration alone")
        try:
            r=subprocess.run(["ddd-runtime","vulkan-probe"],capture_output=True,text=True,timeout=20)
            log("Physical Vulkan probe exit="+str(r.returncode)+" "+(r.stdout+r.stderr)[-4000:])
        except (OSError,subprocess.TimeoutExpired) as e: log("Physical Vulkan probe failed: "+str(e))
        log("DXVK application identity test requires an actual Wine/Proton Direct3D workload; run ddd-gpu run COMMAND")
    elif cmd=="run" and len(args)>1:
        k=selected()
        atomic(STATE/"dxvk.conf",config(k))
        env=os.environ.copy()
        if k!="native": env["DXVK_CONFIG_FILE"]=str(STATE/"dxvk.conf")
        env["DXVK_LOG_LEVEL"]="info"
        with tempfile.TemporaryDirectory(prefix="dxvk-",dir=STATE) as d:
            env["DXVK_LOG_PATH"]=d
            log("Launch profile="+k+"; awaiting DXVK evidence")
            try: rc=subprocess.call(args[1:],env=env)
            finally:
                files=list(pathlib.Path(d).glob("*.log"))
                if not files: log("DXVK log absent: identity NOT VERIFIED")
                for p in files[:20]:
                    with p.open("rb") as f:
                        data=f.read(262144).decode(errors="replace")
                    lines=[l for l in data.splitlines() if re.search(r"custom(Device|Vendor)|adapter|device name|DXVK:|error:",l,re.I)]
                    log("DXVK "+p.name+" evidence:\n"+"\n".join(lines)[-8000:])
                log("Configuration evidence is not proof of the adapter returned to a game.")
            return rc
    else:
        print("Usage: ddd-gpu list | select PROFILE | test | run COMMAND [ARGS]",file=sys.stderr); return 2
    return 0
if __name__=="__main__": sys.exit(main())
