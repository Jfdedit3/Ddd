#!/usr/bin/env python3
import socket, ssl, urllib.request, json, pathlib
def check(label, f):
    try: print(label+": PASS "+str(f()),flush=True)
    except Exception as e: print(label+": FAIL "+repr(e),flush=True)
def tcp():
    with socket.create_connection(("1.1.1.1",443),timeout=5): return "TCP reachable"
def dns():
    return len(socket.getaddrinfo("github.com",443,type=socket.SOCK_STREAM))
def https():
    with urllib.request.urlopen("https://github.com/",timeout=8) as r: return r.status
try:
    state=json.loads(pathlib.Path("/etc/droiddeck-network.json").read_text())
    print("Android state:", {k:state.get(k) for k in ("connected","validated","transport","captivePortal")})
except Exception as e: print("Android snapshot unavailable:",e)
print("Resolver:",pathlib.Path("/etc/resolv.conf").read_text().strip())
check("TCP IPv4",tcp)
check("DNS github.com",dns)
check("HTTPS github.com",https)
