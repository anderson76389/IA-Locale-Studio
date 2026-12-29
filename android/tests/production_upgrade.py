"""Verify the official prior signed APK updates in-place on the CI emulator."""
import pathlib
import subprocess
import sys
import time
from app_data import assert_not_debuggable, private, private_folder, read_private, write_private
PKG="fr.ialocale.mobile"
old,new=map(pathlib.Path,sys.argv[1:3])
def adb(*args,timeout=120):
    return subprocess.check_output(["adb",*args],encoding="utf-8",timeout=timeout)
assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1"
# Only CI test state from workshop_ui.py is removed here.
assert "Success" in adb("uninstall",PKG)
assert "Success" in adb("install",str(old))
assert "Status: ok" in adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
# SQLiteOpenHelper creates the database lazily. Exercise the previous
# release's real history screen rather than expecting a DB at cold start.
import re
import xml.etree.ElementTree as ET
dump="/sdcard/production-upgrade-ui.xml"
deadline=time.monotonic()+60
while time.monotonic()<deadline:
    adb("shell","uiautomator","dump",dump,timeout=35)
    root=ET.fromstring(adb("shell","cat",dump))
    node=next((n for n in root.iter("node") if n.get("package")==PKG and
               n.get("content-desc")=="Historique" and n.get("clickable")=="true"),None)
    if node is not None:
        l,t,r,b=map(int,re.findall(r"\d+",node.get("bounds","")))
        if r>l and b>t:
            adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
            break
    time.sleep(.5)
else:raise AssertionError("Previous production history button not found")
for _ in range(80):
    try:
        if "discussions.db" in private("ls","databases"):break
    except subprocess.CalledProcessError:pass
    time.sleep(.5)
else:raise AssertionError("Previous production app did not create its database")
adb("shell","am","force-stop",PKG)
def database_bytes():
    return read_private("databases/discussions.db")
previous_db=database_bytes()
assert previous_db.startswith(b"SQLite format 3\x00"),"Invalid prior database"
# Android may not have created Context.getFilesDir() yet.
private_folder("files")
write_private("files/production-upgrade-sentinel.txt",b"official-release-data-preserved")
assert "Success" in adb("install","-r",str(new))
assert private("cat","files/production-upgrade-sentinel.txt").strip()=="official-release-data-preserved"
assert database_bytes()==previous_db,"SQLite database changed or lost during APK replacement"
assert "Status: ok" in adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
assert_not_debuggable()
print("PASS: actual previous production APK upgraded in-place; private data and SQLite database preserved",flush=True)
