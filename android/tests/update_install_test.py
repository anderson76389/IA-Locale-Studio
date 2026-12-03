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
from personalization_ui import scroll_find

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
    n=scroll_find("Mises à jour")
    l,t,r,b=map(int,re.findall(r"\d+",n["bounds"]))
    adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
    tap("Installer la mise à jour téléchargée")

assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1"
private("mkdir","-p","files")
send("files/update-sentinel.txt",b"conversations-and-models-preserved")
assert "discussions.db" in private("ls","databases")
# Test a detected newer release BEFORE any APK has been downloaded. Seed
# only the disposable emulator's private, previously verified metadata
# cache, using the real locally built upgrade fixture version and size.
# Disable network refresh here so a moving public release can't race the
# deterministic UI test. The actual metadata network check runs separately.
def configure_cached_offer(enabled):
    adb("shell","am","force-stop",PKG)
    private("mkdir","-p","shared_prefs")
    path="shared_prefs/MainActivity.xml"
    try:
        root=ET.fromstring(private("cat",path))
    except (subprocess.CalledProcessError,ET.ParseError):
        root=ET.Element("map")
    keys={"auto-updates","dismissed-update","update-cache-time","update-cache-version","update-cache-size","update-cache-certificate"}
    for child in list(root):
        if child.get("name") in keys:root.remove(child)
    ET.SubElement(root,"boolean",name="auto-updates",value="false")
    if enabled:
        ET.SubElement(root,"long",name="update-cache-time",value=str(int(adb("shell","date","+%s").strip())*1000))
        ET.SubElement(root,"long",name="update-cache-size",value=str(valid.stat().st_size))
        ET.SubElement(root,"string",name="update-cache-version").text=target_version
        # Deliberately different announced certificate (negative fixture).
        ET.SubElement(root,"string",name="update-cache-certificate").text="0"*64
    send(path,ET.tostring(root,encoding="utf-8",xml_declaration=True))
    adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
    wait("Historique")

configure_cached_offer(True)
wait("Mise à jour disponible")
wait("Certificat Android différent")
wait("Voir la mise à jour")
folder=Path("android-ui-screenshots");folder.mkdir(exist_ok=True)
(folder/"15-banniere-avant-telechargement.png").write_bytes(subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=35))
tap("Voir la mise à jour")
wait("Ne désinstallez pas Claude")
adb("shell","input","keyevent","4")
tap("Ignorer cette version")
wait("Historique")
assert not any("Mise à jour disponible" in text or "Vérifier les mises à jour" in text for text,node in nodes())
tap("Historique")
tap("Paramètres")
n=scroll_find("Mises à jour")
l,t,r,b=map(int,re.findall(r"\d+",n["bounds"]))
adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
n=scroll_find("Afficher la bannière")
l,t,r,b=map(int,re.findall(r"\d+",n["bounds"]))
adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
wait("Mise à jour disponible")
print("PASS: cached newer-version banner before APK download, certificate warning, dismissal and redisplay",flush=True)
configure_cached_offer(False)
wait("Historique")
assert not any("Mise à jour disponible" in text or "Vérifier les mises à jour" in text for text,node in nodes())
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
# Reopen with a real same-certificate staged APK, not a fictional
# production release. The pinned banner must survive process restart.
stage(valid)
adb("shell","am","force-stop",PKG)
adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
wait("Mise à jour téléchargée")
wait("Claude "+target_version)
folder=Path("android-ui-screenshots");folder.mkdir(exist_ok=True)
(folder/"11-banniere-mise-a-jour.png").write_bytes(subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=35))
tap("Ignorer cette version")
assert not any("Mise à jour téléchargée" in text for text,node in nodes())
adb("shell","am","force-stop",PKG)
adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
wait("Historique")
time.sleep(2)
assert not any("Mise à jour téléchargée" in text for text,node in nodes()),"Dismissed banner returned"
print("PASS: real staged update banner and persistent dismissal",flush=True)
# Dismissal never removes the download or prevents a manual installation.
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
