"""Exercise the real portable update helper on Windows and Linux.

All binaries and data are built in a temporary directory, no Internet or
published executable is touched. Test both successful install and rollback.
"""
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.request

WINDOWS=os.name=="nt"
NAME="IA-Locale-Studio.exe" if WINDOWS else "IA-Locale-Studio-Linux"
SOURCE=Path(__file__).resolve().parent
def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1",0))
        return s.getsockname()[1]

def build(path,version):
    subprocess.run(["go","build","-trimpath","-ldflags",f"-s -w -X main.appVersion={version}","-o",str(path),"."],cwd=SOURCE,check=True,timeout=180)

def version(path):
    return subprocess.check_output([str(path),"--version"],text=True,timeout=10).strip()

def kill_port(p):
    # The fixture child is an actual Go server. On Windows and Linux obtain
    # its exact PID from the helper's own success/rollback log, not by name.
    if p:
        try:
            if WINDOWS: subprocess.run(["taskkill","/PID",str(p),"/F"],capture_output=True,timeout=10)
            else: os.kill(p,15)
        except (OSError,subprocess.TimeoutExpired): pass

def scenario(base,old,new,expected,success):
    root=base/"data-root";root.mkdir()
    sentinel=root/"preserved.txt";sentinel.write_text("conversation locale",encoding="utf-8")
    target=base/NAME;shutil.copy2(old,target)
    stage=base/".claude-update-ci";stage.mkdir()
    candidate=stage/NAME;shutil.copy2(new,candidate)
    helper=stage/("helper.exe" if WINDOWS else "helper");shutil.copy2(old,helper)
    p=port();dead=port()
    plan={"Version":expected,"Target":str(target),"Candidate":str(candidate),
          "Digest":hashlib.sha256(candidate.read_bytes()).hexdigest(),"Root":str(root),
          "Port":p,"Ollama":f"http://127.0.0.1:{dead}","Comfy":f"http://127.0.0.1:{dead}"}
    planfile=stage/"plan.json";planfile.write_text(json.dumps(plan),encoding="utf-8")
    proc=None
    try:
        # The old executable is not running: the same replacement and
        # readiness/rollback code executes without a real release server.
        proc=subprocess.run([str(helper),"--apply-update",str(planfile)],capture_output=True,text=True,timeout=90)
        assert (proc.returncode==0)==success,(proc.returncode,proc.stdout,proc.stderr)
        assert version(target)==(expected if success else "0.2.92")
        assert sentinel.read_text(encoding="utf-8")=="conversation locale"
        # The updater only records the PID in the private staging directory
        # for this lifecycle/cleanup check; no unrelated process is stopped.
        assert (stage/"child.pid").is_file(),proc.stderr
        print("PASS:", "portable replacement" if success else "rollback to prior executable",flush=True)
    finally:
        pidfile=stage/"child.pid"
        if pidfile.is_file():
            kill_port(int(pidfile.read_text().strip()))
            time.sleep(1)

with tempfile.TemporaryDirectory() as tmp:
    base=Path(tmp).resolve()
    old=base/("old.exe" if WINDOWS else "old")
    new=base/("new.exe" if WINDOWS else "new")
    build(old,"0.2.92");build(new,"1.0.0")
    for title,expected,success in [("install","1.0.0",True),("rollback","1.0.1",False)]:
        work=base/title;work.mkdir()
        scenario(work,old,new,expected,success)
