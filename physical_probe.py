"""Physical homologation probe: read-only, never sends input events."""
import subprocess, hashlib, json, re
from pathlib import Path
from datetime import datetime, timezone

def adb(args, timeout=15):
    return subprocess.run(["adb", *args], check=True, capture_output=True, timeout=timeout).stdout

def probe():
    devices=[line.split()[0] for line in adb(["devices"]).decode().splitlines()[1:] if len(line.split())>=2 and line.split()[1]=="device"]
    if len(devices)!=1:
        raise RuntimeError("EXPECTED_ONE_ADB_DEVICE")
    serial=devices[0]
    prefix=["-s",serial]
    windows=adb(prefix+["shell","dumpsys","window","windows"]).decode()
    focused=[line for line in windows.splitlines() if "mCurrentFocus" in line]
    if len(focused)!=1 or "com.android.chrome/" not in focused[0]:
        raise RuntimeError("CHROME_NOT_CONFIRMED")
    raw=adb(prefix+["exec-out","screencap","-p"])
    if not raw.startswith(b"\x89PNG\r\n\x1a\n") or len(raw)<33:
        raise RuntimeError("INVALID_CAPTURE")
    width=int.from_bytes(raw[16:20],"big")
    height=int.from_bytes(raw[20:24],"big")
    folder=Path.home()/".aion"/"evidence"
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    stamp=datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    path=folder/(stamp+"_probe.png")
    with path.open("xb") as f:
        f.write(raw)
    return {"ok":True,"capture":str(path),"sha256":hashlib.sha256(raw).hexdigest(),"resolution":[width,height],"physical_execution":False}

if __name__=="__main__":
    print(json.dumps(probe()))
