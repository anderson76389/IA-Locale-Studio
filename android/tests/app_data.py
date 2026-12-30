"""Private app files on the disposable CI emulator.

The published APK is not debuggable, so run-as refuses it. The emulator image
is a userdebug build whose su gives the tests access without weakening the APK.
"""
import shlex
import subprocess
import sys
import time

PKG="fr.ialocale.mobile"
ROOT="/data/data/"+PKG

def adb_output(command,encoding=None,timeout=None,input=None):
    """Like check_output, but survive a short loss of the emulator link.

    A busy CI runner can drop the adb transport for a moment. "device offline"
    means that the command was refused before it started, so sending it again
    cannot repeat a tap. Every other failure is reported unchanged.
    """
    for attempt in range(6):
        result=subprocess.run(command,input=input,capture_output=True,timeout=timeout)
        error=result.stderr.decode(errors="replace")
        if result.returncode and "device offline" in error and not result.stdout and attempt<5:
            print("adb : liaison perdue, nouvelle tentative",flush=True)
            time.sleep(2)
            subprocess.run(["adb","wait-for-device"],capture_output=True,timeout=90)
            continue
        if error:sys.stderr.write(error)
        result.check_returncode()
        return result.stdout.decode(encoding) if encoding else result.stdout

def _command(script):
    return "su 0 sh -c "+shlex.quote(f"cd {ROOT} && {script}")

def private(*args,timeout=60):
    """Run one command from the app folder and return its text output."""
    return adb_output(["adb","shell",_command(shlex.join(args))],encoding="utf-8",timeout=timeout)

def read_private(path,timeout=120):
    return adb_output(["adb","exec-out",_command("cat "+shlex.quote(path))],timeout=timeout)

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
        adb_output(["adb","shell",_command(f"[ -d {name} ] || {{ mkdir {name} && chmod 771 {name} && {_hand_over(level)}; }}")],timeout=35)

def write_private(path,data,timeout=120):
    script=f"cat > {shlex.quote(path)} && chmod 660 {shlex.quote(path)} && {_hand_over(path)}"
    adb_output(["adb","shell","-T",_command(script)],input=data,timeout=timeout)

def assert_not_debuggable():
    """run-as must refuse the published build."""
    result=subprocess.run(["adb","shell","run-as",PKG,"id"],capture_output=True,text=True,timeout=35)
    assert result.returncode!=0 and "not debuggable" in result.stdout+result.stderr,result
