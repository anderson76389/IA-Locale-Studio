"""Verify the official prior signed APK updates in-place on the CI emulator."""
import pathlib
import subprocess
import sys
import time
PKG="fr.ialocale.mobile"
old,new=map(pathlib.Path,sys.argv[1:3])
def adb(*args,timeout=120):
    return subprocess.check_output(["adb",*args],encoding="utf-8",timeout=timeout)
assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1"
# Only CI test state from workshop_ui.py is removed here.
assert "Success" in adb("uninstall",PKG)
assert "Success" in adb("install",str(old))
assert "Status: ok" in adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
for _ in range(40):
    try:
        if "discussions.db" in adb("shell","run-as",PKG,"ls","databases"):break
    except subprocess.CalledProcessError:pass
    time.sleep(.5)
else:raise AssertionError("Previous production app did not create its database")
adb("shell","am","force-stop",PKG)
subprocess.run(["adb","shell","-T",f"run-as {PKG} sh -c 'cat > files/production-upgrade-sentinel.txt'"],input=b"official-release-data-preserved",check=True,timeout=35)
assert "Success" in adb("install","-r",str(new))
assert adb("shell","run-as",PKG,"cat","files/production-upgrade-sentinel.txt").strip()=="official-release-data-preserved"
assert "discussions.db" in adb("shell","run-as",PKG,"ls","databases")
assert "Status: ok" in adb("shell","am","start","-W","-n",f"{PKG}/.MainActivity")
print("PASS: actual previous production APK upgraded in-place; private data and SQLite database preserved",flush=True)
