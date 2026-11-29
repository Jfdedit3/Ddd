#!/usr/bin/env python3
import ctypes as C
import os, sys
from ctypes.util import find_library

class Resources(C.Structure):
    _fields_ = [("timestamp", C.c_ulong), ("configTimestamp", C.c_ulong),
                ("ncrtc", C.c_int), ("crtcs", C.POINTER(C.c_ulong)),
                ("noutput", C.c_int), ("outputs", C.POINTER(C.c_ulong)),
                ("nmode", C.c_int), ("modes", C.c_void_p)]

def function(lib,name,restype,args):
    f=getattr(lib,name); f.restype=restype; f.argtypes=args; return f

def main():
    x11=C.CDLL("libX11.so.6",mode=C.RTLD_GLOBAL)
    randr=C.CDLL("libXrandr.so.2",mode=C.RTLD_GLOBAL)
    op=function(x11,"XOpenDisplay",C.c_void_p,[C.c_char_p])
    close=function(x11,"XCloseDisplay",C.c_int,[C.c_void_p])
    root=function(x11,"XDefaultRootWindow",C.c_ulong,[C.c_void_p])
    getres=function(randr,"XRRGetScreenResourcesCurrent",C.POINTER(Resources),[C.c_void_p,C.c_ulong])
    info=function(randr,"XRRGetOutputInfo",C.c_void_p,[C.c_void_p,C.POINTER(Resources),C.c_ulong])
    freeres=function(randr,"XRRFreeScreenResources",None,[C.POINTER(Resources)])
    freeinfo=function(randr,"XRRFreeOutputInfo",None,[C.c_void_p])
    print("XRandR library:",find_library("Xrandr"),"DISPLAY:",os.environ.get("DISPLAY"),flush=True)
    d=op(None)
    if not d: raise RuntimeError("XOpenDisplay failed")
    try:
        r=getres(d,root(d))
        if not r: raise RuntimeError("XRRGetScreenResourcesCurrent failed")
        try:
            print("XRandR outputs:",r.contents.noutput,flush=True)
            if not 0<r.contents.noutput<=64: raise RuntimeError("No usable output")
            for i in range(r.contents.noutput):
                v=info(d,r,r.contents.outputs[i])
                if not v: raise RuntimeError("XRRGetOutputInfo returned NULL")
                freeinfo(v)
            print("XRRGetOutputInfo real output PASS",flush=True)
        finally: freeres(r)
    finally: close(d)
if __name__=="__main__":
    try: main()
    except Exception as e: print("XRandR probe FAIL:",e,file=sys.stderr);sys.exit(1)
