"""Private app files on the disposable CI emulator.

The published APK is not debuggable, so run-as refuses it. The emulator image
is a userdebug build whose su gives the tests access without weakening the APK.
"""
import shlex
import subprocess

PKG="fr.ialocale.mobile"
ROOT="/data/data/"+PKG

def _command(script):
    return "su 0 sh -c "+shlex.quote(f"cd {ROOT} && {script}")

def private(*args,timeout=60):
    """Run one command from the app folder and return its text output."""
    return subprocess.check_output(["adb","shell",_command(shlex.join(args))],encoding="utf-8",timeout=timeout)

def read_private(path,timeout=120):
    return subprocess.check_output(["adb","exec-out",_command("cat "+shlex.quote(path))],timeout=timeout)

def _hand_over(*paths):
    # Files made by root need the app owner and its SELinux categories.
    names=shlex.join(paths)
    return f"chown $(stat -c %u:%g .) {names} && chcon $(stat -c %C .) {names}"

def private_folder(path):
    parts=path.split("/")
    levels=["/".join(parts[:n]) for n in range(1,len(parts)+1)]
    # Never touch the attributes of a folder that Android already made.
    for level in levels:
        name=shlex.quote(level)
        subprocess.run(["adb","shell",_command(f"[ -d {name} ] || {{ mkdir {name} && chmod 771 {name} && {_hand_over(level)}; }}")],check=True,timeout=35)

def write_private(path,data,timeout=120):
    script=f"cat > {shlex.quote(path)} && chmod 660 {shlex.quote(path)} && {_hand_over(path)}"
    subprocess.run(["adb","shell","-T",_command(script)],input=data,check=True,timeout=timeout)

def assert_not_debuggable():
    """run-as must refuse the published build."""
    result=subprocess.run(["adb","shell","run-as",PKG,"id"],capture_output=True,text=True,timeout=35)
    assert result.returncode!=0 and "not debuggable" in result.stdout+result.stderr,result
