#!/usr/bin/env python3
"""Stream only the guest's playback monitor to Android, not microphone input."""
import pathlib, socket, subprocess, sys, time
endpoint=pathlib.Path(sys.argv[1])
while endpoint.is_file():
    proc=None
    try:
        port, token=endpoint.read_text().split()
        with socket.create_connection(("127.0.0.1",int(port)),timeout=5) as sock:
            sock.sendall(bytes.fromhex(token))
            if sock.recv(1)!=b"\x01": raise RuntimeError("Android audio handshake failed")
            sock.settimeout(10)
            proc=subprocess.Popen(["parec","--device=ddd_android.monitor","--raw","--format=s16le","--rate=48000","--channels=2"],stdout=subprocess.PIPE)
            print("Android audio handshake PASS",flush=True)
            first=True
            while True:
                data=proc.stdout.read(4096)
                if not data: raise RuntimeError("Guest PCM stream ended")
                sock.sendall(data)
                if first: print("Guest PCM transfer PASS",flush=True);first=False
    except Exception as e:
        print("Audio bridge:",e,flush=True)
    finally:
        if proc is not None:
            proc.terminate()
            try: proc.wait(timeout=2)
            except subprocess.TimeoutExpired: proc.kill();proc.wait()
    time.sleep(2)
