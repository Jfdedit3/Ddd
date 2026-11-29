#!/usr/bin/env python3
import ctypes, os, subprocess, sys, uuid
lib=ctypes.CDLL("libc.so.6", use_errno=True)
lib.shm_open.argtypes=[ctypes.c_char_p,ctypes.c_int,ctypes.c_uint]
lib.shm_open.restype=ctypes.c_int
lib.shm_unlink.argtypes=[ctypes.c_char_p]
name=("/ddd-probe-"+uuid.uuid4().hex).encode()
fd=lib.shm_open(name,os.O_CREAT|os.O_EXCL|os.O_RDWR,0o600)
if fd<0: raise OSError(ctypes.get_errno(), "shm_open")
try:
    os.ftruncate(fd, 8)
    os.write(fd,b"DDD-SHM!")
    subprocess.run([sys.executable,"-c", "import ctypes,os,sys; l=ctypes.CDLL('libc.so.6',use_errno=True); f=l.shm_open(sys.argv[1].encode(),os.O_RDONLY,0); assert f>=0, ctypes.get_errno(); assert os.read(f,8)==b'DDD-SHM!'; os.close(f)",name.decode()],check=True,timeout=5)
    print("POSIX shared memory cross-process: PASS")
finally:
    os.close(fd)
    lib.shm_unlink(name)
