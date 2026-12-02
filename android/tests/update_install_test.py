"""Verify the Android update path with two locally built signed APKs.
Runs on the clean CI emulator after the workshop tests. Neither fixture
is published. No release server or production signing key is needed.
"""
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG="fr.ialocale.mobile"
valid,bad=map(Path,sys.argv[1:3])
target_version=sys.argv[3]
def adb(*args,timeout=60):
    return subprocess.check_output(["adb",*args],encoding="utf-8",timeout=timeout)
def private(*args):
    return adb("shell","run-as",PKG,*args)
def nodes():
    adb("shell","uiautomator","dump","/sdcard/claude-update.xml")
    root=ET.fromstring(adb("shell","cat","/sdcard/claude-update.xml"))
    return [(x.get("text") or x.get("content-desc"),x.attrib) for x in root.iter("node") if x.get("text") or x.get("content-desc")]
def wait(label,timeout=40):
    until=time.monotonic()+timeout
    while time.monotonic()<until:
        rows=nodes()
        for text,node in rows:
            if label in text:return node
        time.sleep(.25)
    raise AssertionError(f"Missing {label}: {rows}")
def tap(label):
    l,t,r,b=map(int,re.findall(r"\d+",wait(label)["bounds"]))
    adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
def send(path,data):
    subprocess.run(["adb","shell","-T",f"run-as {PKG} sh -c 'cat > {path}'"],input=data,check=True,timeout=120)
def stage(apk,digest=None):
    private("mkdir","-p","cache/claude-updates")
    content=apk.read_bytes()
    send("cache/claude-updates/verified.apk",content)
    checksum=digest or hashlib.sha256(content).hexdigest()
    send("cache/claude-updates/receipt.txt",f"{target_version}\n{checksum}\n".encode())
def check_staged():
    tap("Historique")
    tap("Paramètres")
    tap("Mises à jour")
    tap("Installer la mise à jour téléchargée")

assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1"
private("mkdir","-p","files")
send("files/update-sentinel.txt",b"conversations-and-models-preserved")
assert "discussions.db" in private("ls","databases")
# A validly signed archive with an incorrect checksum must be rejected.
stage(valid,"0"*64)
check_staged()
wait("APK en cache non valide")
print("PASS: corrupted update blocked",flush=True)
# A different certificate must be rejected even with the correct digest.
stage(bad)
check_staged()
wait("Signature Android différente")
print("PASS: different signing certificate blocked",flush=True)
# The correct archive reaches the user-controlled system install path.
stage(valid)
check_staged()
wait("Autoriser l’installation")
print("PASS: verified Android APK reaches installation authorization",flush=True)
adb("shell","input","keyevent","4")
# Exercise Android's actual in-place installation using the same candidate.
assert "Success" in adb("install","-r",str(valid),timeout=120)
assert private("cat","files/update-sentinel.txt").strip()=="conversations-and-models-preserved"
assert "discussions.db" in private("ls","databases")
assert "versionName="+target_version in adb("shell","dumpsys","package",PKG)
print("PASS: real in-place update preserves app files and SQLite data",flush=True)
